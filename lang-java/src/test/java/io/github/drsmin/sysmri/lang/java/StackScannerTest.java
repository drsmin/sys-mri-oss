package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.drsmin.sysmri.core.analysis.AnalysisReport;
import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.vuln.JarHashes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StackScannerTest {

  private static List<StackFact> scan(String path, String content) {
    return StackScanner.scan(new SourceFile(path, content));
  }

  @Test
  void 이름이_spring_으로_시작해도_버전_줄이_따로인_프로젝트는_Spring_Framework_로_섞지_않는다() {
    String gradle =
        """
        dependencies {
          implementation 'org.springframework.retry:spring-retry:1.2.4.RELEASE'
          implementation 'org.springframework.security.oauth:spring-security-oauth2:2.3.8.RELEASE'
          implementation 'org.springframework.webflow:spring-webflow:2.4.8.RELEASE'
          implementation 'org.springframework:spring-core:5.2.2.RELEASE'
        }
        """;
    assertThat(scan("build.gradle", gradle))
        .extracting(StackFact::category, StackFact::name, StackFact::version)
        .containsExactly(
            tuple("LIBRARY", "spring-retry", "1.2.4.RELEASE"),
            tuple("FRAMEWORK", "Spring Security OAuth (구)", "2.3.8.RELEASE"),
            tuple("FRAMEWORK", "Spring Web Flow", "2.4.8.RELEASE"),
            tuple("FRAMEWORK", "Spring Framework", "5.2.2.RELEASE"));
  }

  @Test
  void pom_의존성_버전이_속성이면_속성_정의_줄이_근거다() {
    String pom =
        """
        <project>
          <properties>
            <java.version>1.8</java.version>
            <spring.version>5.3.39</spring.version>
          </properties>
          <parent><groupId>x</groupId><artifactId>spring-boot-starter-parent</artifactId><version>2.7.18</version></parent>
          <dependencies>
            <dependency>
              <groupId>org.springframework</groupId>
              <artifactId>spring-context</artifactId>
              <version>${spring.version}</version>
            </dependency>
            <dependency><groupId>org.mybatis</groupId><artifactId>mybatis</artifactId><version>3.5.16</version></dependency>
            <dependency><groupId>com.acme</groupId><artifactId>acme-util</artifactId></dependency>
          </dependencies>
          <build><plugins><plugin>
            <artifactId>maven-compiler-plugin</artifactId>
            <configuration><source>1.7</source></configuration>
          </plugin></plugins></build>
        </project>
        """;
    assertThat(scan("app/pom.xml", pom))
        .extracting(StackFact::category, StackFact::name, StackFact::version, StackFact::line)
        .containsExactly(
            tuple("LANGUAGE", "Java", "1.8", 3),
            tuple("LANGUAGE", "Java", "1.7", 18),
            tuple("FRAMEWORK", "Spring Boot", "2.7.18", 6),
            tuple("FRAMEWORK", "Spring Framework", "5.3.39", 4),
            tuple("PERSISTENCE", "MyBatis", "3.5.16", 13),
            tuple("LIBRARY", "acme-util", "-", 14));
  }

  @Test
  void 근거마다_패키지_좌표를_남기고_합친_근거는_좌표를_모은다() {
    String pom =
        """
        <project>
          <properties><spring.version>4.3.30.RELEASE</spring.version></properties>
          <dependencies>
            <dependency><groupId>org.springframework</groupId><artifactId>spring-webmvc</artifactId><version>${spring.version}</version></dependency>
            <dependency><groupId>org.springframework</groupId><artifactId>spring-jdbc</artifactId><version>${spring.version}</version></dependency>
          </dependencies>
        </project>
        """;
    assertThat(scan("pom.xml", pom))
        .singleElement()
        .satisfies(
            f ->
                assertThat(f.coord())
                    .isEqualTo(
                        "Maven:org.springframework:spring-webmvc,Maven:org.springframework:spring-jdbc"));
    assertThat(
            scan(
                "build.gradle",
                "implementation 'com.fasterxml.jackson.core:jackson-databind:2.6.7'"))
        .extracting(StackFact::coord)
        .containsExactly("Maven:com.fasterxml.jackson.core:jackson-databind");
    assertThat(scan("build.xml", "<pathelement location=\"lib/commons-collections-3.2.1.jar\"/>"))
        .extracting(StackFact::coord)
        .containsExactly("Maven::commons-collections");
    assertThat(scan("a.jsp", "<script src=\"/js/jquery-1.8.3.min.js\"></script>"))
        .extracting(StackFact::coord)
        .containsExactly("npm:jquery");
    assertThat(
            scan(
                "pom.xml",
                "<project><properties><java.version>1.8</java.version></properties></project>"))
        .extracting(StackFact::coord)
        .containsExactly("");
  }

  @Test
  void Ant_와_Gradle_은_컴파일_수준과_jar_좌표를_읽는다() {
    String ant =
        """
        <project name="x">
          <property name="javac.source" value="1.5"/>
          <javac srcdir="src" source="${javac.source}" target="1.5"/>
          <pathelement location="lib/commons-collections-3.2.1.jar"/>
        </project>
        """;
    assertThat(scan("build.xml", ant))
        .extracting(StackFact::name, StackFact::version, StackFact::line)
        .contains(tuple("Java", "1.5", 2), tuple("Commons Collections", "3.2.1", 4));
    String gradle =
        """
        java { sourceCompatibility = JavaVersion.VERSION_1_8 }
        dependencies { implementation 'org.apache.logging.log4j:log4j-core:2.14.1' }
        """;
    assertThat(scan("build.gradle", gradle))
        .extracting(StackFact::name, StackFact::version, StackFact::line)
        .containsExactly(tuple("Java", "1.8", 1), tuple("Log4j 2", "2.14.1", 2));
  }

  @Test
  void web_xml_서블릿_버전에서_JSP_버전을_짝짓는다() {
    String xml = "<?xml version=\"1.0\"?>\n<web-app xmlns=\"x\"\n   version=\"3.0\">\n</web-app>\n";
    assertThat(scan("WEB-INF/web.xml", xml))
        .extracting(StackFact::name, StackFact::version, StackFact::line)
        .containsExactly(tuple("Servlet API", "3.0", 3), tuple("JSP", "2.2", 3));
  }

  @Test
  void 줄_규칙은_파일마다_첫_줄_하나만_낸다() {
    String jsp =
        """
        <%@ page contentType="text/html" %>
        <script src="/js/jquery-3.7.1.min.js"></script>
        <script src="/js/app-1.0.js"></script>
        <% ps = conn.prepareStatement("SELECT * FROM T WHERE ROWNUM < 10");
           ps2 = conn.prepareStatement("x"); %>
        """;
    assertThat(scan("a.jsp", jsp))
        .extracting(StackFact::name, StackFact::version, StackFact::line)
        .containsExactlyInAnyOrder(
            tuple("JSP", "-", 1),
            tuple("jQuery", "3.7.1", 2),
            tuple("JDBC (JSP 스크립틀릿 직접)", "-", 4),
            tuple("Oracle", "-", 4));
    assertThat(
            scan(
                "conf/mci.properties",
                "a=1\nmci.tcp.host=10.0.0.1\njdbc.url=jdbc:tibero:thin:@h:8629:db\n"))
        .extracting(StackFact::name, StackFact::line)
        .containsExactlyInAnyOrder(tuple("MCI (TCP 고정길이 전문)", 2), tuple("Tibero", 3));
  }

  @Test
  void WAS_설정_파일과_JS_라이브러리_파일_자체도_근거다() {
    assertThat(scan("WEB-INF/jeus-web-dd.xml", "<jeus-web-dd/>"))
        .extracting(StackFact::category, StackFact::name)
        .containsExactly(tuple("WAS", "JEUS"));
    assertThat(scan("js/jquery-1.12.4.min.js", "/*! jQuery v1.12.4 | (c) jQuery Foundation */"))
        .extracting(StackFact::name, StackFact::version)
        .containsExactly(tuple("jQuery", "1.12.4"));
  }

  @Test
  void jar_는_pom_properties_파일_이름_MANIFEST_순으로_버전을_고른다() throws IOException {
    byte[] withPom =
        jar(
            "META-INF/maven/org.apache.ibatis/ibatis-sqlmap/pom.properties",
            "groupId=org.apache.ibatis\nartifactId=ibatis-sqlmap\nversion=2.3.4.726\n");
    assertThat(JarStack.scan(binary("WEB-INF/lib/ibatis.jar", withPom)))
        .extracting(StackFact::name, StackFact::version, StackFact::basis)
        .containsExactly(tuple("iBATIS SqlMap", "2.3.4.726", "jar-pom"));
    byte[] manifest =
        jar("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nImplementation-Version: 11.2.0.4\n\n");
    assertThat(JarStack.scan(binary("WEB-INF/lib/ojdbc6.jar", manifest)))
        .extracting(StackFact::category, StackFact::name, StackFact::version)
        .containsExactly(tuple("DBMS_DRIVER", "ojdbc6", "11.2.0.4"));
    assertThat(JarStack.scan(binary("lib/commons-dbcp-1.4.jar", new byte[] {0, 1, 2})))
        .extracting(StackFact::name, StackFact::version, StackFact::basis)
        .containsExactly(tuple("commons-dbcp", "1.4", "jar"));
  }

  @Test
  void shaded_jar_안_라이브러리와_jar_안_jar_도_따로_근거가_된다() throws IOException {
    String jackson = "META-INF/maven/com.fasterxml.jackson.core/jackson-databind/pom.properties";
    byte[] shaded =
        zip(
            jackson,
            "groupId=com.fasterxml.jackson.core\nartifactId=jackson-databind\nversion=2.6.6\n",
            "META-INF/maven/bank/bank-batch/pom.properties",
            "groupId=bank\nartifactId=bank-batch\nversion=1.0\n");
    // 파일 이름과 같은 artifactId 가 바깥 jar — 안에 녹은 jackson 은 따로
    assertThat(JarStack.scan(binary("lib/bank-batch-1.0.jar", shaded)))
        .extracting(StackFact::coord, StackFact::version, StackFact::basis)
        .containsExactly(
            tuple("Maven:bank:bank-batch", "1.0", "jar-pom"),
            tuple("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.6", JarStack.SHADED));
    byte[] inner = jar("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n\n");
    byte[] fat =
        zip(
            "BOOT-INF/lib/log4j-core-2.14.1.jar",
            inner,
            "BOOT-INF/classes/a.txt",
            "x",
            "static/lib/x.jar.txt",
            "y");
    List<StackFact> facts = JarStack.scan(binary("WEB-INF/lib/app.jar", fat));
    assertThat(facts)
        .extracting(StackFact::coord, StackFact::version, StackFact::basis, StackFact::path)
        .containsExactly(
            tuple("Maven::app", "-", "jar", "WEB-INF/lib/app.jar"),
            tuple("Maven::log4j-core", "2.14.1", JarStack.NESTED, "WEB-INF/lib/app.jar"));
    // 안쪽 jar 의 해시는 그 jar 바이트 것 — 해시 대응표(D-069)로 정확히 찾는다
    assertThat(facts.get(1).sha1()).isEqualTo(JarHashes.sha1(inner));
    assertThat(facts.get(1).snippet()).startsWith("app.jar!/BOOT-INF/lib/log4j-core-2.14.1.jar");
  }

  @Test
  void 디스크의_jar_는_흘려_읽어도_바이트로_읽은_것과_같다(@TempDir Path root) throws IOException {
    byte[] inner =
        jar(
            "META-INF/maven/org.apache.logging.log4j/log4j-core/pom.properties",
            "groupId=org.apache.logging.log4j\nartifactId=log4j-core\nversion=2.14.1\n");
    byte[] fat =
        zip(
            "META-INF/maven/bank/app/pom.properties",
            "groupId=bank\nartifactId=app\nversion=1.0\n",
            "BOOT-INF/lib/log4j-core-2.14.1.jar",
            inner,
            "BOOT-INF/lib/broken-1.0.jar",
            "not a zip");
    Path file = root.resolve("app-1.0.jar");
    Files.write(file, fat);
    List<StackFact> streamed = JarStack.scan(new SourceFile("lib/app-1.0.jar", "", file));
    assertThat(streamed).isEqualTo(JarStack.scan(binary("lib/app-1.0.jar", fat)));
    assertThat(streamed)
        .extracting(StackFact::coord, StackFact::version, StackFact::sha1)
        .containsExactly(
            tuple("Maven:bank:app", "1.0", JarHashes.sha1(fat)),
            tuple("Maven:org.apache.logging.log4j:log4j-core", "2.14.1", JarHashes.sha1(inner)),
            tuple(
                "Maven::broken",
                "1.0",
                JarHashes.sha1("not a zip".getBytes(StandardCharsets.UTF_8))));
    // 깨진 jar 는 이름만으로
    Path bad = root.resolve("bad-2.0.jar");
    Files.writeString(bad, "garbage");
    assertThat(JarStack.scan(new SourceFile("lib/bad-2.0.jar", "", bad)))
        .extracting(StackFact::version, StackFact::basis)
        .containsExactly(tuple("2.0", "jar"));
  }

  @Test
  void 분석_트리의_jar_가_스택_노드로_그래프에_들어간다(@TempDir Path root) throws IOException {
    Path lib = Files.createDirectories(root.resolve("WEB-INF/lib"));
    Files.write(
        lib.resolve("spring-core-3.2.18.RELEASE.jar"),
        jar(
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\nImplementation-Version: 3.2.18.RELEASE\n\n"));
    AnalysisReport r = new ProjectAnalyzer(List.of(new JavaAnalyzer())).analyze(root);
    TechStack s = TechStack.of(r.graph(), EolTable.bundled(getClass().getClassLoader()));
    assertThat(s.find("FRAMEWORK", "Spring Framework").orElseThrow().versions())
        .containsExactly("3.2.18.RELEASE");
    assertThat(s.flagged()).extracting(i -> i.name()).contains("Spring Framework");
  }

  @Test
  void 이름만_보이는_jar_는_SHA1_을_남기고_대응표가_있으면_정확한_좌표로_맞춘다(@TempDir Path root) throws IOException {
    Path lib = Files.createDirectories(root.resolve("WEB-INF/lib"));
    byte[] bytes = jar("com/fasterxml/jackson/databind/ObjectMapper.class", "x");
    Files.write(lib.resolve("jackson-databind.jar"), bytes);
    String sha = JarHashes.sha1(bytes);
    AnalysisReport r = new ProjectAnalyzer(List.of(new JavaAnalyzer())).analyze(root);
    TechStack guess = TechStack.of(r.graph(), EolTable.empty());
    assertThat(guess.guessedJars())
        .singleElement()
        .satisfies(e -> assertThat(e.sha1()).isEqualTo(sha));
    JarHashes table =
        JarHashes.parse(
            sha + "\tMaven:com.fasterxml.jackson.core:jackson-databind\t2.6.7\trepo\n", "t");
    TechStack s = TechStack.of(r.graph(), EolTable.empty().withJarHashes(table));
    assertThat(s.guessedJars()).isEmpty();
    assertThat(s.find("LIBRARY", "Jackson Databind").orElseThrow().versions())
        .containsExactly("2.6.7");
  }

  @Test
  void 문법_수준은_주석과_문자열을_빼고_가장_높은_문법이다() {
    assertThat(
            JavaSyntax.of("class A { // x -> y\n String s = \"a -> b\";\n List<String> l; }")
                .level())
        .isEqualTo(5);
    assertThat(JavaSyntax.of("class A {\n void f() { run(() -> 1); }\n}").line()).isEqualTo(2);
    assertThat(JavaSyntax.of("class A { void f() { var x = 1; Runnable r = () -> {}; } }").level())
        .isEqualTo(10);
    assertThat(JavaSyntax.of("record P(int x) {}").level()).isEqualTo(16);
    assertThat(JavaSyntax.of("class A { void f() { try (var in = open()) {} } }").level())
        .isEqualTo(10);
    assertThat(JavaSyntax.of("class A { Map m = new HashMap<>(); }").level()).isEqualTo(7);
    assertThat(JavaSyntax.of("class A { int x; }")).isNull();
  }

  private static SourceFile binary(String path, byte[] bytes) {
    return new SourceFile(path, new String(bytes, StandardCharsets.ISO_8859_1));
  }

  private static byte[] jar(String entry, String content) throws IOException {
    return zip(entry, content.getBytes(StandardCharsets.UTF_8));
  }

  /** 이름·내용 쌍으로 zip(내용은 String 또는 byte[]). */
  private static byte[] zip(Object... pairs) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    try (ZipOutputStream z = new ZipOutputStream(b)) {
      for (int i = 0; i < pairs.length; i += 2) {
        z.putNextEntry(new ZipEntry((String) pairs[i]));
        Object c = pairs[i + 1];
        z.write(c instanceof byte[] bs ? bs : ((String) c).getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
      }
    }
    return b.toByteArray();
  }
}
