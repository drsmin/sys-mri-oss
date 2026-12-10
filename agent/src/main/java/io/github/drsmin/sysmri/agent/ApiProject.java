package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 통과한 API 코드(D-095)를 원본 없이도 서게 한다: 원본 결과를 기대값으로 고정한 JUnit 특성 테스트(실행기 {@code TargetApiProbe}·비교 정규화
 * 원문을 그대로 싣는다), 검증에 쓴 Spring Boot 버전의 {@code pom.xml}, 실행 클래스(없으면), README.
 */
final class ApiProject {

  static final List<String> SUPPORT =
      List.of("Canonical", "DbState", "TimeText", "AgentJson", "TargetApiProbe");

  private ApiProject() {}

  static CharacterizationTests.Written write(
      Path project, ApiSlice s, String pkg, ApiRun run, List<Path> targetLibs) throws IOException {
    String key = s.slug();
    String testPkg = pkg + ".characterization";
    String cls = Character.toUpperCase(key.charAt(0)) + key.substring(1) + "CharacterizationTest";
    List<String> files = new ArrayList<>();
    int rows = tests(project, s, pkg, run, cls, files);
    build(project, s, pkg, targetLibs, testPkg + "." + cls, rows);
    return new CharacterizationTests.Written(project, testPkg + "." + cls, files, rows);
  }

  /** 지원 파일·기대값 JSON·테스트 클래스를 쓰고 기대값이 있는 케이스 수를 돌려준다. */
  private static int tests(
      Path project, ApiSlice s, String pkg, ApiRun run, String cls, List<String> files)
      throws IOException {
    String key = s.slug();
    String testPkg = pkg + ".characterization";
    String spec = "/sysmri/" + key + "/characterization.json";
    Path javaDir = Path.of("src/test/java").resolve(testPkg.replace('.', '/'));
    for (String k : SUPPORT) {
      files.add(
          put(project, javaDir.resolve(k + ".java"), CharacterizationTests.support(k, testPkg)));
    }
    List<Map<String, Object>> rows = new ArrayList<>();
    for (CharacterizationCase c : run.cases()) {
      Object want = run.golden().get(c.id());
      if (!(want instanceof Map<?, ?> m) || "HARNESS_ERROR".equals(m.get("errCode"))) {
        continue;
      }
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", c.id());
      row.put("label", c.label());
      row.put("input", c.input());
      row.put("expected", want);
      rows.add(row);
    }
    Map<String, Object> doc = new LinkedHashMap<>();
    doc.put("api", s.verb() + " " + s.path());
    doc.put("legacy", s.handlerClass() + "#" + s.handlerMethod());
    doc.put("package", pkg);
    doc.put("messages", ApiAgent.resources(project.resolve("src/main/resources")).bundles());
    doc.put("tables", run.state());
    doc.put("setup", run.setup());
    doc.put("cases", rows);
    files.add(put(project, Path.of("src/test/resources").resolve(spec.substring(1)), json(doc)));
    String test =
        resource("ApiCharacterizationTest.java.txt")
            .replace("${package}", testPkg)
            .replace("${class}", cls)
            .replace("${verb}", s.verb())
            .replace("${path}", s.path())
            .replace("${legacy}", s.handlerClass() + "#" + s.handlerMethod())
            .replace("${count}", String.valueOf(rows.size()))
            .replace("${spec}", spec);
    files.add(put(project, javaDir.resolve(cls + ".java"), test));
    return rows.size();
  }

