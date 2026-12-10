package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 빌드 파일과 web.xml 의 기술 스택(FR-90·91·93): Maven {@code pom.xml}(의존성·부모·컴파일러 수준, {@code ${속성}} 은 속성 정의
 * 줄을 근거로), Ant {@code build.xml}({@code javac source/target}, jar 참조), Gradle({@code
 * sourceCompatibility}, 좌표 문자열), {@code web.xml}(서블릿 버전 → JSP 버전). XML 파서 대신 정규식으로 읽어 근거 줄을 정확히
 * 남긴다.
 */
final class BuildStack {

  private static final Pattern PROPERTY = Pattern.compile("<([\\w.\\-]+)>([^<]*)</\\1>");
  private static final Pattern DEPENDENCY =
      Pattern.compile("<(dependency|parent)>(.*?)</\\1>", Pattern.DOTALL);
  private static final Pattern PLUGIN = Pattern.compile("<plugin>(.*?)</plugin>", Pattern.DOTALL);
  private static final Pattern LEVEL = Pattern.compile("<(source|target|release)>([^<]+)</\\1>");
  private static final Pattern REF = Pattern.compile("\\$\\{([^}]+)}");
  private static final Pattern ANT_PROPERTY =
      Pattern.compile("<property\\s+name=\"([^\"]+)\"\\s+value=\"([^\"]*)\"");
  private static final Pattern ANT_JAVAC =
      Pattern.compile("<javac\\b[^>]*?\\b(?:source|target)\\s*=\\s*\"([^\"]+)\"", Pattern.DOTALL);
  private static final Pattern JAR_NAME =
      Pattern.compile("([A-Za-z][\\w.\\-]*?)-(\\d[\\w.\\-]*?)\\.jar\\b");
  private static final Pattern GRADLE_LEVEL =
      Pattern.compile(
          "(?:sourceCompatibility|targetCompatibility)\\s*=?\\s*['\"]?(?:JavaVersion\\.VERSION_)?([0-9][0-9_.]*)"
              + "|JavaLanguageVersion\\.of\\((\\d+)\\)");
  private static final Pattern GRADLE_DEP =
      Pattern.compile(
          "['\"]([\\w.\\-]+):([\\w.\\-]+):([\\w.\\-]+|\\$\\{?[\\w.]+}?)(?::[\\w.\\-]+)?['\"]");

  /** 버전 없는 의존성(BOM·dependency-management 가 버전을 정한다, D-094). 설정 이름 뒤 {@code 'g:a'} 만. */
  private static final Pattern GRADLE_DEP_MANAGED =
      Pattern.compile(
          "\\b(?:implementation|api|compile|compileOnly|runtimeOnly|runtime|annotationProcessor|developmentOnly"
              + "|providedCompile|providedRuntime|test\\w*)\\s*\\(?\\s*['\"]([\\w.\\-]+):([\\w.\\-]+)['\"]");

  private static final Pattern GRADLE_CONFIG =
      Pattern.compile(
          "^\\s*(implementation|api|compile|compileOnly|runtimeOnly|runtime|annotationProcessor"
              + "|developmentOnly|provided\\w*|test\\w*|androidTest\\w*)\\b");

  /**
   * {@code id 'org.springframework.boot' version '2.2.2.RELEASE'}(Kotlin {@code id("…") version
   * "…"} 도).
   */
  private static final Pattern GRADLE_BOOT_PLUGIN =
      Pattern.compile(
          "\\bid\\s*\\(?\\s*['\"]org\\.springframework\\.boot['\"]\\s*\\)?\\s*version\\s*\\(?\\s*['\"]([^'\"]+)['\"]");

  private static final Pattern GRADLE_VAR =
      Pattern.compile(
          "(?m)^\\s*(?:(?:def|val|var|ext\\.)\\s*)?([A-Za-z_][\\w]*)\\s*=\\s*['\"]([^'\"$]+)['\"]"
              + "|\\bset\\(\\s*['\"]([\\w.]+)['\"]\\s*,\\s*['\"]([^'\"$]+)['\"]");

  /** 버전 카탈로그 {@code [versions]} 의 {@code x = "1.0"}. */
  private static final Pattern TOML_VERSION =
      Pattern.compile("^\\s*([\\w.\\-]+)\\s*=\\s*\"([^\"]+)\"\\s*(?:#.*)?$");

