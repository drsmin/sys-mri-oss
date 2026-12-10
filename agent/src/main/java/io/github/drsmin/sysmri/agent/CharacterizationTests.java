package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 통과한 생성 프로젝트에 JUnit 특성 테스트를 넣는다(D-035). 기대값은 LLM 이 쓰지 않는다 — 원본을 실제로 돌린 결과(골든)를 그대로 옮긴다. 테스트는 에이전트와
 * 같은 실행기({@code TargetTxProbe})와 같은 비교 정규화 원문({@link Canonical}·{@link DbState}·{@link
 * TimeText}·{@link AgentJson})을 패키지만 바꿔 싣는다 — 하네스와 테스트가 다른 규칙으로 비교하면 "검증은 통과, 테스트는 실패" 가 생긴다.
 *
 * <p>JUnit 클래스패스를 주면 그 테스트를 실제로 컴파일·실행해(별도 JVM, JUnit 콘솔 런처) 통과를 확인한다.
 */
final class CharacterizationTests {

  /** 테스트와 함께 싣는 비교 정규화 원문(에이전트 소스 그대로, 빌드가 자원으로 복사한다). */
  static final List<String> KIT = List.of("Canonical", "DbState", "TimeText", "AgentJson");

  /** 거래 테스트 클래스 곁에 싣는 지원 파일 전부(비교 정규화 원문 + 실행기). 모은 프로젝트에선 하나로 줄인다({@link SharedKit}, D-064). */
  static final List<String> SUPPORT =
      List.of("Canonical", "DbState", "TimeText", "AgentJson", "TargetTxProbe");

  static final long TIMEOUT_MINUTES = 10;
  private static final String LAUNCHER = "org.junit.platform.console.ConsoleLauncher";
  private static final Pattern COUNT =
      Pattern.compile("\\[\\s*(\\d+) tests (successful|failed)\\s*]");

  private CharacterizationTests() {}

  /**
   * 쓴 테스트.
   *
   * @param project 생성 프로젝트 폴더
   * @param testClass 테스트 클래스 FQCN(한 JVM 에서 여럿 돌릴 때는 쉼표로)
   * @param files 쓴 파일(프로젝트 기준)
   * @param cases 테스트 케이스 수
   */
  record Written(Path project, String testClass, List<String> files, int cases) {

    Written {
      files = List.copyOf(files);
    }
  }

  /**
   * 실행 결과.
   *
   * @param ran 실행했나(JUnit 클래스패스가 없으면 false)
   * @param succeeded 통과한 테스트 수
   * @param failed 실패한 테스트 수
   * @param log 실행 로그(프로젝트 밖, 시도 폴더)
   */
  record Result(Written written, boolean ran, int succeeded, int failed, Path log) {

    boolean passed() {
      return ran && failed == 0 && succeeded == written.cases();
    }
  }

  /**
   * @param setup 스키마 + 시드 문장(차등 검증과 같은 것)
   * @param expected 특성 케이스·원본 결과·상태를 비교할 테이블
   */
  static Written write(
      Path project,
      TransactionSlice s,
      String pkg,
      List<String> setup,
      TargetAttempts.Expected expected)
      throws IOException {
    return write(project, s, pkg, "", setup, expected);
  }

