package io.github.drsmin.sysmri.app.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 실행 화면(D-139)의 단계를 같은 JRE·같은 라이브러리로 따로 띄운 {@code sysmri} 프로세스로 돌린다. 클래스 경로는 명령줄이 아니라 환경 변수
 * CLASSPATH 로 넘겨 윈도우 명령줄 길이 제한을 피하고, 출력은 UTF-8 로 받는다. 멈추면 그 프로세스와 자식까지 끝낸다.
 */
final class UiProcessRunner implements UiRuns.StepRunner {

  private static final long MB = 1024L * 1024L;

  @Override
  public int run(UiPlan.Step step, Consumer<String> line, Consumer<Runnable> started)
      throws IOException, InterruptedException {
    ProcessBuilder pb = new ProcessBuilder(command(step.argv()));
    pb.environment().put("CLASSPATH", System.getProperty("java.class.path"));
    pb.environment().putAll(step.env());
    if (step.stdout() != null) {
      pb.redirectOutput(step.stdout().toFile());
    } else {
      pb.redirectErrorStream(true);
    }
    Process p = pb.start();
    started.accept(
        () -> {
          p.descendants().forEach(ProcessHandle::destroyForcibly);
          p.destroyForcibly();
        });
    p.getOutputStream().close();
    try (BufferedReader r =
        new BufferedReader(
            new InputStreamReader(
                step.stdout() != null ? p.getErrorStream() : p.getInputStream(),
                StandardCharsets.UTF_8))) {
      for (String s = r.readLine(); s != null; s = r.readLine()) {
        line.accept(s);
      }
    }
    return p.waitFor();
  }

  /**
   * java [-Xmx…] [SYSMRI_JAVA_OPTS…] -D… SysmriCli 인자…(클래스 경로는 환경 변수로). 힙은 화면 프로세스와 같게 하고, {@code
   * SYSMRI_JAVA_OPTS} 가 있으면 그 뒤에 붙여 그 값이 이긴다(D-157).
   */
  static List<String> command(List<String> argv) {
    return command(argv, System.getenv("SYSMRI_JAVA_OPTS"));
  }

  static List<String> command(List<String> argv, String javaOpts) {
    List<String> c = new ArrayList<>();
    c.add(java().toString());
    c.add("-Xmx" + Math.max(512, Runtime.getRuntime().maxMemory() / MB) + "m");
    if (javaOpts != null && !javaOpts.isBlank()) {
      c.addAll(List.of(javaOpts.strip().split("\\s+")));
    }
    c.add("-Dfile.encoding=UTF-8");
    c.add("-Dstdout.encoding=UTF-8");
    c.add("-Dstderr.encoding=UTF-8");
    c.add("-Djava.awt.headless=true");
    c.add(SysmriCli.class.getName());
    c.addAll(argv);
    return c;
  }

  private static Path java() {
    boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    return Path.of(System.getProperty("java.home"), "bin", win ? "java.exe" : "java");
  }
}