  /**
   * {@code [libraries]} 줄의 {@code module = "g:a"}·{@code group/name}·{@code version(.ref)}·{@code
   * "g:a:v"}.
   */
  private static final Pattern TOML_MODULE =
      Pattern.compile("\\bmodule\\s*=\\s*\"([\\w.\\-]+):([\\w.\\-]+)\"");

  private static final Pattern TOML_GROUP_NAME =
      Pattern.compile("\\bgroup\\s*=\\s*\"([\\w.\\-]+)\"\\s*,\\s*name\\s*=\\s*\"([\\w.\\-]+)\"");
  private static final Pattern TOML_VERSION_REF =
      Pattern.compile("\\bversion\\.ref\\s*=\\s*\"([\\w.\\-]+)\"");
  private static final Pattern TOML_VERSION_LIT =
      Pattern.compile("\\bversion\\s*=\\s*\"([^\"]+)\"");
  private static final Pattern TOML_SHORT =
      Pattern.compile("=\\s*\"([\\w.\\-]+):([\\w.\\-]+):([\\w.\\-]+)\"");

  private static final String BOOT_GROUP = "org.springframework.boot";
  private static final Pattern WEB_APP_VERSION =
      Pattern.compile("<web-app\\b[^>]*?\\bversion\\s*=\\s*\"([\\d.]+)\"", Pattern.DOTALL);

  /** 서블릿 → JSP 버전(Java EE 명세 짝). */
  private static final Map<String, String> JSP_OF_SERVLET =
      Map.of(
          "2.3", "1.2", "2.4", "2.0", "2.5", "2.1", "3.0", "2.2", "3.1", "2.3", "4.0", "2.3", "5.0",
          "3.0", "6.0", "3.1");

  private BuildStack() {}

  static List<StackFact> scan(SourceFile file, String name, StackCatalog catalog) {
    return switch (name) {
      case "pom.xml" -> new Pom(file, catalog).scan();
      case "build.xml" -> ant(file, catalog);
      case "build.gradle", "build.gradle.kts" -> gradle(file, catalog);
      case "web.xml" -> webXml(file);
      default -> name.endsWith(".versions.toml") ? versionCatalog(file, catalog) : List.of();
    };
  }

  /** 줄 번호 찾기: 오프셋 → 1부터 줄. */
  record Text(SourceFile file, String[] lines, int[] starts) {

    static Text of(SourceFile file) {
      String c = file.content();
      String[] lines = c.split("\n", -1);
      int[] starts = new int[lines.length];
      int at = 0;
      for (int i = 0; i < lines.length; i++) {
        starts[i] = at;
        at += lines[i].length() + 1;
      }
      return new Text(file, lines, starts);
    }

    int lineAt(int offset) {
      int lo = 0;
      int hi = starts.length - 1;
      while (lo < hi) {
        int mid = (lo + hi + 1) >>> 1;
        if (starts[mid] <= offset) {
          lo = mid;
        } else {
          hi = mid - 1;
        }
      }
      return lo + 1;
    }

    String line(int no) {
      return lines[no - 1];
    }

    StackFact fact(String category, String name, String version, int line, String basis) {
      return new StackFact(
          category, name, version, file.path(), line, line(line), basis, "", "", "");
    }
  }

  /** Maven pom. 속성은 정의 줄과 함께 기억해 {@code ${x}} 버전의 근거로 쓴다. */
  private static final class Pom {
    private final Text text;
    private final StackCatalog catalog;
    private final Map<String, int[]> propertyLines = new HashMap<>();
    private final Map<String, String> properties = new HashMap<>();
    private final List<StackFact> out = new ArrayList<>();
    private final String xml;

    Pom(SourceFile file, StackCatalog catalog) {
      this.text = Text.of(file);
      this.catalog = catalog;
      this.xml = blankComments(file.content());
    }

    List<StackFact> scan() {
      readProperties();
      javaLevels();
      Matcher d = DEPENDENCY.matcher(xml);
      while (d.find()) {
        dependency(d.group(2), d.start(2));
      }
      return out;
    }

    private void readProperties() {
      String c = xml;
      int open = c.indexOf("<properties>");
      int close = c.indexOf("</properties>", Math.max(open, 0));
      if (open < 0 || close < 0) {
        return;
      }
      Matcher m = PROPERTY.matcher(c).region(open, close);
      while (m.find()) {
        properties.put(m.group(1), m.group(2).strip());
        propertyLines.put(m.group(1), new int[] {text.lineAt(m.start())});
      }
    }

