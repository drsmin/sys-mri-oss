package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class UiProcessRunnerTest {

  @Test
  void 분석_프로세스는_화면과_같은_힙에_SYSMRI_JAVA_OPTS_를_뒤에_붙여_그_값이_이긴다() {
    List<String> plain = UiProcessRunner.command(List.of("analyze", "x"), null);
    assertThat(plain.get(1)).startsWith("-Xmx");
    assertThat(plain).endsWith(SysmriCli.class.getName(), "analyze", "x");

    List<String> c = UiProcessRunner.command(List.of("analyze"), " -Xmx6g  -XX:+UseG1GC ");
    assertThat(c.subList(1, 4)).containsExactly(plain.get(1), "-Xmx6g", "-XX:+UseG1GC");
  }

  @Test
  void 분석이_메모리_부족으로_실패하면_힙_늘리는_법을_알린다() {
    assertThat(AnalyzeNotes.MEMORY_HINT).contains("SYSMRI_JAVA_OPTS=-Xmx4g");
    assertThat(AnalyzeNotes.SKIPPED_NOTE).contains("--include-build-dirs");
  }
}
