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
import java.util.Set;

/**
 * 지금(AS-IS) 프로젝트에 넣는 회귀(특성) 테스트(D-098). 바꾸기 전에 안전망부터: 원본 거래를 SYS-MRI 하네스로 돌려 얻은 결과를 기대값으로, 같은 원본
 * 실행기(Spring XML 빈 + iBATIS 2, 또는 Boot 2 + MyBatis 3 핸들러 MockMvc)를 레거시 모듈의 {@code src/test} 에 넣는다.
 * 그래서 {@code mvn test} 한 번이 운영 DB 없이 H2 로 지금 코드를 그대로 돌려 기록과 맞춘다 — 리팩터링·라이브러리 올림·SQL 수정 뒤 깨진 케이스가
 * "동작이 바뀐 곳"이다.
 *
 * <p>테스트 소스는 레거시 컴파일 수준(Java 8)에서 돈다: 텍스트 블록 대신 케이스 자료는 {@code
 * src/test/resources/sysmri/asis/<거래>/} ({@code cases.json}·{@code setup.sql}·{@code
 * asis.properties}), 테스트 클래스는 케이스마다 {@code @Test} 메서드 하나(이름에 케이스 설명). 비교 규칙
 * 원문(Canonical·DbState·TimeText·AgentJson·JsonText)은 하네스·TO-BE 테스트와 같은 파일이다. JUnit 4·5 둘 다 쓴다 (기본은
 * pom 에서 고른다). H2 는 테스트 의존성으로 있어야 한다 — 없으면 알린다.
 */
public final class AsIsTests {

  /** 테스트와 함께 싣는 지원 파일(테스트 패키지로 옮긴다). */
  static final List<String> SUPPORT =
      List.of("Canonical", "DbState", "TimeText", "AgentJson", "JsonText", "AsIsRun");

  /** 실행기 설정 중 경로인 것(모듈 기준으로 옮긴다). 실행 도구 {@code AsIsRun.PATHS} 와 같다. */
  static final Set<String> PATHS =
      Set.of("sqlmap.config", "spring.xml", "mybatis.config", "mybatis.mappers", "app.properties");

  public static final String DEFAULT_PACKAGE = "sysmri.asis";

  private AsIsTests() {}

  /**
   * 원본 실행기 설정을 기록 때 떠 둔 것.
   *
   * @param type 실행기 FQCN({@code sysmri.probe.LegacyTxProbe}·{@code LegacyApiProbe})
   * @param config 설정(경로는 절대 경로)
   * @param mode H2 호환 모드
   * @param tables 거래 뒤 상태를 보는 테이블
   */
  public record Probe(String type, Map<String, String> config, String mode, List<String> tables) {

    static Probe of(TxRunner r) {
      return new Probe(r.probe(), new LinkedHashMap<>(r.config()), r.mode(), r.tables());
    }

    String simpleName() {
      return type.substring(type.lastIndexOf('.') + 1);
    }
  }

  /**
   * 거래 하나의 회귀 테스트 재료.
   *
   * @param key 자료 폴더·클래스 이름 바탕(거래코드·API 묶음 이름)
   * @param label 사람이 읽는 거래 이름표(거래코드, REST 면 {@code 메서드 /경로})
   * @param legacy 원본 {@code 클래스#메서드}
   * @param module 레거시 모듈 폴더(테스트를 넣을 곳의 기본값)
   * @param setup 스키마 + 시드 문장
   * @param cases 케이스(입력은 실행기가 받는 모양 그대로)
   * @param golden 케이스 id → 원본 결과(정규화한 값)
   */
  public record Plan(
      String key,
      String label,
      String name,
      String legacy,
      Path module,
      Probe probe,
      List<String> setup,
      List<CharacterizationCase> cases,
      Map<String, Object> golden) {

    /** 하네스가 원본을 못 돌린 케이스(HARNESS_ERROR)는 뺀 케이스. */
    public List<CharacterizationCase> kept() {
      return cases.stream()
          .filter(
              c ->
                  golden.get(c.id()) instanceof Map<?, ?> m
                      && !"HARNESS_ERROR".equals(m.get("errCode")))
          .toList();
    }
  }