    /** {@code java.version}·{@code maven.compiler.*} 속성과 컴파일러 플러그인의 source/target/release. */
    private void javaLevels() {
      for (String key :
          List.of(
              "maven.compiler.release",
              "maven.compiler.source",
              "maven.compiler.target",
              "java.version")) {
        if (properties.containsKey(key)) {
          out.add(
              text.fact("LANGUAGE", "Java", properties.get(key), propertyLines.get(key)[0], "pom"));
        }
      }
      Matcher p = PLUGIN.matcher(xml);
      while (p.find()) {
        if (!p.group(1).contains("maven-compiler-plugin")) {
          continue;
        }
        Matcher l = LEVEL.matcher(p.group(1));
        while (l.find()) {
          int[] at = {text.lineAt(p.start(1) + l.start(2))};
          String v = resolve(l.group(2).strip(), at);
          out.add(text.fact("LANGUAGE", "Java", v, at[0], "pom"));
        }
      }
    }

    private void dependency(String body, int offset) {
      String group = tag(body, "groupId");
      String artifact = tag(body, "artifactId");
      if (artifact == null) {
        return;
      }
      int artifactAt = offset + body.indexOf("<artifactId>");
      int[] at = {text.lineAt(artifactAt)};
      String version = tag(body, "version");
      if (version != null) {
        at[0] = text.lineAt(offset + body.indexOf("<version>"));
        version = resolve(version, at);
      }
      StackCatalog.Label l = catalog.artifact(group, artifact);
      String scope = tag(body, "scope");
      out.add(
          text.fact(l.category(), l.name(), version, at[0], "pom")
              .withCoord(StackFact.maven(group, artifact))
              .withScope(scope == null ? "" : resolve(scope, new int[] {at[0]})));
    }

    /** {@code ${x}} 면 속성 값으로 바꾸고 근거 줄도 속성 정의 줄로 옮긴다. 못 풀면 {@code -}. */
    private String resolve(String value, int[] line) {
      Matcher r = REF.matcher(value);
      if (!r.matches()) {
        return value;
      }
      String key = r.group(1);
      if (!properties.containsKey(key)) {
        return "-";
      }
      line[0] = propertyLines.get(key)[0];
      return resolve(properties.get(key), new int[] {line[0]});
    }

    private static String tag(String body, String name) {
      Matcher m = Pattern.compile("<" + name + ">([^<]*)</" + name + ">").matcher(body);
      return m.find() ? m.group(1).strip() : null;
    }
  }

  /** {@code <!-- … -->} 를 같은 길이 공백으로(줄 바꿈은 둔다). 주석으로 막아 둔 의존성을 세지 않으면서 오프셋 → 줄 번호는 그대로 맞게. */
  static String blankComments(String c) {
    StringBuilder b = new StringBuilder(c);
    int from = 0;
    while (true) {
      int open = c.indexOf("<!--", from);
      if (open < 0) {
        return b.toString();
      }
      int close = c.indexOf("-->", open + 4);
      int end = close < 0 ? c.length() : close + 3;
      for (int i = open; i < end; i++) {
        if (b.charAt(i) != '\n') {
          b.setCharAt(i, ' ');
        }
      }
      from = end;
    }
  }

  private static List<StackFact> ant(SourceFile file, StackCatalog catalog) {
    Text text = Text.of(file);
    String c = file.content();
    Map<String, String> props = new HashMap<>();
    Map<String, Integer> propLine = new HashMap<>();
    Matcher p = ANT_PROPERTY.matcher(c);
    while (p.find()) {
      props.putIfAbsent(p.group(1), p.group(2));
      propLine.putIfAbsent(p.group(1), text.lineAt(p.start()));
    }
    List<StackFact> out = new ArrayList<>();
    Matcher j = ANT_JAVAC.matcher(c);
    while (j.find()) {
      String v = j.group(1);
      int line = text.lineAt(j.start(1));
      Matcher r = REF.matcher(v);
      if (r.matches()) {
        v = props.getOrDefault(r.group(1), "-");
        line = propLine.getOrDefault(r.group(1), line);
      }
      out.add(text.fact("LANGUAGE", "Java", v, line, "ant"));
    }
    jarNames(text, catalog, "ant", out);
    return out;
  }

