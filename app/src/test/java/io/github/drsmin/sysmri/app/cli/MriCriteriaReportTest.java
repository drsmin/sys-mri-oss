package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.mri.MriDiff;
import io.github.drsmin.sysmri.core.mri.MriDigest;
import io.github.drsmin.sysmri.core.mri.MriHtml;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.mri.MriSheets;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** 결과서 기준(D-076)을 벤치마크 결과서에: 기본 = 그대로, 은행 기준 = 문구·중요도·등급·단계·부록·요지 규칙 판. */
class MriCriteriaReportTest {

  private static MriInput input;

  private static final String BANK =
      """
      format = sysmri-mri-criteria/1
      version = 가상은행@2026.12
      grade.low = 25
      grade.high = 45
      grade.names = 쉬움, 보통, 어려움
      phase.names = 1차 시범, 2차 확산, 3차 고난도
      finding.data.writers.off = true
      finding.difficulty.hard.level = 높음
      finding.difficulty.hard.text = 고난도({high}점 이상) 거래 {count}건: {names}.
      """;

  @BeforeAll
  static void analyze() throws IOException {
    CodeGraph g = CliHarness.benchmarkGraph();
    ClassLoader cl = MriCriteriaReportTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    TechStack s = TechStack.of(g, EolTable.load(cl, List.of()));
    DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
    input =
        new MriInput(g, c, s, d, CrudMatrix.of(q, MriReports.CRUD_OPTIONS), Map.of("시스템", "가상은행"));
  }

  private static String md(MriInput in) {
    MriReport r = MriReports.build(in);
    return SheetWriters.markdown(r.title(), MriSheets.of(r));
  }

  @Test
  void 기본값과_같은_내용의_기준_파일은_결과서와_요지를_바꾸지_않는다() {
    MriCriteria same =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\nversion = 은행@같음\ngrade.high = 50\n", "same.criteria");
    MriInput in = input.withCriteria(same);
    assertThat(md(in)).isEqualTo(md(input));
    assertThat(MriHtml.render(MriReports.build(in), false))
        .isEqualTo(MriHtml.render(MriReports.build(input), false));
    assertThat(MriDigest.of(in).write()).isEqualTo(MriDigest.of(input).write());
    assertThat(MriDigest.of(input).rules()).doesNotContainKey(MriDigest.CRITERIA);
  }

  @Test
  void 은행_기준은_소견_등급_단계_부록에_들어간다() {
    MriCriteria bank = MriCriteria.parse(BANK, "bank.criteria");
    MriReport r = MriReports.build(input.withCriteria(bank));
    assertThat(r.findings()).noneMatch(f -> f.key().equals("data.writers"));
    MriReport.Finding hard =
        r.findings().stream()
            .filter(f -> f.key().equals("difficulty.hard"))
            .findFirst()
            .orElseThrow();
    assertThat(hard.level()).isEqualTo("높음");
    assertThat(hard.finding()).startsWith("고난도(45점 이상) 거래 ");
    assertThat(r.findings().get(0).level()).isEqualTo("높음");

    List<Sheet> sheets = MriSheets.of(r);
    Sheet phases =
        sheets.stream().filter(s -> s.title().endsWith("현대화 단계")).findFirst().orElseThrow();
    assertThat(phases.rows())
        .extracting(row -> row.get(0))
        .containsExactly("1차 시범", "2차 확산", "3차 고난도");
    Sheet changes =
        sheets.stream().filter(s -> s.title().endsWith("결과서 기준 변경")).findFirst().orElseThrow();
    assertThat(changes.rows()).extracting(row -> row.get(0)).contains("grade.high", "phase.names");

    String html = MriHtml.render(r, false);
    assertThat(html).contains("판 가상은행@2026.12 · 해시 " + bank.hash()).contains("어려움");
  }

  @Test
  void 요지_규칙_판에_기준이_실려_기본_요지와_견주면_규칙_판_차이로_잡힌다() {
    MriCriteria bank = MriCriteria.parse(BANK, "bank.criteria");
    MriDigest before = MriDigest.parse(MriDigest.of(input).write(), "old");
    MriDigest after = MriDigest.of(input.withCriteria(bank));
    assertThat(after.rules().get(MriDigest.CRITERIA)).isEqualTo(bank.edition());
    assertThat(after.rules().get("등급 경계")).isEqualTo("쉬움 <25 · 보통 <45 · 어려움");
    assertThat(before.ruleGaps(after))
        .contains(List.of(MriDigest.CRITERIA, "기본", bank.edition()))
        .contains(List.of("등급 경계", "낮음 <30 · 보통 <50 · 높음", "쉬움 <25 · 보통 <45 · 어려움"));
    // 다시 읽어도 같은 판
    assertThat(MriDigest.parse(after.write(), "new").rules()).isEqualTo(after.rules());

    // 지난 그래프 비교는 지난 쪽도 이번 기준으로 다시 계산 → 같은 그래프면 변화 없음
    MriInput withPrev = input.withCriteria(bank).withPrevious(input);
    MriDiff d = MriReports.diff(withPrev);
    assertThat(d.unchanged()).isTrue();
    assertThat(d.ruleGaps()).isEmpty();
  }

  @Test
  void 지표_카드_설명과_지난_분석_대비_소견도_은행_문구로_바뀐다() {
    MriCriteria bank =
        MriCriteria.parse(
            BANK
                + "metric.stack.note = 전체 {total}개 중 교체 대상\n"
                + "metric.difficulty.note = 은행 기준 {grade}\n"
                + "finding.diff.level = 중간\n"
                + "finding.diff.text = 직전({previous}) 대비 {counts}.\n",
            "bank.criteria");
    MriInput in = input.withCriteria(bank);
    MriReport r = MriReports.build(in.withPreviousDigest(MriDigest.of(input)));
    assertThat(r.metrics())
        .filteredOn(m -> m.label().equals("지원 종료·구식 기술"))
        .extracting(MriReport.Metric::note)
        .singleElement()
        .asString()
        .matches("전체 \\d+개 중 교체 대상");
    assertThat(r.metrics())
        .filteredOn(m -> m.label().equals("현대화 난이도"))
        .extracting(MriReport.Metric::note)
        .containsExactly("은행 기준 보통");
    MriReport.Finding diff =
        r.findings().stream().filter(f -> f.area().equals("지난 분석 대비")).findFirst().orElseThrow();
    assertThat(diff.level()).isEqualTo("중간");
    assertThat(diff.finding()).startsWith("직전(").doesNotContain("해소된 소견");
    // 카드 이름은 열쇠라 그대로 — 요지 지표는 기본 기준 요지와 같은 이름·값
    assertThat(MriDigest.of(in).metrics()).isEqualTo(MriDigest.of(input).metrics());
    // 지난 분석 대비 소견을 끄면 종합 소견에서 빠진다
    MriCriteria off =
        MriCriteria.parse("format = sysmri-mri-criteria/1\nfinding.diff.same.off = true\n", "x");
    assertThat(
            MriReports.build(input.withCriteria(off).withPreviousDigest(MriDigest.of(input)))
                .findings())
        .noneMatch(f -> f.area().equals("지난 분석 대비"));
  }
}