  /**
   * 옮긴 메시지 묶음을 Boot 가 읽게 한다({@code spring.messages.basename}). 하네스(TargetApiProbe)는 묶음을 직접 올려 이것
   * 없이도 통과하지만, 실제 Boot 앱은 기본 이름({@code messages})만 찾아 업무 오류 메시지 조회가 500 이 된다 — REST TO-BE
   * 검증(D-097)이 @SpringBootTest 로 띄워 잡았다. 앱 설정 파일이 이미 있으면 건드리지 않는다.
   */
  private static void messageConfig(Path project) throws IOException {
    Path res = project.resolve("src/main/resources");
    List<String> bundles = ApiAgent.resources(res).bundles();
    if (bundles.isEmpty()
        || java.util.stream.Stream.of(
                "application.properties", "application.yml", "application.yaml")
            .anyMatch(f -> Files.exists(res.resolve(f)))) {
      return;
    }
    put(
        project,
        Path.of("src/main/resources/application.properties"),
        "# SYS-MRI 현대화 에이전트가 넣은 설정 — 원본에서 옮긴 메시지 묶음(UTF-8)\n"
            + "spring.messages.basename="
            + String.join(
                ",", bundles.stream().map(b -> b.replaceFirst("^classpath:", "")).toList())
            + "\nspring.messages.encoding=UTF-8\n");
  }

  /** {@code pom.xml}·실행 클래스(없으면)·README. */
  private static void build(
      Path project, ApiSlice s, String pkg, List<Path> targetLibs, String test, int cases)
      throws IOException {
    String key = s.slug();
    String boot = ProjectBuild.bootVersion(targetLibs);
    String api = s.verb() + " " + s.path();
    String about = "API " + api + " ← 원본 " + s.handlerClass() + "#" + s.handlerMethod();
    put(project, Path.of("pom.xml"), ProjectBuild.pom(pkg, key, boot, about, s.name()));
    messageConfig(project);
    if (!hasBootApp(project.resolve("src/main/java"))) {
      String app = Character.toUpperCase(key.charAt(0)) + key.substring(1) + "Application";
      put(
          project,
          Path.of("src/main/java").resolve(pkg.replace('.', '/')).resolve(app + ".java"),
          """
          package %1$s;

          import org.springframework.boot.SpringApplication;
          import org.springframework.boot.autoconfigure.SpringBootApplication;

          /** SYS-MRI 현대화 에이전트가 넣은 실행 클래스 — API %3$s. */
          @SpringBootApplication
          public class %2$s {

            public static void main(String[] args) {
              SpringApplication.run(%2$s.class, args);
            }
          }
          """
              .formatted(pkg, app, api));
    }
    put(project, Path.of("README.md"), readme(s, pkg, boot, test, cases));
  }

  private static boolean hasBootApp(Path main) throws IOException {
    for (Path f : JavaBuild.javaFiles(main)) {
      if (Files.readString(f, StandardCharsets.UTF_8).contains("@SpringBootApplication")) {
        return true;
      }
    }
    return false;
  }

  private static String readme(ApiSlice s, String pkg, String boot, String test, int cases) {
    return """
        # %1$s — SYS-MRI 현대화 결과

        원본 `%2$s#%3$s`(Spring Boot 2 + MyBatis 3)의 HTTP 계약 `%1$s` 를 Java 21 · Spring Boot %4$s · JdbcClient 로 옮겼다.
        화면(SPA)·다른 시스템이 부르는 경로·매개변수·응답 JSON 은 그대로다.

        - base 패키지 `%5$s`
        - 특성 테스트 `%6$s` — 원본을 실제로 돌린 응답 %7$d건이 기대값이다(`mvn test`). 기대값을 고치는 것은 동작 변경 결정이다.
        - 운영 DB 접속은 `application-prod.properties` 또는 환경 변수로 준다(검증은 H2 MySQL 모드). MySQL 드라이버
          `com.mysql:mysql-connector-j` 를 runtime 의존성으로 더한다.
        - 원본 보안 설정(Spring Security 필터)·Swagger 는 이 거래 밖이다 — 게이트웨이·공통 모듈에서 붙인다.
        """
        .formatted(
            s.verb() + " " + s.path(), s.handlerClass(), s.handlerMethod(), boot, pkg, test, cases);
  }

  private static String put(Path project, Path rel, String text) throws IOException {
    Path f = project.resolve(rel);
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
    return rel.toString().replace('\\', '/');
  }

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

  private static String resource(String name) throws IOException {
    try (var in = ApiProject.class.getResourceAsStream(name)) {
      if (in == null) {
        throw new IOException("자원이 없다: " + name);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