  /**
   * 쓴 테스트.
   *
   * @param junit JUnit 판(4·5)
   * @param missing 모듈 빌드 파일에 없는 테스트 의존성(사람이 더할 것)
   */
  public record Written(
      Path module,
      String testPackage,
      int junit,
      List<String> testClasses,
      List<String> files,
      int cases,
      List<String> missing) {}

  /**
   * @param module 레거시 모듈 폴더(그 {@code src/test} 아래에 쓴다)
   * @param junit 4·5, 0 이면 모듈 빌드 파일에서 고른다
   */
  public static Written write(Path module, List<Plan> plans, String pkg, int junit)
      throws IOException {
    if (plans.isEmpty()) {
      throw new IllegalArgumentException("거래가 없다");
    }
    String build = buildText(module);
    int j = junit == 0 ? junitOf(build) : junit;
    String p = pkg == null || pkg.isBlank() ? DEFAULT_PACKAGE : pkg;
    Path javaDir = Path.of("src/test/java").resolve(p.replace('.', '/'));
    List<String> files = new ArrayList<>();
    for (String k : SUPPORT) {
      files.add(put(module, javaDir.resolve(k + ".java"), support(k, p)));
    }
    Set<String> probes = new java.util.TreeSet<>();
    plans.forEach(x -> probes.add(x.probe().simpleName()));
    for (String probe : probes) {
      files.add(
          put(
              module,
              Path.of("src/test/java/sysmri/probe/" + probe + ".java"),
              "// SYS-MRI 원본 실행기 — 차등 검증 하네스와 같은 원문이다(D-098). 고치지 말고 sysmri asis-tests 로 다시 넣는다.\n"
                  + resource(probe + ".java.txt")));
    }
    List<String> classes = new ArrayList<>();
    int cases = 0;
    for (Plan plan : plans) {
      String dir = "src/test/resources/sysmri/asis/" + dirName(plan) + "/";
      Map<String, String> config = moduleConfig(module, plan, dir, files);
      files.add(put(module, Path.of(dir + "asis.properties"), properties(plan, config)));
      files.add(put(module, Path.of(dir + "setup.sql"), setupSql(plan)));
      files.add(put(module, Path.of(dir + "cases.json"), casesJson(plan)));
      String cls = className(plan) + "AsIsRegressionTest";
      files.add(put(module, javaDir.resolve(cls + ".java"), testClass(p, cls, plan, j)));
      classes.add(p + "." + cls);
      cases += plan.kept().size();
    }
    return new Written(module, p, j, classes, files, cases, missing(build, j));
  }

  /** 모듈 빌드 파일(pom.xml·build.gradle·build.gradle.kts) 원문, 없으면 빈 문자열. */
  static String buildText(Path module) throws IOException {
    StringBuilder sb = new StringBuilder();
    for (String f : List.of("pom.xml", "build.gradle", "build.gradle.kts")) {
      Path b = module.resolve(f);
      if (Files.isRegularFile(b)) {
        sb.append(Files.readString(b, StandardCharsets.UTF_8)).append('\n');
      }
    }
    return sb.toString();
  }

  /** JUnit 판: Jupiter 나 Boot 테스트 스타터(2.2 이상은 Jupiter)가 보이면 5, 아니면 4(레거시 관행). */
  static int junitOf(String build) {
    return build.contains("junit-jupiter") || build.contains("spring-boot-starter-test") ? 5 : 4;
  }

  /** 빌드 파일에 안 보이는 테스트 의존성. */
  static List<String> missing(String build, int junit) {
    List<String> out = new ArrayList<>();
    if (!build.contains("com.h2database") && !build.contains("<artifactId>h2</artifactId>")) {
      out.add("com.h2database:h2 (test) — Java 8 이면 2.2.224, 11 이상이면 2.3.232");
    }
    if (junit == 5
        && !build.contains("junit-jupiter")
        && !build.contains("spring-boot-starter-test")) {
      out.add("org.junit.jupiter:junit-jupiter:5.10.2 (test)");
    }
    if (junit == 4
        && !build.contains("<artifactId>junit</artifactId>")
        && !build.contains("junit:junit")) {
      out.add("junit:junit:4.13.2 (test)");
    }
    if (build.contains("spring-boot")
        && !build.contains("spring-boot-starter-test")
        && !build.contains("spring-test")) {
      out.add("org.springframework:spring-test (test) — REST 실행기가 MockMvc 를 쓴다");
    }
    return out;
  }