  private static void jarNames(Text text, StackCatalog catalog, String basis, List<StackFact> out) {
    Matcher m = JAR_NAME.matcher(text.file().content());
    while (m.find()) {
      StackCatalog.Label l = catalog.artifact(null, m.group(1));
      out.add(
          text.fact(l.category(), l.name(), m.group(2), text.lineAt(m.start()), basis)
              .withCoord(StackFact.maven(null, m.group(1))));
    }
  }

  private static List<StackFact> gradle(SourceFile file, StackCatalog catalog) {
    Text text = Text.of(file);
    List<StackFact> out = new ArrayList<>();
    Matcher l = GRADLE_LEVEL.matcher(file.content());
    while (l.find()) {
      String v = l.group(1) != null ? l.group(1).replace('_', '.') : l.group(2);
      out.add(text.fact("LANGUAGE", "Java", v, text.lineAt(l.start()), "gradle"));
    }
    Map<String, int[]> varLine = new HashMap<>();
    Map<String, String> vars = gradleVars(text, varLine);
    Matcher d = GRADLE_DEP.matcher(file.content());
    while (d.find()) {
      int[] at = {text.lineAt(d.start())};
      String v = gradleValue(d.group(3), vars, varLine, at);
      out.add(gradleDep(text, catalog, new String[] {d.group(1), d.group(2)}, v, at[0], d.start()));
    }
    Matcher two = GRADLE_DEP_MANAGED.matcher(file.content());
    while (two.find()) {
      out.add(
          gradleDep(
              text,
              catalog,
              new String[] {two.group(1), two.group(2)},
              "-",
              text.lineAt(two.start()),
              two.start()));
    }
    Matcher boot = GRADLE_BOOT_PLUGIN.matcher(file.content());
    while (boot.find()) {
      int[] at = {text.lineAt(boot.start())};
      String v = gradleValue(boot.group(1), vars, varLine, at);
      out.add(
          gradleDep(
              text,
              catalog,
              new String[] {BOOT_GROUP, "spring-boot-gradle-plugin"},
              v,
              at[0],
              boot.start()));
    }
    return out;
  }