  /**
   * @param commonPkg 생성 코드가 쓰는 이미 모은 공통 타입 패키지(D-062, 없으면 빈 문자열) — 기대값에 적어 실행기가 그 패키지도 스캔한다
   */
  static Written write(
      Path project,
      TransactionSlice s,
      String pkg,
      String commonPkg,
      List<String> setup,
      TargetAttempts.Expected expected)
      throws IOException {
    List<CharacterizationCase> cases = expected.cases();
    Map<String, Object> golden = expected.golden();
    List<String> tables = expected.tables();
    String testPkg = pkg + ".characterization";
    String dir = s.txCode().isEmpty() ? s.serviceMethod() : s.txCode();
    String key = dir.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    String cls = Character.toUpperCase(key.charAt(0)) + key.substring(1) + "CharacterizationTest";
    String spec = "/sysmri/" + key + "/characterization.json";
    Path javaDir = Path.of("src/test/java").resolve(testPkg.replace('.', '/'));
    List<String> files = new ArrayList<>();
    for (String k : SUPPORT) {
      files.add(put(project, javaDir.resolve(k + ".java"), support(k, testPkg)));
    }
    List<Map<String, Object>> rows = new ArrayList<>();
    for (CharacterizationCase c : cases) {
      Object want = golden.get(c.id());
      if (!(want instanceof Map<?, ?> m) || "HARNESS_ERROR".equals(m.get("errCode"))) {
        continue;
      }
      Map<String, Object> kept = new LinkedHashMap<>();
      m.forEach((k, v) -> kept.put(String.valueOf(k), v));
      // MCI 응답 전문은 채널 하네스가 있어야 비교된다(D-030·031)
      kept.remove("mci");
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", c.id());
      row.put("label", c.label());
      row.put("input", c.input());
      row.put("expected", kept);
      rows.add(row);
    }
    Map<String, Object> doc = new LinkedHashMap<>();
    doc.put("tx", s.txCode());
    doc.put("legacy", s.serviceClass() + "#" + s.serviceMethod());
    doc.put("package", pkg);
    if (!commonPkg.isEmpty()) {
      // 키 순서는 package·portsPackage·commonPackage(모을 때 넣는 자리와 같게, D-061)
      doc.put("commonPackage", commonPkg);
    }
    doc.put("method", s.serviceMethod());
    doc.put("inputSingle", s.inputs().isEmpty() ? "" : s.inputs().get(0).name());
    doc.put("tables", tables);
    doc.put("setup", setup);
    doc.put("cases", rows);
    files.add(put(project, Path.of("src/test/resources").resolve(spec.substring(1)), json(doc)));
    String test =
        resource("CharacterizationTest.java.txt")
            .replace("${package}", testPkg)
            .replace("${class}", cls)
            .replace("${tx}", s.txCode())
            .replace("${name}", s.name())
            .replace("${legacy}", s.serviceClass() + "#" + s.serviceMethod())
            .replace("${count}", String.valueOf(rows.size()))
            .replace("${spec}", spec);
    files.add(put(project, javaDir.resolve(cls + ".java"), test));
    return new Written(project, testPkg + "." + cls, files, rows.size());
  }

