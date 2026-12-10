package io.github.drsmin.sysmri.core.mri;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.mri.MriDigest.Item;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 여러 회차 추이(D-077): 요지만으로 회차 순서·값·규칙 판 바뀜·그림. */
class MriTrendTest {

  private static MriDigest digest(String date, int score, int screens, String weights) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", "가상");
    meta.put("분석 대상", "원문 app");
    meta.put("작성일", date);
    Map<String, String> rules = new LinkedHashMap<>();
    rules.put("결과서 계산", MriDigest.LOGIC);
    rules.put("난이도 가중치", weights);
    Map<String, Map<String, Item>> items = new LinkedHashMap<>();
    Map<String, Item> modules = new LinkedHashMap<>();
    modules.put("core", new Item("core", "난이도 " + score + "점(보통) · 거래 3건"));
    if (screens > 2) {
      modules.put("web", new Item("web", "난이도 20점(낮음) · 거래 1건"));
    }
    items.put("모듈", modules);
    Map<String, Item> entries = new LinkedHashMap<>();
    for (int i = 0; i < screens; i++) {
      entries.put("jsp:/s" + i, new Item("화면 " + i, "s" + i + ".jsp"));
    }
    items.put("화면·진입점", entries);
    items.put(
        "기술 스택",
        Map.of(
            "LIBRARY|jQuery",
            new Item("라이브러리 · jQuery", score > 40 ? "1.8.3 · 지원 종료, 취약" : "3.7.1")));
    items.put("주요 소견", Map.of("stack.flagged", new Item("기술 스택(stack.flagged)", "높음 · 구식 1건")));
    return new MriDigest(
        meta,
        rules,
        100,
        120,
        10,
        List.of(
            new Metric("화면·진입점", String.valueOf(screens), "", ""),
            new Metric("현대화 난이도", score + "점", "", "")),
        items);
  }

  private static final MriDigest Q1 = digest("2026-02-27", 48, 2, "default@1");
  private static final MriDigest Q2 = digest("2026-05-29", 45, 3, "default@1");
  private static final MriDigest Q3 = digest("2026-08-28", 39, 3, "bank@2");

  @Test
  void 회차는_작성일_순이고_값은_요지_그대로다() {
    MriTrend t = MriTrend.of(List.of(Q3, Q1), Q3.withDate("2026-11-28"));
    assertThat(t.rounds())
        .extracting(MriTrend.Round::date)
        .containsExactly("2026-02-27", "2026-08-28", "2026-11-28");
    assertThat(t.rounds().get(2).current()).isTrue();
    assertThat(MriTrend.of(List.of(Q2, Q3, Q1), null))
        .isEqualTo(MriTrend.of(List.of(Q1, Q2, Q3), null));
    MriTrend q = MriTrend.of(List.of(Q1, Q2, Q3), null);
    assertThat(q.columns()).containsExactly("2026-02-27", "2026-05-29", "2026-08-28");
    assertThat(q.series("현대화 난이도").values()).containsExactly(48L, 45L, 39L);
    assertThat(q.series("현대화 난이도").delta()).isEqualTo("-9점");
    assertThat(q.series("화면·진입점").delta()).isEqualTo("+1");
    assertThat(q.series("모듈 수").values()).containsExactly(1L, 2L, 2L);
    assertThat(q.series("취약 기술").values()).containsExactly(1L, 1L, 0L);
    assertThat(q.series("높음 소견").values()).containsExactly(1L, 1L, 1L);
    assertThat(q.modules().get("web")).containsExactly(null, 20L, 20L);
    assertThat(q.areas().get("화면·진입점")).containsExactly(2L, 3L, 3L);
    assertThat(q.steps()).extracting(MriTrend.Step::added).containsExactly(2L, 0L);
  }

  @Test
  void 규칙_판이_바뀐_회차를_밝히고_그림에_점선을_긋는다() {
    MriTrend t = MriTrend.of(List.of(Q1, Q2, Q3), null);
    assertThat(t.hasRuleBreaks()).isTrue();
    assertThat(t.steps().get(0).ruleGaps()).isEmpty();
    assertThat(t.steps().get(1).ruleGaps())
        .containsExactly(List.of("난이도 가중치", "default@1", "bank@2"));
    assertThat(t.steps().get(1).ruleAreas()).contains("모듈", "현대화 난이도", "주요 소견");
    MriReport.Chapter c = MriTrendChapter.of(t, 60);
    assertThat(c.title()).isEqualTo(MriTrend.TITLE);
    assertThat(c.blocks())
        .filteredOn(b -> b instanceof MriReport.Heading)
        .extracting(b -> ((MriReport.Heading) b).text())
        .contains("규칙 판 변화");
    String svg = MriSvg.render(MriTrendChapter.figure(t));
    assertThat(svg).startsWith("<svg").contains("stroke=\"#d68910\"").contains("처음 대비 -9점");
    assertThat(svg).isEqualTo(MriSvg.render(MriTrendChapter.figure(t)));
    // 규칙 판이 같으면 점선도 규칙 판 절도 없다
    MriTrend same = MriTrend.of(List.of(Q1, Q2, Q2.withDate("2026-08-28")), null);
    assertThat(same.hasRuleBreaks()).isFalse();
    assertThat(MriSvg.render(MriTrendChapter.figure(same))).doesNotContain("#d68910");
  }

  @Test
  void 장_본문_문장도_결과서_기준에서_바꾸고_빈_값이면_문단을_뺀다() {
    MriTrend t = MriTrend.of(List.of(Q1, Q2, Q3), null);
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\n"
                + "text.trend.intro = 분기 요지 {past}건, {rounds}회차({period}).\n"
                + "text.trend.intro.breaks =\n"
                + "text.trend.rules =\n"
                + "text.trend.rounds.note = 은행 회차 설명\n",
            "bank.criteria");
    MriReport.Chapter c = MriTrendChapter.of(t, 60, k);
    assertThat(((MriReport.Text) c.blocks().get(0)).text())
        .isEqualTo("분기 요지 3건, 3회차(2026-02-27 ~ 2026-08-28).");
    assertThat(((MriReport.Table) c.blocks().get(1)).sheet().note()).isEqualTo("은행 회차 설명");
    assertThat(c.blocks())
        .noneMatch(b -> b instanceof MriReport.Text t2 && t2.text().startsWith("요지는"));
    // 기본 기준이면 지금까지와 같은 문장
    assertThat(((MriReport.Text) MriTrendChapter.of(t, 60).blocks().get(0)).text())
        .startsWith("지난 결과서 요지 3개으로 3회차 추이를 본다(2026-02-27 ~ 2026-08-28).")
        .endsWith("'규칙 판 변화' 표를 본다.");
    // 지난 분석 대비 장도 같다
    MriCriteria d =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\ntext.diff.intro.digest = {previous} → {current}\n",
            "bank.criteria");
    MriReport.Chapter diff = MriDiffChapter.of(MriDiff.of(Q1, Q2, true), 60, d);
    assertThat(((MriReport.Text) diff.blocks().get(0)).text()).contains(" → ");
    assertThat(d.hash()).isNotEqualTo(MriCriteria.defaults().hash());
    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\ntext.trend.intro = {areas}\n", "b.criteria"))
        .hasMessageContaining("b.criteria:2")
        .hasMessageContaining("{areas}");
    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\ntext.trend.x = y\n", "b.criteria"))
        .hasMessageContaining("trend.intro.current");
  }

  @Test
  void 회차가_셋보다_적으면_거절하고_지난_분석_대비를_권한다() {
    assertThatThrownBy(() -> MriTrend.of(List.of(Q1), Q2))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("3회차 이상")
        .hasMessageContaining("--prev");
  }

  @Test
  void 표시가_없는_그림은_D_073_그대로_쓴다() {
    MriFigure f =
        new MriFigure(
            100,
            40,
            List.of(),
            List.of(),
            List.of(new MriFigure.Box(0, 0, 50, 20, "a", "", "base")));
    assertThat(f.marks()).isEmpty();
    assertThat(MriSvg.render(f)).doesNotContain("polyline").endsWith("</text></svg>");
  }

  /** 요지에 거래별 난이도("현대화 난이도" 분야, D-075 첫 판부터 있던 값)를 붙인다. */
  private static MriDigest withTx(MriDigest d, String... keyNameValue) {
    Map<String, Map<String, Item>> items = new LinkedHashMap<>(d.items());
    Map<String, Item> tx = new LinkedHashMap<>();
    for (int i = 0; i < keyNameValue.length; i += 3) {
      tx.put(keyNameValue[i], new Item(keyNameValue[i + 1], keyNameValue[i + 2]));
    }
    items.put("현대화 난이도", tx);
    return new MriDigest(d.meta(), d.rules(), 100, 120, 10, d.metrics(), items);
  }

  @Test
  void 거래별_난이도_추이는_요지_값에서_읽고_마지막_점수_높은_순이다() {
    MriTrend t =
        MriTrend.of(
            List.of(
                withTx(Q1, "jsp:/a", "계좌 조회", "28점(낮음) · 빠른 성과", "ria:/t", "이체", "45점(보통)"),
                withTx(Q2, "jsp:/a", "계좌 조회", "31점(보통)", "ria:/t", "계좌 이체", "52점(높음)")),
            withTx(
                Q2.withDate("2026-11-28"),
                "jsp:/a",
                "계좌 조회",
                "33점(보통)",
                "x:/n",
                "새 화면",
                "10점(낮음)"));
    assertThat(t.transactions())
        .extracting(MriTrend.Transaction::name)
        .containsExactly("계좌 조회", "새 화면", "계좌 이체");
    MriTrend.Transaction a = t.transactions().get(0);
    assertThat(a.scores()).containsExactly(28L, 31L, 33L);
    assertThat(a.series().delta()).isEqualTo("+5점");
    assertThat(a.rise()).isEqualTo(5L);
    assertThat(a.gradeChange()).isEqualTo("낮음→보통");
    MriTrend.Transaction gone = t.transactions().get(2);
    assertThat(gone.scores()).containsExactly(45L, 52L, null);
    assertThat(gone.gradeChange()).isEqualTo("-");

    MriReport.Finding f = MriTrendChapter.finding(t, MriCriteria.defaults());
    assertThat(f.key()).isEqualTo(MriReports.TREND_FINDING);
    assertThat(f.area()).isEqualTo("분석 추이");
    assertThat(f.level()).isEqualTo("참고"); // 시스템 난이도 48→45, 높음 소견 같음
    assertThat(f.finding())
        .startsWith("3회차 추이(2026-02-27 ~ 2026-11-28) 처음 대비 ")
        .contains("현대화 난이도 -3점")
        .endsWith(" 난이도가 오른 거래 1건: 계좌 조회 +5점.");

    MriTrend worse = MriTrend.of(List.of(Q3, Q2), Q1.withDate("2026-11-28"));
    assertThat(MriTrendChapter.finding(worse, MriCriteria.defaults()).level()).isEqualTo("중간");
    assertThat(MriTrendChapter.finding(worse, MriCriteria.defaults()).finding())
        .contains("규칙 판이 다른 회차가 2곳");
    MriCriteria off =
        MriCriteria.parse("format = sysmri-mri-criteria/1\nfinding.trend.off = true\n", "x");
    assertThat(MriTrendChapter.finding(worse, off)).isNull();
  }
}
