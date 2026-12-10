package io.github.drsmin.sysmri.core.mri;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** 결과서 기준(D-076): 기본값·겹치기·판 이름·해시·잘못된 줄 거절(파일:줄). */
class MriCriteriaTest {

  private static final String HEAD = "format = sysmri-mri-criteria/1\n";

  @Test
  void 기본값은_지금까지_코드에_있던_등급_경계와_같다() {
    MriCriteria k = MriCriteria.defaults();
    assertThat(k.isDefault()).isTrue();
    assertThat(k.grade(29)).isEqualTo("낮음");
    assertThat(k.grade(30)).isEqualTo("보통");
    assertThat(k.grade(50)).isEqualTo("높음");
    assertThat(k.tone(49)).isEqualTo("mid");
    assertThat(k.gradeEdition()).isEqualTo("낮음 <30 · 보통 <50 · 높음");
    assertThat(k.irregularHigh()).isEqualTo(30);
    assertThat(k.phaseHard()).isEqualTo(50);
    assertThat(k.changes()).isEmpty();
  }

  @Test
  void 겹친_값과_판_이름_해시가_보이고_기본값과_같은_내용이면_기본으로_본다() {
    MriCriteria k =
        MriCriteria.parse(
            HEAD + "version = bank@1\ngrade.high = 60 # 주석\ngrade.names = 하, 중, 상\n",
            "bank.criteria");
    assertThat(k.isDefault()).isFalse();
    assertThat(k.version()).isEqualTo("bank@1");
    assertThat(k.edition()).isEqualTo("bank@1 · " + k.hash());
    assertThat(k.grade(55)).isEqualTo("중");
    assertThat(k.phaseHard()).isEqualTo(60);
    assertThat(k.gradeTone("상")).isEqualTo("high");
    assertThat(k.changes()).extracting(c -> c.get(0)).containsExactly("grade.high", "grade.names");

    MriCriteria same =
        MriCriteria.parse(HEAD + "version = bank@2\ngrade.low = 30\n", "same.criteria");
    assertThat(same.isDefault()).isTrue();
    assertThat(same.hash()).isEqualTo(MriCriteria.defaults().hash());

    MriCriteria noVersion = MriCriteria.parse(HEAD + "grade.low = 20\n", "x.criteria");
    assertThat(noVersion.version()).isEqualTo("default@2026.11.28+x.criteria");
    MriCriteria other = MriCriteria.parse(HEAD + "version = bank@1\ngrade.high = 61\n", "b");
    assertThat(other.hash()).isNotEqualTo(k.hash());
  }

  @Test
  void 소견은_자리를_채우고_중요도_갈래를_고르고_끄면_null() {
    MriCriteria k =
        MriCriteria.parse(
            HEAD
                + "finding.stack.flagged.level.eol = 중간\n"
                + "finding.stack.flagged.text = 구식 {count}개({names})\n"
                + "finding.data.writers.off = true\n",
            "b");
    MriReport.Finding f =
        k.finding("stack.flagged", "eol", Map.of("count", "2", "names", "struts 1.3, $x"));
    assertThat(f.level()).isEqualTo("중간");
    assertThat(f.finding()).isEqualTo("구식 2개(struts 1.3, $x)");
    assertThat(f.key()).isEqualTo("stack.flagged");
    assertThat(k.finding("data.writers", null, Map.of("list", "a"))).isNull();
  }

