package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * AS-IS 기준 TO-BE JUnit 테스트 생성(D-096, 방식 1). 사람(또는 SI)이 짠 TO-BE 프로젝트에 거래마다 테스트 클래스 하나를 쓴다 — 케이스마다
 * {@code @Test} 하나, 그 안에 AS-IS 입력과 AS-IS 가 실제로 낸 응답(기록 그대로)이 보인다. 은행 검수자가 읽고 고칠 수 있게: 호출 모양은 클래스 안
 * {@code call(…)} 한 곳, 이름·코드 대응과 가림은 매핑 파일 한 장, 기대값은 손대지 않은 AS-IS 기록.
 *
 * <p>빈 메서드 매핑({@code tobe.call})이면 {@code <Key>AsIsTest}, 컨트롤러 매핑({@code tobe.http})이면 MockMvc 로
 * 부르는 {@code <Key>AsIsHttpTest} — 둘 다 있으면 둘 다. 지원 파일(비교 정규화·매핑 해석·검증 도구)은 테스트 패키지에 한 벌.
 */
public final class ToBeTests {

  /** 테스트와 함께 싣는 지원 파일: 에이전트 비교 원문 + 매핑 해석(그대로) + 검증 도구. */
  static final List<String> SUPPORT =
      List.of("Canonical", "DbState", "TimeText", "AgentJson", "ToBeMapping", "AsIsCheck");

  private ToBeTests() {}

  /**
   * 거래 하나의 입력.
   *
   * @param record AS-IS 기록
   * @param mappingText 매핑 파일 원문(테스트 자원으로 그대로 싣는다)
   */
  public record Source(AsIsRecord record, String mappingText) {

