package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** 다른 패키지 테스트가 CLI 를 표준입출력 없이 돌리게 한다. */
public final class CliHarness {

  private static CodeGraph benchmark;

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
  private final String input;

  private CliHarness(String input) {
    this.input = input;
  }

  /** 표준입력으로 {@code input} 을 주는 실행기. */
  public static CliHarness withInput(String input) {
    return new CliHarness(input);
  }

  public int run(String... args) {
    return new SysmriCli(
            new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
            new PrintStream(outBytes, true, StandardCharsets.UTF_8),
            new PrintStream(errBytes, true, StandardCharsets.UTF_8))
        .run(args);
  }

  public String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  public String err() {
    return errBytes.toString(StandardCharsets.UTF_8);
  }

  /** 벤치마크 앱 그래프(한 번만 분석). */
  public static synchronized CodeGraph benchmarkGraph() {
    if (benchmark == null) {
      try {
        benchmark =
            ProjectAnalyzer.installed().analyze(Path.of("..", "benchmark").normalize()).graph();
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
    return benchmark;
  }
}