  @Test
  void 잘못된_줄은_파일과_줄_번호로_거절한다() {
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "\ngrade.lo = 3\n", "b.criteria"))
        .hasMessageStartingWith("b.criteria:3: 모르는 키: grade.lo");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "finding.vuln.level = 심각\n", "b"))
        .hasMessageStartingWith("b:2: finding.vuln.level 는 높음·중간·참고 중 하나");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "finding.vuln.text = {totl}건\n", "b"))
        .hasMessageStartingWith("b:2: finding.vuln.text 의 {totl} 는 모르는 자리다")
        .hasMessageContaining("asOf, counts, libs, notes, total");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "finding.nope.text = x\n", "b"))
        .hasMessageStartingWith("b:2: 모르는 키: finding.nope.text");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "grade.names = 하, 중\n", "b"))
        .hasMessageStartingWith("b:2: grade.names 는 쉼표로 가른 이름 세 개");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "grade.high = 101\n", "b"))
        .hasMessageStartingWith("b:2: grade.high 는 0~100");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "phase.hard = 높음\n", "b"))
        .hasMessageStartingWith("b:2: phase.hard 는 정수여야");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "grade.low = 1\ngrade.low = 2\n", "b"))
        .hasMessageStartingWith("b:3: 같은 파일에서 grade.low 를 두 번");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "grade.low = 60\n", "b"))
        .hasMessageStartingWith("b:2: grade.low(60) 는 grade.high(50) 보다 작아야 한다");
    assertThatThrownBy(() -> MriCriteria.parse("grade.low = 20\n", "b"))
        .hasMessage("b: `format = sysmri-mri-criteria/1` 줄이 없다");
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "그냥 글\n", "b"))
        .hasMessageStartingWith("b:2: `키 = 값` 이 아니다");
  }

  @Test
  void 지표_카드_설명과_지난_분석_대비_추이_소견도_기준에서_바꾼다() {
    MriCriteria d = MriCriteria.defaults();
    assertThat(d.metricNote("stack", Map.of("count", "3", "total", "19"))).isEqualTo("기술 스택 19개 중");
    assertThat(d.metricNote("difficulty", Map.of("score", "39", "grade", "보통")))
        .isEqualTo("0~100 · 보통");
    MriCriteria k =
        MriCriteria.parse(
            HEAD
                + "metric.stack.note = 전체 {total}개 중 {count}개\n"
                + "finding.diff.same.text = {previous} 와 같다\n"
                + "finding.trend.level.worse = 높음\n",
            "bank.criteria");
    assertThat(k.isDefault()).isFalse();
    assertThat(k.metricNote("stack", Map.of("count", "3", "total", "19"))).isEqualTo("전체 19개 중 3개");
    assertThat(k.finding("diff.same", null, Map.of("previous", "5월")).finding())
        .isEqualTo("5월 와 같다");
    assertThat(k.finding("trend", "worse", trendVars()).level()).isEqualTo("높음");
    assertThat(k.changes())
        .extracting(c -> c.get(0))
        .containsExactly(
            "finding.diff.same.text", "finding.trend.level.worse", "metric.stack.note");
  }

  @Test
  void D_079_키를_기본값으로_두면_D_076_때_해시가_그대로다() {
    // docs/verification/bank.criteria(D-076) 의 판·해시 — 그때 만든 요지와 견줄 때 "결과서 기준" 이 바뀌었다고 나오면 안 된다.
    MriCriteria bank =
        MriCriteria.parse(
            HEAD
                + "version = 가상은행@2026.12\n"
                + "grade.low = 25\ngrade.high = 45\ngrade.names = 쉬움, 보통, 어려움\n"
                + "phase.names = 1차 시범, 2차 확산, 3차 고난도\n"
                + "finding.data.writers.off = true\n"
                + "finding.difficulty.hard.level = 높음\n"
                + "finding.difficulty.hard.text = 고난도({high}점 이상) 거래 {count}건: {names}. 별도 전담 반을 둔다.\n",
            "bank.criteria");
    assertThat(bank.hash()).isEqualTo("1ce980d77895");
    MriCriteria same = MriCriteria.parse(HEAD + "metric.files.note = 소스·설정·SQL·화면\n", "x");
    assertThat(same.isDefault()).isTrue();
    MriCriteria moved = MriCriteria.parse(HEAD + "metric.files.note = 읽은 파일\n", "x");
    assertThat(moved.hash()).isNotEqualTo(MriCriteria.defaults().hash());
  }

  @Test
  void 지표_카드_키가_틀리면_파일과_줄로_거절한다() {
    assertThatThrownBy(() -> MriCriteria.parse(HEAD + "metric.file.note = x\n", "b.criteria"))
        .hasMessageContaining("b.criteria:2")
        .hasMessageContaining("files");
    assertThatThrownBy(
            () -> MriCriteria.parse(HEAD + "metric.stack.note = {grade}\n", "b.criteria"))
        .hasMessageContaining("b.criteria:2")
        .hasMessageContaining("{grade}");
    assertThatThrownBy(
            () -> MriCriteria.parse(HEAD + "finding.trend.text = {names}\n", "b.criteria"))
        .hasMessageContaining("b.criteria:2")
        .hasMessageContaining("rising");
  }

  private static Map<String, String> trendVars() {
    return Map.of(
        "rounds", "3", "period", "a ~ b", "metrics", "x", "up", "0", "rising", "", "breaks", "");
  }
}