  /**
   * Gradle 버전 카탈로그 {@code gradle/libs.versions.toml}(D-134): {@code [libraries]} 좌표마다 근거 하나. 버전은
   * {@code version.ref} 면 {@code [versions]} 값(근거 줄도 그 줄), 버전 없는 좌표는 {@code -} — 같은 파일의 BOM({@code
   * spring-boot-dependencies})이 채운다. 빌드 스크립트의 {@code libs.x} 별칭은 잇지 않는다(어느 모듈이 쓰는지는 모른다).
   */
  private static List<StackFact> versionCatalog(SourceFile file, StackCatalog catalog) {
    Text text = Text.of(file);
    String[] lines = file.content().split("\n", -1);
    Versions vs = new Versions(new HashMap<>(), new HashMap<>());
    List<StackFact> out = new ArrayList<>();
    String section = "";
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].strip();
      if (line.startsWith("[")) {
        section = line;
        continue;
      }
      if (line.startsWith("#") || line.isEmpty()) {
        continue;
      }
      if (section.equals("[versions]")) {
        Matcher v = TOML_VERSION.matcher(line);
        if (v.find()) {
          vs.values().put(v.group(1), v.group(2));
          vs.lines().put(v.group(1), i + 1);
        }
      } else if (section.equals("[libraries]")) {
        catalogLibrary(text, catalog, line, i + 1, vs, out);
      }
    }
    return out;
  }

  /** 카탈로그 {@code [versions]}: 이름 → 값·줄. */
  private record Versions(Map<String, String> values, Map<String, Integer> lines) {}

  private static void catalogLibrary(
      Text text, StackCatalog catalog, String line, int no, Versions vs, List<StackFact> out) {
    Matcher shortForm = TOML_SHORT.matcher(line);
    if (shortForm.find()) {
      out.add(
          catalogFact(
              text, catalog, shortForm.group(1), shortForm.group(2), shortForm.group(3), no));
      return;
    }
    Matcher m = TOML_MODULE.matcher(line);
    Matcher gn = TOML_GROUP_NAME.matcher(line);
    String[] ga =
        m.find()
            ? new String[] {m.group(1), m.group(2)}
            : gn.find() ? new String[] {gn.group(1), gn.group(2)} : null;
    if (ga == null) {
      return;
    }
    String v = "-";
    int at = no;
    Matcher ref = TOML_VERSION_REF.matcher(line);
    Matcher lit = TOML_VERSION_LIT.matcher(line);
    if (ref.find() && vs.values().containsKey(ref.group(1))) {
      v = vs.values().get(ref.group(1));
      at = vs.lines().get(ref.group(1));
    } else if (lit.find()) {
      v = lit.group(1);
    }
    out.add(catalogFact(text, catalog, ga[0], ga[1], v, at));
  }

  private static StackFact catalogFact(
      Text text, StackCatalog catalog, String g, String a, String v, int line) {
    StackCatalog.Label lb = catalog.artifact(g, a);
    return text.fact(lb.category(), lb.name(), v, line, "gradle").withCoord(StackFact.maven(g, a));
  }

  /**
   * 좌표 하나 → 근거. {@code ga} = group·artifact, 범위는 좌표가 적힌 오프셋 {@code at} 의 줄에서, 근거 줄은 {@code
   * line}(변수면 대입 줄).
   */
  private static StackFact gradleDep(
      Text text, StackCatalog catalog, String[] ga, String v, int line, int at) {
    StackCatalog.Label lb = catalog.artifact(ga[0], ga[1]);
    return text.fact(lb.category(), lb.name(), v, line, "gradle")
        .withCoord(StackFact.maven(ga[0], ga[1]))
        .withScope(gradleScope(text.line(text.lineAt(at))));
  }

  /** 줄 앞 설정 이름 → 범위(test·provided·runtime, 그 밖은 빈 값). */
  static String gradleScope(String line) {
    Matcher m = GRADLE_CONFIG.matcher(line);
    if (!m.find()) {
      return "";
    }
    String c = m.group(1);
    if (c.startsWith("test") || c.startsWith("androidTest")) {
      return "test";
    }
    if (c.equals("compileOnly") || c.startsWith("provided")) {
      return "provided";
    }
    return c.startsWith("runtime") || c.equals("developmentOnly") ? "runtime" : "";
  }

  /** {@code x = '1.0'}·{@code set("x", "1.0")} 대입(ext 블록·변수). 값에 {@code $} 가 있는 것은 뺀다. */
  private static Map<String, String> gradleVars(Text text, Map<String, int[]> lines) {
    Map<String, String> vars = new HashMap<>();
    Matcher m = GRADLE_VAR.matcher(text.file().content());
    while (m.find()) {
      String name = m.group(1) != null ? m.group(1) : m.group(3);
      String value = m.group(1) != null ? m.group(2) : m.group(4);
      vars.putIfAbsent(name, value);
      lines.putIfAbsent(name, new int[] {text.lineAt(m.start())});
    }
    return vars;
  }

  /** {@code $x}·{@code ${x}}·{@code ${project.x}} 를 대입 값으로(근거 줄도 대입 줄로). 못 풀면 {@code -}. */
  private static String gradleValue(
      String v, Map<String, String> vars, Map<String, int[]> lines, int[] at) {
    if (!v.startsWith("$")) {
      return v;
    }
    String key = v.replaceAll("^\\$\\{?|}$", "").replaceFirst("^(?:rootProject|project)\\.", "");
    if (!vars.containsKey(key)) {
      return "-";
    }
    at[0] = lines.get(key)[0];
    return vars.get(key);
  }

  /** {@code <web-app version="2.5">} → Servlet API 2.5 와 짝 JSP 2.1(근거는 version 속성 줄). */
  private static List<StackFact> webXml(SourceFile file) {
    Matcher m = WEB_APP_VERSION.matcher(file.content());
    if (!m.find()) {
      return List.of();
    }
    Text text = Text.of(file);
    int line = text.lineAt(m.start(1));
    List<StackFact> out = new ArrayList<>();
    out.add(text.fact("SERVLET", "Servlet API", m.group(1), line, "web.xml"));
    String jsp = JSP_OF_SERVLET.get(m.group(1));
    if (jsp != null) {
      out.add(text.fact("SCREEN", "JSP", jsp, line, "web.xml"));
    }
    return out;
  }
}