    public ToBeMapping mapping() {
      try {
        return ToBeMapping.read(new java.io.StringReader(mappingText));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    public static Source read(Path recordDir, Path mapping) throws IOException {
      Path m = mapping != null ? mapping : recordDir.resolve(AsIsRecord.MAPPING_FILE);
      return new Source(AsIsRecord.read(recordDir), Files.readString(m, StandardCharsets.UTF_8));
    }
  }

  /**
   * 쓴 테스트.
   *
   * @param testClasses 테스트 클래스 FQCN
   * @param files 쓴 파일(프로젝트 기준)
   * @param cases 케이스 수(클래스 전부 합)
   */
  public record Written(
      Path project, String testPackage, List<String> testClasses, List<String> files, int cases) {}

  /**
   * @param project TO-BE 프로젝트 폴더(src/test/java 아래에 쓴다)
   * @param tobe TO-BE 클래스를 읽는 클래스로더 — {@code tobe.call} 메서드 시그니처로 {@code call(…)} 을 타입 그대로 쓴다
   */
  public static Written write(Path project, List<Source> sources, ClassLoader tobe)
      throws IOException {
    if (sources.isEmpty()) {
      throw new IllegalArgumentException("AS-IS 기록이 없다");
    }
    String pkg = testPackage(sources.get(0).mapping());
    Path javaDir = Path.of("src/test/java").resolve(pkg.replace('.', '/'));
    List<String> files = new ArrayList<>();
    for (String k : SUPPORT) {
      files.add(put(project, javaDir.resolve(k + ".java"), support(k, pkg)));
    }
    List<String> classes = new ArrayList<>();
    int cases = 0;
    for (Source src : sources) {
      AsIsRecord r = src.record();
      ToBeMapping m = src.mapping();
      String res = "src/test/resources/asis/" + r.key() + "/";
      files.add(put(project, Path.of(res + AsIsRecord.MAPPING_FILE), src.mappingText()));
      files.add(put(project, Path.of(res + "setup.sql"), setupSql(r)));
      boolean any = false;
      if (!m.callClass().isEmpty()) {
        if (m.api() && !m.projected()) {
          throw new IllegalArgumentException(
              r.label()
                  + ": 빈 메서드(tobe.call)는 응답 본문을 만들지 않는다 — 매핑 asis.error·asis.data 를 채워 오류 코드·data 로 비교하거나 tobe.call 을 지운다");
        }
        String cls = className(r) + "AsIsTest";
        files.add(put(project, javaDir.resolve(cls + ".java"), beanTest(pkg, cls, r, m, tobe)));
        classes.add(pkg + "." + cls);
        cases += r.cases().size();
        any = true;
      }
      if (m.hasHttp()) {
        String cls = className(r) + "AsIsHttpTest";
        files.add(put(project, javaDir.resolve(cls + ".java"), httpTest(pkg, cls, r, m, tobe)));
        classes.add(pkg + "." + cls);
        cases += r.cases().size();
        any = true;
      }
      if (!any) {
        throw new IllegalArgumentException(
            "거래 " + r.label() + " 매핑에 TO-BE 진입점이 없다: tobe.call 또는 tobe.http 를 채운다");
      }
    }
    return new Written(project, pkg, classes, files, cases);
  }

  /** 테스트 패키지: {@code tobe.test.package}, 없으면 {@code tobe.app} 패키지 + {@code .asis}. */
  static String testPackage(ToBeMapping m) {
    String p = m.get("tobe.test.package");
    if (!p.isEmpty()) {
      return p;
    }
    String app = m.get("tobe.app");
    if (app.isEmpty() || !app.contains(".")) {
      throw new IllegalArgumentException("매핑에 tobe.app(Spring Boot 애플리케이션 클래스 FQCN)이 없다");
    }
    return app.substring(0, app.lastIndexOf('.')) + ".asis";
  }

  static String className(AsIsRecord r) {
    if (r.api()) {
      // /set/cdMng/saveCdGrp → SetCdMngSaveCdGrp, 경로 변수는 빼고 핸들러 메서드 이름을 붙인다(/inquiry/{inqNo} →
      // InquiryDetail)
      String path = r.http().substring(r.http().indexOf(' ') + 1);
      StringBuilder sb = new StringBuilder();
      for (String w : path.replaceAll("\\{[^}]*}", "").split("[^A-Za-z0-9]+")) {
        if (!w.isEmpty()) {
          sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
      }
      String method = r.legacy().substring(r.legacy().indexOf('#') + 1);
      if (path.contains("{") || sb.isEmpty()) {
        sb.append(Character.toUpperCase(method.charAt(0))).append(method.substring(1));
      }
      if (Character.isDigit(sb.charAt(0))) {
        sb.insert(0, "Api");
      }
      return sb.toString();
    }
    String k = r.key();
    return Character.toUpperCase(k.charAt(0)) + k.substring(1);
  }

  /** 검증 DB 주소(테스트 클래스마다 따로): H2 메모리, 모드는 {@code db.mode}(기본 Oracle). */
  static String dbUrl(AsIsRecord r, ToBeMapping m, String suffix) {
    String mode =
        !m.get("db.mode").isEmpty() ? m.get("db.mode") : m.api() ? ApiAgent.H2_MODE : "Oracle";
    return "jdbc:h2:mem:asis_" + r.key() + suffix + ";MODE=" + mode + ";DB_CLOSE_DELAY=-1";
  }

  private static String setupSql(AsIsRecord r) {
    StringBuilder sb =
        new StringBuilder(
            "-- AS-IS 거래 "
                + r.label()
                + " 검증 DB: 원본 실행과 같은 스키마·시드(SYS-MRI 기록). 문장은 ; 와 빈 줄로 끝난다.\n\n");
    for (String s : r.setup()) {
      sb.append(s.strip()).append(";\n\n");
    }
    return sb.toString();
  }

  // ---------------------------------------------------------------- 빈 메서드 방식

  private static String beanTest(
      String pkg, String cls, AsIsRecord r, ToBeMapping m, ClassLoader tobe) {
    Class<?> target = load(tobe, m.callClass());
    Method method = method(target, m.callMethod());
    Set<String> imports = new TreeSet<>();
    imports.add("java.util.Map");
    imports.add("org.junit.jupiter.api.DisplayName");
    imports.add("org.junit.jupiter.api.Test");
    imports.add("org.springframework.beans.factory.annotation.Autowired");
    imports.add("org.springframework.boot.test.context.SpringBootTest");
    imports.add(m.get("tobe.app"));
    imports.add(target.getName());
    String call = callExpression(method, m, imports);
    List<String[]> ports = ports(m, tobe, imports);
    String db = dbUrl(r, m, "");
    StringBuilder sb = new StringBuilder();
    sb.append("package ").append(pkg).append(";\n\n");
    head(sb, imports, pkg);
    javadoc(
        sb, r, m, "TO-BE 빈 메서드 {@code " + target.getSimpleName() + "#" + method.getName() + "}");
    springBootTest(sb, m, cls);
    if (!ports.isEmpty()) {
      sb.append("@Import(").append(cls).append(".AsIsPorts.class)\n");
    }
    sb.append("class ").append(cls).append(" {\n\n");
    sb.append("  static final String DB = \"").append(db).append("\";\n");
    sb.append("  private static final AsIsCheck CHECK = AsIsCheck.load(\"/asis/")
        .append(r.key())
        .append("\", DB);\n\n");
    sb.append("  @Autowired private ").append(target.getSimpleName()).append(" target;\n\n");
    sb.append("  /** AS-IS 입력(매핑으로 TO-BE 이름이 된 값) → TO-BE 호출. 시그니처가 바뀌면 여기만 고친다. */\n");
    sb.append("  private Object call(Map<String, Object> in) throws Exception {\n");
    if (method.getReturnType() == void.class) {
      sb.append("    ").append(call).append(";\n    return null;\n");
    } else {
      sb.append("    return ").append(call).append(";\n");
    }
    sb.append("  }\n");
    portConfig(sb, ports);
    for (AsIsRecord.Case c : r.cases()) {
      caseMethod(sb, c, "CHECK.verify(\"" + c.id() + "\", this::call, ");
    }
    return sb.append("}\n").toString();
  }

  /**
   * {@code target.method(…)} — 매개변수 타입마다: Map 은 입력 그대로, 단순 타입은 이름으로 하나씩, 그 밖(record·POJO)은 입력 전체를
   * 바인딩.
   */
  static String callExpression(Method method, ToBeMapping m, Set<String> imports) {
    Parameter[] ps = method.getParameters();
    List<String> names = m.callArgs();
    List<String> args = new ArrayList<>();
    int simple = 0;
    for (Parameter p : ps) {
      Class<?> t = p.getType();
      if (Map.class.isAssignableFrom(t)) {
        args.add("new java.util.HashMap<>(in)");
      } else if (simple(t)) {
        String name;
        if (simple < names.size()) {
          name = names.get(simple);
        } else if (p.isNamePresent()) {
          name = p.getName();
        } else {
          throw new IllegalArgumentException(
              method.getDeclaringClass().getSimpleName()
                  + "#"
                  + method.getName()
                  + " 의 매개변수 이름이 컴파일에 안 남았다(-parameters) — 매핑 tobe.call.args 에 TO-BE 입력 이름을 순서대로 적는다");
        }
        simple++;
        args.add("CHECK.arg(in, \"" + name + "\", " + boxed(t).getSimpleName() + ".class)");
        if (!boxed(t).getName().startsWith("java.lang.")) {
          imports.add(boxed(t).getName());
        }
      } else {
        imports.add(t.getName().replace('$', '.'));
        args.add("CHECK.bind(in, " + t.getSimpleName() + ".class)");
      }
    }
    return "target." + method.getName() + "(" + String.join(", ", args) + ")";
  }

  private static boolean simple(Class<?> t) {
    return t.isPrimitive()
        || t == String.class
        || Number.class.isAssignableFrom(t)
        || t == Boolean.class
        || t == Character.class
        || t.isEnum()
        || t.getName().startsWith("java.time.");
  }

  private static Class<?> boxed(Class<?> t) {
    if (!t.isPrimitive()) {
      return t;
    }
    return switch (t.getName()) {
      case "int" -> Integer.class;
      case "long" -> Long.class;
      case "boolean" -> Boolean.class;
      case "double" -> Double.class;
      case "float" -> Float.class;
      case "short" -> Short.class;
      case "byte" -> Byte.class;
      default -> Character.class;
    };
  }

  /** 매핑한 외부 연동 포트: [TO-BE 인터페이스 단순 이름, 빈 메서드 이름]. */
  private static List<String[]> ports(ToBeMapping m, ClassLoader tobe, Set<String> imports) {
    Set<String> types = new TreeSet<>();
    for (String v : m.ext().values()) {
      types.add(v.substring(0, v.indexOf('#')));
    }
    List<String[]> out = new ArrayList<>();
    for (String t : types) {
      Class<?> c = load(tobe, t);
      if (!c.isInterface()) {
        throw new IllegalArgumentException("외부 연동 매핑은 인터페이스여야 한다: " + t);
      }
      imports.add(t);
      out.add(
          new String[] {
            c.getSimpleName(),
            Character.toLowerCase(c.getSimpleName().charAt(0)) + c.getSimpleName().substring(1)
          });
    }
    if (!out.isEmpty()) {
      imports.add("org.springframework.boot.test.context.TestConfiguration");
      imports.add("org.springframework.context.annotation.Bean");
      imports.add("org.springframework.context.annotation.Import");
      imports.add("org.springframework.context.annotation.Primary");
    }
    return out;
  }

  private static void portConfig(StringBuilder sb, List<String[]> ports) {
    if (ports.isEmpty()) {
      return;
    }
    sb.append(
        "\n  /** 외부 연동 포트는 실제 어댑터 대신 기록용 구현 — 호출을 AS-IS 와 비교하고, 돌려받는 값은 AS-IS 가 받은 값을 재생한다. */\n");
    sb.append("  @TestConfiguration\n  static class AsIsPorts {\n");
    for (String[] p : ports) {
      sb.append("    @Bean\n    @Primary\n    ")
          .append(p[0])
          .append(' ')
          .append(p[1])
          .append("AsIs() {\n");
      sb.append("      return CHECK.port(").append(p[0]).append(".class);\n    }\n");
    }
    sb.append("  }\n");
  }

  // ---------------------------------------------------------------- 컨트롤러 방식

  private static String httpTest(
      String pkg, String cls, AsIsRecord r, ToBeMapping m, ClassLoader tobe) {
    Set<String> imports = new TreeSet<>();
    imports.add("org.junit.jupiter.api.DisplayName");
    imports.add("org.junit.jupiter.api.Test");
    imports.add("org.springframework.beans.factory.annotation.Autowired");
    imports.add("org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc");
    imports.add("org.springframework.boot.test.context.SpringBootTest");
    imports.add("org.springframework.test.web.servlet.MockMvc");
    imports.add(m.get("tobe.app"));
    String db = dbUrl(r, m, "_http");
    List<String[]> ports = ports(m, tobe, imports);
    StringBuilder sb = new StringBuilder();
    sb.append("package ").append(pkg).append(";\n\n");
    head(sb, imports, pkg);
    javadoc(sb, r, m, "TO-BE 컨트롤러 {@code " + m.http() + "}(MockMvc)");
    springBootTest(sb, m, cls);
    sb.append("@AutoConfigureMockMvc\n");
    if (!ports.isEmpty()) {
      sb.append("@Import(").append(cls).append(".AsIsPorts.class)\n");
    }
    sb.append("class ").append(cls).append(" {\n\n");
    sb.append("  static final String DB = \"").append(db).append("\";\n");
    sb.append("  private static final AsIsCheck CHECK = AsIsCheck.load(\"/asis/")
        .append(r.key())
        .append("\", DB);\n\n");
    sb.append("  @Autowired private MockMvc mvc;\n");
    portConfig(sb, ports);
    for (AsIsRecord.Case c : r.cases()) {
      caseMethod(sb, c, "CHECK.verifyHttp(\"" + c.id() + "\", mvc, ");
    }
    return sb.append("}\n").toString();
  }

  // ---------------------------------------------------------------- 공통 조각

  private static void head(StringBuilder sb, Set<String> imports, String pkg) {
    for (String i : imports) {
      String p = i.contains(".") ? i.substring(0, i.lastIndexOf('.')) : "";
      if (!p.equals(pkg) && !p.equals("java.lang")) {
        sb.append("import ").append(i).append(";\n");
      }
    }
    sb.append('\n');
  }

  private static void javadoc(StringBuilder sb, AsIsRecord r, ToBeMapping m, String target) {
    sb.append("/**\n");
    sb.append(" * [")
        .append(r.label())
        .append("] ")
        .append(r.name())
        .append(" — AS-IS 기준 TO-BE 회귀 테스트(SYS-MRI 생성, LLM 없음).\n *\n");
    sb.append(" * <p>기대값은 AS-IS {@code ")
        .append(r.legacy())
        .append("} 를 실제로 돌려 기록한 응답 그대로다(케이스 ")
        .append(r.cases().size())
        .append("개). 대상: ")
        .append(target)
        .append(".\n");
    sb.append(" * 이름·오류 코드 대응과 가림 규칙은 {@code src/test/resources/asis/")
        .append(r.key())
        .append("/mapping.properties}.\n");
    sb.append(
        " * 비교: "
            + (!m.api()
                ? "응답(errCode·data)"
                : m.projected()
                    ? "AS-IS 응답의 "
                        + m.get("asis.error")
                        + "·"
                        + m.get("asis.data")
                        + " 를 errCode·data 로 줄인 것"
                    : "HTTP 상태·본문 전체(status·body)"));
    if (!m.tables().isEmpty()) {
      sb.append(", 거래 뒤 테이블 차이 db(").append(String.join("·", m.tables())).append(")");
    }
    if (!m.ext().isEmpty()) {
      sb.append(", 외부 연동 호출 ext");
    }
    sb.append(". 빼는 것: ")
        .append(m.ignored().isEmpty() ? "없음" : String.join(", ", m.ignored()))
        .append(".\n *\n");
    sb.append(
        " * <p>고치는 법: 호출 모양이 바뀌면 {@code call(…)}, 이름 대응이 바뀌면 매핑 파일. 기대값 블록을 고치는 것은 AS-IS 와 다르게 가기로 한\n");
    sb.append(
        " * 결정이다 — 그 케이스에 사유를 주석으로 남긴다. 다시 생성하면({@code sysmri tobe-tests}) 이 파일은 덮인다.\n */\n");
  }

  private static void springBootTest(StringBuilder sb, ToBeMapping m, String cls) {
    String app = m.get("tobe.app");
    sb.append("@SpringBootTest(\n");
    sb.append("    classes = ").append(app.substring(app.lastIndexOf('.') + 1)).append(".class,\n");
    sb.append("    properties = {\n");
    sb.append("      \"spring.datasource.url=\" + ").append(cls).append(".DB,\n");
    sb.append("      \"spring.datasource.username=sa\",\n");
    sb.append("      \"spring.datasource.password=\",\n");
    sb.append("      \"spring.sql.init.mode=never\",\n");
    sb.append("      \"spring.flyway.enabled=false\"\n");
    sb.append("    })\n");
  }

  private static void caseMethod(StringBuilder sb, AsIsRecord.Case c, String verify) {
    sb.append("\n  @Test\n");
    sb.append("  @DisplayName(\"")
        .append(c.id())
        .append(' ')
        .append(javaString(c.label()))
        .append("\")\n");
    sb.append("  void ").append(c.id()).append("() {\n");
    sb.append("    ").append(verify.stripTrailing()).append('\n');
    sb.append("        \"\"\"\n");
    block(sb, AgentJson.write(c.input()), "        ");
    sb.append("        \"\"\",\n");
    sb.append("        \"\"\"\n");
    block(sb, pretty(c.expected(), ""), "        ");
    sb.append("        \"\"\");\n");
    sb.append("  }\n");
  }

  private static void block(StringBuilder sb, String text, String indent) {
    for (String line : text.split("\n", -1)) {
      sb.append(indent).append(line.replace("\\", "\\\\")).append('\n');
    }
  }

  private static String javaString(String s) {
    return s.replace("\\", "\\\\").replace("\"", "\\\"");
  }

  /** 사람이 읽는 JSON: 짧은 객체·목록은 한 줄, 긴 것은 줄을 나눈다. */
  static String pretty(Object v, String indent) {
    String flat = AgentJson.write(v);
    // 한 줄: 짧은 것, 또는 스칼라 값만 든 객체(테이블 행 하나)
    boolean row =
        v instanceof Map<?, ?> m0
            && m0.values().stream().noneMatch(x -> x instanceof Map || x instanceof Collection);
    if (flat.length() + indent.length() <= (row ? 170 : 110)
        || !(v instanceof Map || v instanceof Collection)) {
      return flat;
    }
    String in = indent + "  ";
    StringBuilder sb = new StringBuilder();
    if (v instanceof Map<?, ?> m) {
      sb.append("{\n");
      int i = 0;
      for (Map.Entry<?, ?> e : m.entrySet()) {
        sb.append(in)
            .append(AgentJson.write(String.valueOf(e.getKey())))
            .append(": ")
            .append(pretty(e.getValue(), in))
            .append(++i < m.size() ? ",\n" : "\n");
      }
      return sb.append(indent).append('}').toString();
    }
    Collection<?> c = (Collection<?>) v;
    sb.append("[\n");
    int i = 0;
    for (Object x : c) {
      sb.append(in).append(pretty(x, in)).append(++i < c.size() ? ",\n" : "\n");
    }
    return sb.append(indent).append(']').toString();
  }

  private static Class<?> load(ClassLoader cl, String name) {
    try {
      return Class.forName(name, false, cl);
    } catch (ClassNotFoundException | LinkageError e) {
      throw new IllegalArgumentException("TO-BE 클래스를 못 찾았다(--tobe-cp 확인): " + name, e);
    }
  }

  private static Method method(Class<?> c, String name) {
    List<Method> ms =
        Arrays.stream(c.getMethods())
            .filter(x -> x.getName().equals(name) && !Modifier.isStatic(x.getModifiers()))
            .toList();
    if (ms.isEmpty()) {
      throw new IllegalArgumentException(c.getName() + " 에 public " + name + "(…) 메서드가 없다");
    }
    if (ms.size() > 1) {
      throw new IllegalArgumentException(
          c.getName() + "#" + name + " 가 여럿(오버로드)이다 — 하나만 남은 이름을 매핑한다");
    }
    return ms.get(0);
  }

  /**
   * 실행 결과.
   *
   * @param compiled 테스트가 컴파일됐나
   * @param results 케이스별 결과(검증 도구가 남긴 줄)
   * @param log JUnit 로그
   */
  public record Run(boolean compiled, ToBeResults results, Path log) {}

  /**
   * 쓴 테스트를 컴파일(--release 21)해 별도 JVM 에서 JUnit 콘솔 런처로 돌린다 — 사람 손으로는 TO-BE 프로젝트에서 {@code mvn test} 와
   * 같다.
   *
   * @param classpath TO-BE 컴파일 결과·라이브러리 + Boot 테스트 라이브러리(spring-boot-starter-test)
   * @param junit JUnit 콘솔 런처
   * @param work 테스트 클래스·로그·결과 줄을 둘 폴더(프로젝트 밖)
   */
  public static Run run(Written w, List<Path> classpath, List<Path> junit, Path work)
      throws IOException {
    Files.createDirectories(work);
    Path log = work.resolve("junit.log");
    Path results = work.resolve("results.jsonl");
    Files.deleteIfExists(results);
    List<Path> libs = new ArrayList<>(classpath);
    libs.addAll(junit);
    Path classes = work.resolve("test-classes");
    JavaBuild.Result r =
        JavaBuild.compile(
            JavaBuild.javaFiles(w.project().resolve("src/test/java")),
            libs,
            classes,
            TargetAttempts.RELEASE);
    if (!r.ok()) {
      Files.writeString(log, "테스트 컴파일 실패:\n" + r.log(), StandardCharsets.UTF_8);
      return new Run(false, new ToBeResults(List.of()), log);
    }
    List<Path> cp = new ArrayList<>(List.of(classes, w.project().resolve("src/test/resources")));
    cp.addAll(libs);
    List<String> cmd =
        new ArrayList<>(
            List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dsysmri.asis.results=" + results,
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
        new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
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

  static String support(String name, String pkg) {
    String src =
        name.equals("AsIsCheck")
            ? resource("AsIsCheck.java.txt")
            : resource("kit/" + name + ".java.txt");
    String body = CharacterizationTests.repackage(src, pkg);
    if (name.equals("AgentJson")) {
      // 다른 클래스(AsIsCheck 등)가 같은 패키지라 공개하지 않아도 되지만, 검수자가 따로 쓸 수 있게 둔다
      body = body.replace("final class AgentJson", "public final class AgentJson");
    }
    return "// SYS-MRI 가 넣은 AS-IS 기준 검증 지원 파일("
        + name
        + ") — 비교 규칙 원문이다. 고치지 말고 매핑 파일을 고치거나 sysmri tobe-tests 로 다시 넣는다.\n"
        + body;
  }

  private static String put(Path project, Path rel, String text) throws IOException {
    Path f = project.resolve(rel);
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
    return rel.toString().replace('\\', '/');
  }

  private static String resource(String name) {
    try (InputStream in = ToBeTests.class.getResourceAsStream(name)) {
      if (in == null) {
        throw new UncheckedIOException(new IOException("자원이 없다: " + name));
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