  /** 실행기 설정을 모듈 기준 상대 경로로. iBATIS 설정 사본(검증 DB 트랜잭션 관리자를 끼운 것)은 자료 폴더로 옮긴다. */
  private static Map<String, String> moduleConfig(
      Path module, Plan plan, String dir, List<String> files) throws IOException {
    Path base = module.toAbsolutePath().normalize();
    Map<String, String> out = new LinkedHashMap<>();
    for (Map.Entry<String, String> e : plan.probe().config().entrySet()) {
      String k = e.getKey();
      String v = e.getValue() == null ? "" : e.getValue();
      if (k.equals("jdbc.url")) {
        continue;
      }
      if (k.equals("sqlmap.config") && !v.isEmpty()) {
        String copy = dir + "sql-map-config.xml";
        files.add(put(module, Path.of(copy), Files.readString(Path.of(v), StandardCharsets.UTF_8)));
        out.put(k, copy);
        continue;
      }
      if (PATHS.contains(k) && !v.isEmpty()) {
        List<String> rel = new ArrayList<>();
        for (String one :
            v.split(
                k.equals("spring.xml")
                    ? java.util.regex.Pattern.quote(java.io.File.pathSeparator)
                    : "\n")) {
          if (one.isBlank()) {
            continue;
          }
          Path f = Path.of(one).toAbsolutePath().normalize();
          rel.add(
              f.startsWith(base)
                  ? base.relativize(f).toString().replace('\\', '/')
                  : f.toString().replace('\\', '/'));
        }
        out.put(k, String.join("\n", rel));
        continue;
      }
      out.put(k, v);
    }
    return out;
  }

  private static String properties(Plan plan, Map<String, String> config) {
    StringBuilder sb =
        new StringBuilder("# SYS-MRI AS-IS 회귀 테스트 설정(D-098) — ")
            .append(plan.label())
            .append(' ')
            .append(plan.name())
            .append(" (")
            .append(plan.legacy())
            .append(")\n# 경로는 모듈 폴더 기준이다. 원본 실행기가 운영 데이터소스 대신 H2 를 끼워 지금 코드를 그대로 부른다.\n");
    prop(sb, "sysmri.tx", plan.label());
    prop(sb, "sysmri.probe", plan.probe().type());
    prop(sb, "sysmri.h2.mode", plan.probe().mode());
    prop(sb, "sysmri.tables", String.join(",", plan.probe().tables()));
    config.forEach((k, v) -> prop(sb, k, v));
    return sb.toString();
  }

  /** properties 한 줄 — 여러 줄 값은 {@code \n\} 이어 쓰기로 한 줄에 하나씩 보이게. */
  private static void prop(StringBuilder sb, String key, String value) {
    sb.append(key).append('=');
    String[] lines = value.split("\n", -1);
    for (int i = 0; i < lines.length; i++) {
      sb.append(escape(lines[i], i == 0));
      if (i + 1 < lines.length) {
        sb.append("\\n\\\n    ");
      }
    }
    sb.append('\n');
  }

