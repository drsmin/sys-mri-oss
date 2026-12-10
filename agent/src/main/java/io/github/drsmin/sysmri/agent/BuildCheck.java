package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 통과한 생성 프로젝트를 그 폴더의 빌드 도구로 한 번 돌려 본다(D-039, {@code --build-check}). 하네스 클래스패스가 아니라 생성한 {@code
 * pom.xml} 그대로 의존성을 받아 컴파일·테스트하므로, 원본 없이 혼자 서는지를 CI 에서 확인한다. 실패해도 차등 검증 결과(통과)는 바꾸지 않고 따로 적는다 — CLI
 * 는 종료 코드로 알린다.
 */
public final class BuildCheck {

  static final int TIMEOUT_MINUTES = 15;
  private static final Pattern SUREFIRE =
      Pattern.compile("Tests run:\\s*(\\d+),\\s*Failures:\\s*(\\d+),\\s*Errors:\\s*(\\d+)");

  private BuildCheck() {}

  /**
   * 빌드 확인 결과.
   *
   * @param command 돌린 명령
   * @param exitCode 종료 코드(시간 초과는 -1)
   * @param testsRun Surefire 마지막 요약의 테스트 수(못 읽으면 -1)
   * @param testsFailed 그중 실패·오류 수(못 읽으면 -1)
   * @param log 출력 전체
   */
  public record Result(
      List<String> command, int exitCode, int testsRun, int testsFailed, Path log) {

    public Result {
      command = List.copyOf(command);
    }

    public boolean ok() {
      return exitCode == 0;
    }
  }

  /**
   * 기본 명령: {@code MAVEN_HOME}·{@code M2_HOME} 의 mvn, 없으면 PATH 의 {@code mvn} — 배치 모드로 {@code test}.
   */
  public static List<String> defaultCommand() {
    for (String env : List.of("MAVEN_HOME", "M2_HOME")) {
      String home = System.getenv(env);
      if (home != null && Files.isExecutable(Path.of(home, "bin", "mvn"))) {
        return List.of(Path.of(home, "bin", "mvn").toString(), "-B", "test");
      }
    }
    return List.of("mvn", "-B", "test");
  }

  static Result run(List<String> command, Path project, Path log) throws IOException {
    Files.createDirectories(log.getParent());
    Process p;
    try {
      p =
          new ProcessBuilder(command)
              .directory(project.toFile())
              .redirectErrorStream(true)
              .redirectOutput(log.toFile())
              .start();
    } catch (IOException e) {
      Files.writeString(log, "빌드 명령을 시작하지 못했다: " + e.getMessage() + "\n", StandardCharsets.UTF_8);
      return new Result(command, 127, -1, -1, log);
    }
    try {
      if (!p.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
        p.destroyForcibly();
        Files.writeString(
            log,
            "\n" + TIMEOUT_MINUTES + "분 안에 끝나지 않았다\n",
            StandardCharsets.UTF_8,
            java.nio.file.StandardOpenOption.APPEND);
        return new Result(command, -1, -1, -1, log);
      }
    } catch (InterruptedException e) {
      p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new IOException("빌드 확인이 중단됐다", e);
    }
    int[] tests = tests(Files.readString(log, StandardCharsets.UTF_8));
    return new Result(command, p.exitValue(), tests[0], tests[1], log);
  }

  /** Surefire 의 마지막 {@code Tests run: n, Failures: f, Errors: e} → {n, f+e}. 없으면 {-1, -1}. */
  static int[] tests(String log) {
    Matcher m = SUREFIRE.matcher(log);
    int[] last = {-1, -1};
    while (m.find()) {
      last =
          new int[] {
            Integer.parseInt(m.group(1)),
            Integer.parseInt(m.group(2)) + Integer.parseInt(m.group(3))
          };
    }
    return last;
  }
}