  /**
   * 쓴 테스트를 컴파일(--release 21)해 별도 JVM 에서 JUnit 콘솔 런처로 돌린다.
   *
   * @param mainClasses 생성 코드를 컴파일한 폴더(검증 때 만든 것)
   * @param work 테스트 클래스·로그를 둘 폴더(프로젝트 밖)
   */
  static Result run(
      Written w, Path mainClasses, List<Path> targetLibs, List<Path> junitLibs, Path work)
      throws IOException {
    Files.createDirectories(work);
    Path log = work.resolve("junit.log");
    if (junitLibs.isEmpty()) {
      return new Result(w, false, 0, 0, log);
    }
    List<Path> libs = new ArrayList<>(List.of(mainClasses));
    libs.addAll(targetLibs);
    libs.addAll(junitLibs);
    Path classes = work.resolve("test-classes");
    JavaBuild.Result r =
        JavaBuild.compile(
            JavaBuild.javaFiles(w.project().resolve("src/test/java")),
            libs,
            classes,
            TargetAttempts.RELEASE);
    if (!r.ok()) {
      Files.writeString(log, "테스트 컴파일 실패:\n" + r.log(), StandardCharsets.UTF_8);
      return new Result(w, true, 0, w.cases(), log);
    }
    List<Path> cp =
        new ArrayList<>(
            List.of(
                classes,
                w.project().resolve("src/test/resources"),
                mainClasses,
                w.project().resolve("src/main/resources")));
    cp.addAll(targetLibs);
    cp.addAll(junitLibs);
    List<String> cmd =
        new ArrayList<>(
            List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                cp.stream()
                    .map(Path::toString)
                    .collect(Collectors.joining(java.io.File.pathSeparator)),
                LAUNCHER,
                "execute",
                "--disable-banner",
                "--disable-ansi-colors",
                "--details=tree"));
    // 여러 거래를 모은 프로젝트는 테스트 클래스 여럿을 한 JVM 에서(mvn test 와 같게, D-043)
    for (String c : w.testClass().split(",")) {
      cmd.add("--select-class");
      cmd.add(c.strip());
    }
    Process p =
        new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    try {
      if (!p.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
        p.destroyForcibly();
        Files.writeString(
            log,
            "\n" + TIMEOUT_MINUTES + "분 안에 끝나지 않았다\n",
            StandardCharsets.UTF_8,
            java.nio.file.StandardOpenOption.APPEND);
        return new Result(w, true, 0, w.cases(), log);
      }
    } catch (InterruptedException e) {
      p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new IOException("JUnit 실행이 중단됐다", e);
    }
    String text = Files.readString(log, StandardCharsets.UTF_8);
    int ok = 0;
    int bad = 0;
    Matcher m = COUNT.matcher(text);
    while (m.find()) {
      if (m.group(2).equals("successful")) {
        ok = Integer.parseInt(m.group(1));
      } else {
        bad = Integer.parseInt(m.group(1));
      }
    }
    if (p.exitValue() != 0 && bad == 0) {
      bad = Math.max(1, w.cases() - ok);
    }
    return new Result(w, true, ok, bad, log);
  }

  /** 지원 파일 하나의 원문(머리 주석 + 에이전트 원문, 패키지만 {@code pkg}). */
  static String support(String name, String pkg) {
    String src =
        KIT.contains(name) ? resource("kit/" + name + ".java.txt") : resource(name + ".java.txt");
    return header(name) + repackage(src, pkg);
  }

  /** 원본 파일의 첫 package 선언을 바꾼다. */
  static String repackage(String source, String pkg) {
    return source.replaceFirst("(?m)^package\\s+[\\w.]+;", "package " + pkg + ";");
  }

  private static String header(String name) {
    return "// SYS-MRI 현대화 에이전트가 넣은 특성 테스트 지원 파일("
        + name
        + ") — 차등 검증 하네스와 같은 원문이다. 고치지 말고 에이전트를 다시 돌린다.\n";
  }

  private static String put(Path project, Path rel, String text) throws IOException {
    Path f = project.resolve(rel);
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
    return rel.toString().replace('\\', '/');
  }

  /** 사람이 diff 로 읽게 케이스를 한 줄씩 쓴다. */
  private static String json(Map<String, Object> doc) {
    StringBuilder sb = new StringBuilder("{\n");
    List<Map.Entry<String, Object>> es = new ArrayList<>(doc.entrySet());
    for (int i = 0; i < es.size(); i++) {
      Map.Entry<String, Object> e = es.get(i);
      sb.append("  ").append(AgentJson.write(e.getKey())).append(": ");
      if (e.getValue() instanceof List<?> l
          && (e.getKey().equals("cases") || e.getKey().equals("setup"))) {
        sb.append("[\n");
        for (int j = 0; j < l.size(); j++) {
          sb.append("    ")
              .append(AgentJson.write(l.get(j)))
              .append(j + 1 < l.size() ? ",\n" : "\n");
        }
        sb.append("  ]");
      } else {
        sb.append(AgentJson.write(e.getValue()));
      }
      sb.append(i + 1 < es.size() ? ",\n" : "\n");
    }
    return sb.append("}\n").toString();
  }

  private static String resource(String name) {
    try (InputStream in = CharacterizationTests.class.getResourceAsStream(name)) {
      if (in == null) {
        throw new UncheckedIOException(new IOException("자원이 없다: " + name));
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
