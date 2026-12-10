package io.github.drsmin.sysmri.core.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AlignerTest {

  private static List<Step> obs(String... stages) {
    return Arrays.stream(stages).map(s -> new Step(s, "n:" + s, "f:1", "")).toList();
  }

  private static PatternDef pat(String stages) {
    return new PatternDef("P", "p", "", Stage.parseAll(stages), false, null);
  }

  @Test
  void 일곱_단계에서_하나_빠지면_86퍼센트다() {
    Match m = Aligner.align(obs("A", "B", "D", "E", "F", "G"), pat("A > B > C > D > E > F > G"));
    assertThat(m.rate()).isEqualTo(86);
    assertThat(m.missingRequired()).isTrue();
    assertThat(m.full()).isFalse();
  }

  @Test
  void 선택_단계는_생략해도_감점이_없다() {
    Match m = Aligner.align(obs("A", "C"), pat("A > B? > C"));
    assertThat(m.rate()).isEqualTo(100);
    assertThat(m.deviations()).isEmpty();
    assertThat(m.skipped()).containsExactly("B");
    assertThat(Aligner.align(obs("A", "B", "C"), pat("A > B? > C")).rate()).isEqualTo(100);
  }

  @Test
  void 추가_단계와_순서_다름을_구분한다() {
    Match extra = Aligner.align(obs("A", "X", "B"), pat("A > B"));
    assertThat(extra.rate()).isEqualTo(67);
    assertThat(extra.deviations()).extracting(Deviation::label).containsExactly("X 추가");
    assertThat(extra.missingRequired()).isFalse();
    Match order = Aligner.align(obs("B", "A", "C"), pat("A > B > C"));
    assertThat(order.deviations()).extracting(Deviation::type).contains(Deviation.Type.ORDER);
    assertThat(order.missingRequired()).isTrue();
  }

  @Test
  void 조건_연산() {
    assertThat(Condition.parse("attr.x has$= Service").test(f -> "a.FooService, b.Bar")).isTrue();
    assertThat(Condition.parse("attr.x has= Bar").test(f -> "a.FooService,Bar")).isTrue();
    assertThat(Condition.parse("attr.x ~ \\.(web|ctl)(\\.|$)").test(f -> "com.a.web")).isTrue();
    assertThat(Condition.parse("attr.x ?").test(f -> null)).isFalse();
    assertThat(Condition.parse("kind = function").test(f -> "FUNCTION")).isTrue();
    assertThat(Condition.parse("attr.x != a").test(f -> null)).isTrue();
    assertThatThrownBy(() -> Condition.parse("attr.x <> 1")).hasMessageContaining("모르는 연산");
  }

  @Test
  void 규칙_파일_오류는_파일과_줄을_말한다() {
    assertThatThrownBy(
            () ->
                PatternRules.parse(
                    "format = sysmri-patterns/1\n[role A]\nmatch.loose = kind = X\n", "f.rules"))
        .hasMessageStartingWith("f.rules:2:");
    assertThatThrownBy(() -> PatternRules.parse("[pattern P]\nname = x\n", "f.rules"))
        .hasMessageContaining("stages");
    assertThatThrownBy(() -> PatternRules.parse("format = other/2\n", "f.rules"))
        .hasMessageContaining("모르는 형식");
  }
}