  private static String escape(String v, boolean first) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < v.length(); i++) {
      char c = v.charAt(i);
      if (c == '\\') {
        sb.append("\\\\");
      } else if (c == ' ' && i == 0) {
        sb.append("\\ ");
      } else if (c < 0x20) {
        sb.append(String.format("\\u%04x", (int) c));
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  /** 스키마·시드 — 문장마다 {@code ;} 한 줄로 끝낸다(실행 도구가 그 줄로 나눈다). */
  static String setupSql(Plan plan) {
    StringBuilder sb =
        new StringBuilder(
            "-- SYS-MRI AS-IS 회귀 테스트 검증 DB(H2) 스키마·시드 — 기록 때와 같다. 문장은 ';' 한 줄로 끝난다.\n");
    for (String s : plan.setup()) {
      sb.append(s.strip()).append("\n;\n");
    }
    return sb.toString();
  }

  /** 케이스: id·설명·입력(실행기가 받는 모양)·기대값(지금 코드가 낸 결과). 한 케이스 한 줄. */
  static String casesJson(Plan plan) {
    List<CharacterizationCase> kept = plan.kept();
    StringBuilder sb = new StringBuilder("[\n");
    for (int i = 0; i < kept.size(); i++) {
      CharacterizationCase c = kept.get(i);
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", c.id());
      row.put("label", c.label());
      row.put("input", c.input());
      row.put("expected", plan.golden().get(c.id()));
      sb.append("  ").append(AgentJson.write(row)).append(i + 1 < kept.size() ? ",\n" : "\n");
    }
    return sb.append("]\n").toString();
  }

  static String testClass(String pkg, String cls, Plan plan, int junit) {
    StringBuilder sb = new StringBuilder();
    sb.append("package ").append(pkg).append(";\n\n");
    if (junit == 5) {
      sb.append(
          "import org.junit.jupiter.api.DisplayName;\nimport org.junit.jupiter.api.Test;\n\n");
    } else {
      sb.append("import org.junit.Test;\n\n");
    }
    sb.append("/**\n")
        .append(" * SYS-MRI 가 지금 코드에 넣은 회귀(특성) 테스트(D-098) — ")
        .append(javadoc(plan.label() + " " + plan.name()))
        .append("\n * 원본: {@code ")
        .append(plan.legacy())
        .append("}\n *\n")
        .append(
            " * <p>기대값은 사람이 쓴 값이 아니라 지금 코드를 H2 검증 DB 로 그대로 돌려 기록한 결과다. 고치기 전에는 모두 통과해야 하고, 고친 뒤 깨지는\n")
        .append(" * 케이스가 동작이 바뀐 곳이다 — 의도한 변경이면 {@code sysmri asis-tests} 로 다시 만든다. 자료:\n")
        .append(" * {@code src/test/resources/sysmri/asis/")
        .append(dirName(plan))
        .append("/}(cases.json·setup.sql·asis.properties).\n */\n");
    sb.append(junit == 5 ? "" : "public ").append("class ").append(cls).append(" {\n\n");
    sb.append("  private static final AsIsRun RUN = AsIsRun.load(\"")
        .append(dirName(plan))
        .append("\");\n");
    Set<String> names = new java.util.HashSet<>();
    for (CharacterizationCase c : plan.kept()) {
      sb.append("\n  /** ")
          .append(javadoc(c.label()))
          .append(" — 입력 {@code ")
          .append(javadoc(AgentJson.write(c.input())))
          .append("} → ")
          .append(javadoc(summary(plan.golden().get(c.id()))))
          .append(" */\n  @Test\n");
      if (junit == 5) {
        sb.append("  @DisplayName(\"")
            .append(c.id())
            .append(' ')
            .append(c.label().replace("\\", "\\\\").replace("\"", "\\\""))
            .append("\")\n  void ");
      } else {
        sb.append("  public void ");
      }
      sb.append(methodName(c, names))
          .append("() {\n    RUN.check(\"")
          .append(c.id())
          .append("\");\n  }\n");
    }
    return sb.append("}\n").toString();
  }

  /** 기대값 한 줄 요약: 응답 코드·HTTP 상태·데이터 행 수·바뀐 테이블. */
  static String summary(Object expected) {
    if (!(expected instanceof Map<?, ?> m)) {
      return String.valueOf(expected);
    }
    List<String> parts = new ArrayList<>();
    if (m.get("status") != null) {
      parts.add("HTTP " + m.get("status"));
    }
    if (m.get("errCode") != null) {
      parts.add("errCode " + m.get("errCode"));
    }
    Object data = m.get("data");
    if (data instanceof List<?> l) {
      parts.add("data " + l.size() + "행");
    } else if (data != null) {
      parts.add("data 있음");
    }
    if (m.get("db") instanceof Map<?, ?> db) {
      parts.add("테이블 변경 " + db.keySet());
    }
    if (m.get("ext") instanceof List<?> ext) {
      parts.add("외부 연동 " + ext.size() + "회");
    }
    return parts.isEmpty() ? "응답" : String.join(" · ", parts);
  }

  /** 케이스 메서드 이름: {@code c03_acctNo_앞뒤_공백}(한글도 자바 식별자다). */
  static String methodName(CharacterizationCase c, Set<String> used) {
    String tail = c.label().replaceAll("[^\\p{L}\\p{Nd}]+", "_").replaceAll("^_+|_+$", "");
    if (tail.length() > 40) {
      tail = tail.substring(0, 40).replaceAll("_+$", "");
    }
    String name = tail.isEmpty() ? c.id() : c.id() + "_" + tail;
    String out = name;
    for (int n = 2; !used.add(out); n++) {
      out = name + "_" + n;
    }
    return out;
  }

  /** 클래스 이름 바탕: 거래코드, REST 면 경로 마디({@code /inquiry/{inqNo}} → {@code InquiryInqNo}). */
  static String className(Plan plan) {
    String from =
        plan.label().matches("[A-Z]+ /.*")
            ? plan.label().substring(plan.label().indexOf(' '))
            : plan.key();
    StringBuilder sb = new StringBuilder();
    for (String part : from.split("[^A-Za-z0-9]+")) {
      if (!part.isEmpty()) {
        sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
      }
    }
    String s = sb.toString();
    return s.isEmpty() || !Character.isJavaIdentifierStart(s.charAt(0)) ? "Tx" + s : s;
  }

  static String dirName(Plan plan) {
    return plan.key()
        .toLowerCase(Locale.ROOT)
        .replaceAll("[^a-z0-9]+", "-")
        .replaceAll("^-|-$", "");
  }

  private static String javadoc(String s) {
    return s.replace("*/", "*&#47;").replace("\n", " ").replace("@", "&#64;");
  }

  static String support(String name, String pkg) {
    String src =
        name.equals("AsIsRun")
            ? resource("AsIsRun.java.txt")
            : resource("kit/" + name + ".java.txt");
    String body = CharacterizationTests.repackage(src, pkg);
    return "// SYS-MRI 가 넣은 AS-IS 회귀 테스트 지원 파일("
        + name
        + ") — 비교 규칙 원문이다(D-098). 고치지 말고 sysmri asis-tests 로 다시 넣는다.\n"
        + body;
  }

  private static String put(Path module, Path rel, String text) throws IOException {
    Path f = module.resolve(rel);
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
    return rel.toString().replace('\\', '/');
  }

  private static String resource(String name) {
    try (InputStream in = AsIsTests.class.getResourceAsStream(name)) {
      if (in == null) {
        throw new UncheckedIOException(new IOException("자원이 없다: " + name));
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * 실행 결과.
   *
   * @param compiled 원본·테스트가 컴파일됐나
   * @param results 케이스별 결과
   * @param log 컴파일·JUnit 로그
   */
  public record Run(boolean compiled, ToBeResults results, Path log) {}

  /**
   * 사람 손으로는 레거시 모듈에서 {@code mvn test} 와 같다: 원본 {@code src/main/java} 와 넣은 테스트를 원본 라이브러리로
   * 컴파일(--release 8)해 별도 JVM 에서 JUnit 콘솔 런처로 돌린다(JUnit 4 테스트는 vintage 엔진).
   *
   * @param legacy 원본 라이브러리(H2 포함)
   * @param junit JUnit 콘솔 런처(+ JUnit 4)
   * @param work 클래스·로그·결과 줄을 둘 폴더(모듈 밖)
   */
  public static Run run(Written w, List<Path> legacy, List<Path> junit, Path work)
      throws IOException {
    Files.createDirectories(work);
    Path log = work.resolve("junit.log");
    Path results = work.resolve("results.jsonl");
    Files.deleteIfExists(results);
    // JUnit 을 앞에: 원본 테스트 의존성에 든 옛 Jupiter API(Boot 2.2 = 5.5)가 콘솔 런처 엔진과 섞이지 않게
    List<Path> libs = new ArrayList<>(junit);
    libs.addAll(legacy);
    List<Path> sources = new ArrayList<>(JavaBuild.javaFiles(w.module().resolve("src/main/java")));
    for (Path f : JavaBuild.javaFiles(w.module().resolve("src/test/java"))) {
      String rel = w.module().resolve("src/test/java").relativize(f).toString().replace('\\', '/');
      // 넣은 것만 컴파일한다 — 원래 있던 테스트는 이 실행과 상관없다
      if (rel.startsWith(w.testPackage().replace('.', '/') + "/")
          || rel.startsWith("sysmri/probe/")) {
        sources.add(f);
      }
    }
    Path classes = work.resolve("classes");
    JavaBuild.Result r = JavaBuild.compile(sources, libs, classes, LegacyHarness.RELEASE, true);
    if (!r.ok()) {
      Files.writeString(log, "컴파일 실패:\n" + r.log(), StandardCharsets.UTF_8);
      return new Run(false, new ToBeResults(List.of()), log);
    }
    List<Path> cp =
        new ArrayList<>(
            List.of(
                classes,
                w.module().resolve("src/main/resources"),
                w.module().resolve("src/test/resources")));
    cp.addAll(libs);
    List<String> cmd =
        new ArrayList<>(
            List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dsysmri.asis.results=" + results,
                "-Dsysmri.asis.basedir=" + w.module().toAbsolutePath().normalize(),
                "-cp",
                cp.stream()
                    .map(Path::toString)
                    .collect(java.util.stream.Collectors.joining(java.io.File.pathSeparator)),
                "org.junit.platform.console.ConsoleLauncher",
                "execute",
                "--disable-banner",
                "--disable-ansi-colors",
                "--details=summary"));
    for (String c : w.testClasses()) {
      cmd.add("--select-class");
      cmd.add(c);
    }
    Process p =
        new ProcessBuilder(cmd)
            .directory(w.module().toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start();
    try {
      if (!p.waitFor(
          CharacterizationTests.TIMEOUT_MINUTES, java.util.concurrent.TimeUnit.MINUTES)) {
        p.destroyForcibly();
      }
    } catch (InterruptedException e) {
      p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new IOException("JUnit 실행이 중단됐다", e);
    }
    return new Run(true, ToBeResults.read(results), log);
  }

  /** 결과 보고서(마크다운): 거래별 케이스·통과·깨짐, 깨진 케이스의 다른 자리(기록 → 지금). */
  public static String markdown(Written w, Run run, List<Plan> plans) {
    StringBuilder sb = new StringBuilder("# AS-IS 회귀 테스트 결과\n\n");
    sb.append("모듈 `")
        .append(w.module())
        .append("` 에 JUnit ")
        .append(w.junit())
        .append(" 테스트 ")
        .append(w.testClasses().size())
        .append("개 클래스 · 케이스 ")
        .append(w.cases())
        .append("개를 넣었다. 기대값은 지금 코드를 H2 검증 DB 로 돌려 기록한 결과다(LLM 없음).\n\n");
    if (!w.missing().isEmpty()) {
      sb.append("**모듈 빌드 파일에 더할 테스트 의존성:**\n\n");
      w.missing().forEach(m -> sb.append("- ").append(m).append('\n'));
      sb.append('\n');
    }
    if (run == null) {
      return sb.toString();
    }
    if (!run.compiled()) {
      return sb.append("컴파일 실패 — `").append(run.log()).append("`\n").toString();
    }
    ToBeResults r = run.results();
    sb.append("| 거래 | 케이스 | 통과 | 깨짐 |\n| --- | ---: | ---: | ---: |\n");
    for (Plan p : plans) {
      List<ToBeResults.Row> rows = r.rows().stream().filter(x -> x.tx().equals(p.label())).toList();
      long ok = rows.stream().filter(ToBeResults.Row::pass).count();
      sb.append("| ")
          .append(p.label())
          .append(' ')
          .append(p.name())
          .append(" | ")
          .append(rows.size())
          .append(" | ")
          .append(ok)
          .append(" | ")
          .append(rows.size() - ok)
          .append(" |\n");
    }
    sb.append("| **합계** | **")
        .append(r.rows().size())
        .append("** | **")
        .append(r.passed())
        .append("** | **")
        .append(r.failed())
        .append("** |\n");
    for (ToBeResults.Row row : r.rows()) {
      if (row.pass()) {
        continue;
      }
      sb.append("\n- **")
          .append(row.tx())
          .append(' ')
          .append(row.id())
          .append("** 입력 `")
          .append(AgentJson.write(row.input()))
          .append("`\n");
      for (String d : ToBeResults.differences(row.expected(), row.actual())) {
        sb.append("  - `").append(d.replace("`", "'")).append("`\n");
      }
    }
    return sb.toString();
  }
}
