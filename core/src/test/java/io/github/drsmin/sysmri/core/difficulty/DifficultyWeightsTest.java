package io.github.drsmin.sysmri.core.difficulty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DifficultyWeightsTest {

  @Test
  void 기본값은_모든_항목과_구성_요소_가중치를_갖는다() {
    DifficultyWeights w = DifficultyWeights.defaults();
    assertThat(w.version()).startsWith("default@");
    for (Component c : Component.values()) {
      assertThat(w.weight(c)).isPositive();
    }
    DifficultyWeights.FACTORS.keySet().forEach(k -> assertThat(w.rule(k)).isNotNull());
    assertThat(w.moduleMarkers()).contains("pom.xml", "build.gradle");
    assertThat(w.asMap())
        .containsKeys("version", "weight.debt", "complexity.sql", "order.quick_win");
  }

  @Test
  void 항목_점수는_개수_곱하기_단위를_상한에서_자른다() {
    DifficultyWeights.Rule r = new DifficultyWeights.Rule(6, 30);
    assertThat(r.points(0)).isZero();
    assertThat(r.points(3)).isEqualTo(18);
    assertThat(r.points(9)).isEqualTo(30);
    assertThat(r.points(Integer.MAX_VALUE)).isEqualTo(30);
  }

  @Test
  void 덧붙인_파일은_적은_키만_바꾸고_판_이름에_흔적을_남긴다(@TempDir Path tmp) throws IOException {
    Path f = tmp.resolve("bank.weights");
    Files.writeString(
        f, "format = sysmri-difficulty/1\nweight.debt = 40   # 부채를 무겁게\ncomplexity.sql = 10, 50\n");
    DifficultyWeights w = DifficultyWeights.load(List.of(f));
    assertThat(w.weight(Component.DEBT)).isEqualTo(40);
    assertThat(w.weight(Component.COMPLEXITY))
        .isEqualTo(DifficultyWeights.defaults().weight(Component.COMPLEXITY));
    assertThat(w.rule("complexity.sql")).isEqualTo(new DifficultyWeights.Rule(10, 50));
    assertThat(w.version()).endsWith("+bank.weights");
    assertThat(w.sources()).hasSize(2);
    DifficultyWeights named =
        DifficultyWeights.parse("format = sysmri-difficulty/1\nversion = bank@1\n", "x");
    assertThat(named.version()).isEqualTo("bank@1");
  }

  @Test
  void 모르는_키_잘못된_값_형식_없음은_줄_번호와_함께_거절한다() {
    assertThatThrownBy(
            () ->
                DifficultyWeights.parse(
                    "format = sysmri-difficulty/1\ncomplexity.sqll = 1, 2", "a"))
        .hasMessageContaining("a:2")
        .hasMessageContaining("모르는 키: complexity.sqll");
    assertThatThrownBy(
            () -> DifficultyWeights.parse("format = sysmri-difficulty/1\nweight.debt = -1", "b"))
        .hasMessageContaining("0 이상");
    assertThatThrownBy(
            () -> DifficultyWeights.parse("format = sysmri-difficulty/1\ncomplexity.sql = 3", "c"))
        .hasMessageContaining("단위, 상한");
    assertThatThrownBy(() -> DifficultyWeights.parse("weight.debt = 1", "d"))
        .hasMessageContaining("format");
    assertThatThrownBy(
            () ->
                DifficultyWeights.parse(
                    "format = sysmri-difficulty/1\nweight.complexity = 0\nweight.irregularity = 0\n"
                        + "weight.dependency = 0\nweight.debt = 0",
                    "e"))
        .hasMessageContaining("합이 0");
  }
}
