package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 통과한 생성 프로젝트를 독립 빌드되게 한다(D-037): Maven {@code pom.xml}(Spring Boot 부모 · Java 21) + 실행 클래스(없을 때만) +
 * README. 버전은 차등 검증이 실제로 쓴 새 코드 클래스패스({@code --target-cp})의 Spring Boot jar 에서 읽는다 — 검증한 라이브러리와 빌드할
 * 라이브러리가 같다. 의존성은 검증 하네스가 넣는 것과 같다(web·jdbc, 테스트는 h2·starter-test). 생성기가 쓴 빌드 파일은 이것으로 바꾼다 — 버전을
 * 고르는 것은 생성 코드 몫이 아니다.
 */
final class ProjectBuild {

  /** 클래스패스에서 버전을 못 읽을 때(이 저장소의 libs.versions.toml 과 맞춘다). */
  static final String DEFAULT_BOOT = "3.4.5";

  private static final Pattern BOOT_JAR =
      Pattern.compile("spring-boot-(\\d+\\.\\d+\\.\\d+[\\w.-]*)\\.jar");
  private static final Pattern BOOT_APP = Pattern.compile("@SpringBootApplication\\b");

  /** 운영 datasource 설정 틀(D-042). {@code prod} 프로필일 때만 읽힌다 — 특성 테스트·차등 검증은 H2 를 직접 꽂아 이 파일을 안 본다. */
  static final String PROD_CONFIG = "src/main/resources/application-prod.properties";

  /** 거래 하나의 생성 프로젝트 정보(여러 거래를 모을 때 읽는다, D-043). */
  static final String MANIFEST = ProjectManifest.FILE_NAME;

  private static final Pattern PROD_FILE = Pattern.compile("application-prod\\.(properties|ya?ml)");
  private static final List<String> OTHER_BUILDS =
      List.of("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts");

  private ProjectBuild() {}

  /**
   * 쓴 빌드 파일.
   *
   * @param files 쓴 파일(프로젝트 기준)
   * @param bootVersion Spring Boot 버전
   * @param replaced 생성기가 쓴 빌드 파일 중 바꾸거나 지운 것
   */
  record Written(List<String> files, String bootVersion, List<String> replaced) {

    Written {
      files = List.copyOf(files);
      replaced = List.copyOf(replaced);
    }
  }

  /**
   * @param ports 원본이 부른 외부 연동 포트(README 에 "운영 전에 구현할 어댑터"로 적는다)
   */
  static Written write(
      Path project,
      TransactionSlice s,
      String pkg,
      List<ExternalPorts.Port> ports,
      List<Path> targetLibs,
      Optional<String> testClass)
      throws IOException {
    return write(project, s, List.of(pkg), ports, targetLibs, testClass);
  }

  /**
   * @param packages base 패키지, 그 뒤에 생성 코드가 쓰는 이미 모은 공통 타입 패키지(D-062, 있으면) — 넣는 실행 클래스가 그 패키지도 스캔한다
   */
  static Written write(
      Path project,
      TransactionSlice s,
      List<String> packages,
      List<ExternalPorts.Port> ports,
      List<Path> targetLibs,
      Optional<String> testClass)
      throws IOException {
    return write(project, s, packages, ports, new Inputs(targetLibs, testClass, List.of()));
  }

  /**
   * 생성 프로젝트에 넣을 것을 고르는 입력.
   *
   * @param targetLibs 검증에 쓴 새 코드 라이브러리(빌드 파일 버전)
   * @param testClass 넣은 특성 테스트 클래스
   * @param was 모듈 밖 WAS 설정 파일·폴더(D-072) — 운영 설정의 JNDI 풀 값을 거기서도 찾는다
   */
  record Inputs(List<Path> targetLibs, Optional<String> testClass, List<Path> was) {}

  static Written write(
      Path project,
      TransactionSlice s,
      List<String> packages,
      List<ExternalPorts.Port> ports,
      Inputs in)
      throws IOException {
    List<Path> targetLibs = in.targetLibs();
    Optional<String> testClass = in.testClass();
    List<Path> was = in.was();
    String pkg = packages.get(0);
    String commonPkg = packages.size() > 1 ? packages.get(1) : "";
    String boot = bootVersion(targetLibs);
    String key = key(s);
    List<String> replaced = new ArrayList<>();
    for (String f : OTHER_BUILDS) {
      if (Files.deleteIfExists(project.resolve(f))) {
        replaced.add(f);
      }
    }
    if (Files.exists(project.resolve("pom.xml"))) {
      replaced.add("pom.xml");
    }
    List<String> files = new ArrayList<>();
    files.add(put(project, "pom.xml", pom(pkg, key, s, boot)));
    if (!hasBootApp(project.resolve("src/main/java"))) {
      String cls = Character.toUpperCase(key.charAt(0)) + key.substring(1) + "Application";
      files.add(
          put(
              project,
              "src/main/java/" + pkg.replace('.', '/') + "/" + cls + ".java",
              application(pkg, cls, s, commonPkg)));
    }
    String appFqcn = bootApp(project.resolve("src/main/java"));
    if (appFqcn != null) {
      String init = servletInitPath(appFqcn);
      if (!Files.exists(project.resolve(init))) {
        files.add(put(project, init, servletInitializer(appFqcn)));
      }
    }
    if (!hasProdConfig(project.resolve("src/main/resources"))) {
      LegacyJndi.Plan ds = LegacyJndi.read(s.legacyModule(), was);
      files.add(put(project, PROD_CONFIG, prodConfig(ds)));
      String ctx = LegacyJndi.contextXml(ds);
      if (ctx != null && !Files.exists(project.resolve(LegacyJndi.CONTEXT_XML))) {
        files.add(put(project, LegacyJndi.CONTEXT_XML, ctx));
      }
    }
    List<String> compat = LegacyCompat.single(project, pkg, files);
    files.add(
        put(
            project,
            "README.md",
            readme(s, pkg, boot, ports, testClass) + LegacyCompat.readmeSection(pkg, compat)));
    String app = files.stream().filter(f -> f.endsWith("Application.java")).findFirst().orElse("");
    files.add(
        put(project, MANIFEST, ProjectManifest.of(s, pkg, boot, ports, testClass, app).text()));
    return new Written(files, boot, replaced);
  }

  /** 새 코드 클래스패스의 {@code spring-boot-<버전>.jar} 에서 버전을 읽는다. */
  static String bootVersion(List<Path> libs) {
    for (Path p : libs) {
      Matcher m = BOOT_JAR.matcher(p.getFileName().toString());
      if (m.matches()) {
        return m.group(1);
      }
    }
    return DEFAULT_BOOT;
  }

  static String key(TransactionSlice s) {
    String dir = s.txCode().isEmpty() ? s.serviceMethod() : s.txCode();
    return dir.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
  }

  static String pom(String pkg, String key, TransactionSlice s, String boot) {
    String group = pkg.contains(".") ? pkg.substring(0, pkg.lastIndexOf('.')) : pkg;
    return pom(
        group,
        key,
        boot,
        "[" + s.txCode() + "] " + s.name() + " — 원본 " + s.serviceClass() + "#" + s.serviceMethod(),
        s.name());
  }

  /** 빌드 프로필: 운영 Oracle 드라이버(D-042)·외부 WAS war(D-056). */
  private static final String PROFILES =
      """
            <profiles>
                <!-- mvn -Poracle package: 운영 Oracle 드라이버(버전은 Spring Boot BOM 이 관리) -->
                <profile>
                    <id>oracle</id>
                    <dependencies>
                        <dependency>
                            <groupId>com.oracle.database.jdbc</groupId>
                            <artifactId>ojdbc11</artifactId>
                            <scope>runtime</scope>
                        </dependency>
                    </dependencies>
                </profile>
                <!-- mvn -Pwar package: 외부 WAS 용 war(D-056). 내장 Tomcat 은 provided(WEB-INF/lib-provided) — 같은 war 를 java -jar 로도 띄운다.
                     진입은 ServletInitializer(SpringBootServletInitializer). 데이터소스는 -Dspring.profiles.active=prod 와 SYSMRI_DB_* -->
                <profile>
                    <id>war</id>
                    <properties>
                        <sysmri.packaging>war</sysmri.packaging>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>org.springframework.boot</groupId>
                            <artifactId>spring-boot-starter-tomcat</artifactId>
                            <scope>provided</scope>
                        </dependency>
                    </dependencies>
                </profile>
            </profiles>
        """;

  /**
   * @param about 머리 주석 둘째 줄(거래·원본)
   * @param description 프로젝트 설명
   */
  static String pom(String group, String artifact, String boot, String about, String description) {
    return """
        <?xml version="1.0" encoding="UTF-8"?>
        <!-- SYS-MRI 현대화 에이전트가 쓴 빌드 파일(D-037). 버전은 차등 검증에 쓴 라이브러리(Spring Boot %3$s)와 같다.
             %4$s -->
        <project xmlns="http://maven.apache.org/POM/4.0.0"
                 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                 xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
            <modelVersion>4.0.0</modelVersion>

            <parent>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-starter-parent</artifactId>
                <version>%3$s</version>
                <relativePath/>
            </parent>

            <groupId>%1$s</groupId>
            <artifactId>%2$s</artifactId>
            <version>0.1.0-SNAPSHOT</version>
            <!-- 기본 jar(java -jar). mvn -Pwar package 면 외부 WAS(Tomcat 10.1 등)에 올리는 war(D-056) -->
            <packaging>${sysmri.packaging}</packaging>
            <name>%2$s</name>
            <description>%5$s (SYS-MRI 현대화)</description>

            <properties>
                <java.version>21</java.version>
                <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                <sysmri.packaging>jar</sysmri.packaging>
            </properties>

            <dependencies>
                <dependency>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-web</artifactId>
                </dependency>
                <dependency>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-jdbc</artifactId>
                </dependency>
                <!-- 운영 DB 드라이버는 프로필로 더한다(아래 oracle, D-042). 접속 설정은 application-prod.properties -->

                <!-- 특성 테스트: 원본 스키마·시드를 H2(Oracle 모드)에 넣고 돌린다 -->
                <dependency>
                    <groupId>com.h2database</groupId>
                    <artifactId>h2</artifactId>
                    <scope>test</scope>
                </dependency>
                <dependency>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-test</artifactId>
                    <scope>test</scope>
                </dependency>
            </dependencies>

            <build>
                <plugins>
                    <plugin>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-maven-plugin</artifactId>
                    </plugin>
                </plugins>
            </build>

        %6$s</project>
        """
        .formatted(xml(group), xml(artifact), xml(boot), xml(about), xml(description), PROFILES);
  }

  /** 원본 풀 설정 없이 쓰는 운영 datasource 틀(D-042 기본값). */
  static String prodConfig() {
    return prodConfig(LegacyPool.Mapping.none(""));
  }

  /**
   * 운영 datasource 설정 틀(D-042). 값은 모두 환경 변수로 받는다 — 비밀번호·접속 주소를 생성 코드나 저장소에 남기지 않는다. 커넥션 풀 값은 원본
   * commons-dbcp 설정에서 옮긴 것(D-065), 옮기지 못한 속성은 "검토" 주석으로 남긴다. 거래와 무관한 내용이라 여러 거래를 모아도 하나다.
   */
  static String prodConfig(LegacyPool.Mapping pool) {
    return prodConfig(new LegacyJndi.Plan(null, pool));
  }

  /** 원본이 JNDI 데이터소스면(D-067) jndi-name 을 켜고, 접속 값·풀은 그것을 끈 java -jar 때 쓴다. */
  static String prodConfig(LegacyJndi.Plan plan) {
    LegacyJndi.Choice j = plan.jndi();
    if (j == null) {
      return PROD_HEAD + PROD_CONNECT + PROD_JNDI_OFF + poolSection(plan.pool(), "") + PROD_TAIL;
    }
    String where =
        j.resource().isEmpty()
            ? "WAS 의 데이터소스 설정(전역 이름이다)"
            : "Tomcat 은 " + LegacyJndi.CONTEXT_XML + " 틀, JEUS·WebLogic 은 WAS 의 데이터소스 설정";
    String head =
        """
        # 원본은 WAS 가 주는 JNDI 데이터소스를 조회한다(D-067):
        #   %1$s
        # 외부 WAS 에 war 로 올리면(mvn -Pwar package) WAS 가 이 이름의 자원을 준다 — %2$s.
        # java -jar(내장 Tomcat)에는 JNDI 가 없다: %3$s=false 로 끄면 아래 접속 값과 커넥션 풀을 쓴다.
        spring.datasource.jndi-name=${%3$s:%4$s}

        # %3$s=false 일 때(java -jar)의 접속 값
        """
            .formatted(j.origin(), where, LegacyJndi.ENV, j.name());
    return PROD_HEAD
        + head
        + PROD_CONNECT
        + "\n"
        + poolSection(plan.pool(), " — " + LegacyJndi.ENV + "=false 일 때만 쓴다(JNDI 면 WAS 자원의 풀)")
        + PROD_TAIL;
  }

  /** prod 설정 파일을 SYS-MRI 가 썼는지(첫 줄). */
  static boolean writtenBySysmri(String text) {
    return text.startsWith(PROD_HEAD.substring(0, PROD_HEAD.indexOf('(')));
  }

  private static final String PROD_HEAD =
      """
      # SYS-MRI 현대화 에이전트가 쓴 운영 datasource 설정 틀(D-042). prod 프로필에서만 읽는다:
      #   mvn -Poracle package && java -jar target/<앱>.jar --spring.profiles.active=prod
      # 값은 배포 환경 변수로 준다. 이 파일에 접속 주소·계정·비밀번호를 적지 않는다.
      # 특성 테스트(mvn test)는 H2 를 직접 꽂으므로 이 파일과 무관하다.

      """;

  private static final String PROD_CONNECT =
      """
      spring.datasource.url=${SYSMRI_DB_URL}
      spring.datasource.username=${SYSMRI_DB_USERNAME}
      spring.datasource.password=${SYSMRI_DB_PASSWORD}
      # Oracle 이면 드라이버를 적지 않아도 URL(jdbc:oracle:thin:@…)로 고른다
      #spring.datasource.driver-class-name=oracle.jdbc.OracleDriver
      """;

  private static final String PROD_JNDI_OFF =
      """

      # WAS 가 주는 JNDI 데이터소스를 쓰면 위 세 줄 대신
      #spring.datasource.jndi-name=java:comp/env/jdbc/bankDS

      """;

  private static final String PROD_TAIL =
      """

      # 운영 DB 에 schema.sql·data.sql 을 돌리지 않는다(스키마는 원본 시스템이 가진다)
      spring.sql.init.mode=never
      """;

  private static String poolSection(LegacyPool.Mapping m, String when) {
    StringBuilder sb = new StringBuilder("# 커넥션 풀(HikariCP)" + when + ".");
    sb.append(
        m.source().isEmpty()
            ? " 원본 풀 설정에서 옮긴 값이 없어 SYS-MRI 기본값이다\n"
            : " 원본 " + m.source() + " 에서 옮긴 값(D-065)\n");
    sb.append("spring.datasource.hikari.pool-name=modern-pool\n");
    Map<String, LegacyPool.Line> rest = new LinkedHashMap<>(m.lines());
    for (Map.Entry<String, String> d : LegacyPool.DEFAULTS.entrySet()) {
      LegacyPool.Line l = rest.remove(d.getKey());
      poolLine(sb, d.getKey(), l == null ? d.getValue() : l.value(), l);
    }
    rest.values().stream()
        .sorted(Comparator.comparing(LegacyPool.Line::key))
        .forEach(l -> poolLine(sb, l.key(), l.value(), l));
    if (!m.same().isEmpty()) {
      sb.append("# 옮길 값 없음(HikariCP 가 이미 그렇게 한다):\n");
      m.same().forEach(n -> sb.append("#   ").append(note(n)).append('\n'));
    }
    if (!m.review().isEmpty()) {
      sb.append("# 검토 — 옮기지 못했다(틀린 값 대신 위 기본값을 두었다):\n");
      m.review().forEach(n -> sb.append("#   ").append(note(n)).append('\n'));
    }
    return sb.toString();
  }

  private static void poolLine(StringBuilder sb, String key, String value, LegacyPool.Line from) {
    if (from != null) {
      sb.append("#   원본 ").append(from.origin()).append('\n');
    }
    String env = LegacyPool.ENV.get(key);
    sb.append("spring.datasource.hikari.").append(key).append('=');
    sb.append(env == null ? value : "${" + env + ":" + value + "}").append('\n');
  }

  private static String note(LegacyPool.Note n) {
    return n.property().isEmpty() ? n.reason() : n.property() + " — " + n.reason();
  }

  /** README 의 운영 설정 절(거래 하나·여러 거래 프로젝트 공통). */
  static String opsSection() {
    return """
        ## 운영 설정

        `src/main/resources/application-prod.properties` 가 운영 datasource 틀이다(prod 프로필에서만 읽는다). 접속 값은 환경 변수
        `SYSMRI_DB_URL`·`SYSMRI_DB_USERNAME`·`SYSMRI_DB_PASSWORD`(풀 크기 `SYSMRI_DB_POOL_MAX` 등은 선택)로 준다. 원본이 WAS JNDI
        데이터소스를 쓰면 파일의 `jndi-name` 줄이 켜져 있고(D-067, war 를 Tomcat 에 올리면 `src/main/webapp/META-INF/context.xml` 자원 틀 —
        접속 값 `-Djndi.<이름>.url` 등), `java -jar` 로 띄울 때는 `SYSMRI_DB_JNDI=false` 로 끄고 위 환경 변수를 준다. Oracle 드라이버는 `mvn -Poracle package` 로 넣는다. 커넥션 풀(HikariCP) 값은 원본 commons-dbcp
        설정에서 옮겼고(D-065, 원본 속성을 줄마다 주석으로), 옮기지 못한 속성은 같은 파일의 `검토` 주석에 까닭과 함께 남겼다 — 배포 전에 본다.

        ```
        mvn -Poracle package
        SYSMRI_DB_URL=jdbc:oracle:thin:@//db:1521/BANK SYSMRI_DB_USERNAME=… SYSMRI_DB_PASSWORD=… \\
          java -jar target/*.jar --spring.profiles.active=prod
        ```

        업무 오류(오류 코드가 있는 예외)는 원본 거래 게이트웨이의 `errCode`·`errMsg` 두 값을 HTTP 422 본문으로 돌려준다 — SYS-MRI 가 쓴 실행 클래스 안
        `TxErrors`(D-046). 그 밖의 예외는 500 그대로다.
        """;
  }

  private static String application(String pkg, String cls, TransactionSlice s, String commonPkg) {
    String annotation =
        commonPkg.isEmpty()
            ? "@SpringBootApplication"
            : "// 이미 모은 프로젝트의 공통 타입(D-062)도 스캔한다\n@SpringBootApplication(scanBasePackages = {\""
                + pkg
                + "\", \""
                + commonPkg
                + "\"})";
    return """
        package %1$s;

        import org.springframework.boot.SpringApplication;
        import org.springframework.boot.autoconfigure.SpringBootApplication;
        %4$s
        /**
         * [%3$s] 실행 클래스 — 생성 코드에 없어 SYS-MRI 현대화 에이전트가 넣었다(D-037). 차등 검증·특성 테스트는 이 클래스를 빼고 base 패키지를
         * 스캔한다.
         */
        %6$s
        public class %2$s {

          public static void main(String[] args) {
            SpringApplication.run(%2$s.class, args);
          }
        %5$s}
        """
        .formatted(pkg, cls, s.txCode(), ERROR_IMPORTS, ERROR_ADVICE, annotation);
  }

  /** 실행 클래스에 함께 넣는 업무 오류 응답의 import(D-046). */
  static final String ERROR_IMPORTS =
      """
      import java.lang.reflect.Method;
      import java.util.LinkedHashMap;
      import java.util.Map;
      import org.springframework.http.ResponseEntity;
      import org.springframework.web.bind.annotation.ExceptionHandler;
      import org.springframework.web.bind.annotation.RestControllerAdvice;
      """;

  /**
   * 실행 클래스 안에 넣는 업무 오류 응답(D-046). 원본 거래 게이트웨이는 업무 예외를 {@code errCode}·{@code errMsg} 로 돌려주고 그 밖의
   * 예외는 그대로 던졌다. 새 REST 는 같은 두 값을 HTTP 422 본문으로 돌려주고, 오류 코드가 없는 예외는 그대로(500) 둔다. 오류 코드는 특성 테스트 실행기와
   * 같은 이름({@code code()}·{@code getCode()}·{@code getMsgCode()})으로 읽는다.
   */
  static final String ERROR_ADVICE =
      """

        /**
         * 업무 오류 응답 — SYS-MRI 현대화 에이전트가 넣었다(D-046). 오류 코드({@code code()}·{@code getCode()}·{@code getMsgCode()})가 있는
         * 예외는 원본 거래 게이트웨이처럼 {@code errCode}·{@code errMsg} 를 HTTP 422 로, 그 밖의 예외는 그대로 던진다(500).
         */
        @RestControllerAdvice
        public static class TxErrors {

          @ExceptionHandler(RuntimeException.class)
          public ResponseEntity<Map<String, Object>> business(RuntimeException e) {
            String code = code(e);
            if (code == null) {
              throw e;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("errCode", code);
            body.put("errMsg", e.getMessage());
            return ResponseEntity.unprocessableEntity().body(body);
          }

          static String code(Throwable t) {
            for (String name : new String[] {"code", "getCode", "getMsgCode"}) {
              try {
                Method m = t.getClass().getMethod(name);
                m.setAccessible(true);
                Object v = m.invoke(t);
                if (v != null) {
                  return String.valueOf(v);
                }
              } catch (ReflectiveOperationException | RuntimeException ignored) {
                // 다음 이름을 본다
              }
            }
            return null;
          }
        }
      """;

  private static String readme(
      TransactionSlice s,
      String pkg,
      String boot,
      List<ExternalPorts.Port> ports,
      Optional<String> testClass) {
    StringBuilder sb = new StringBuilder();
    sb.append("# [")
        .append(s.txCode())
        .append("] ")
        .append(s.name())
        .append(" — 현대화 코드\n\n")
        .append("SYS-MRI 현대화 에이전트가 원본 `")
        .append(s.serviceClass())
        .append('#')
        .append(s.serviceMethod())
        .append("` 과 차등 검증을 통과한 코드다. Java 21 · Spring Boot ")
        .append(boot)
        .append(" · base 패키지 `")
        .append(pkg)
        .append("`.\n\n## 빌드·테스트\n\n```\nmvn test\n```\n\n");
    testClass.ifPresent(
        t ->
            sb.append("`")
                .append(t)
                .append(
                    "` 이 원본을 돌린 결과(기대값 `src/test/resources/sysmri/`)와 같은지 본다 — 원본이 퇴역한 뒤의 안전망이다.")
                .append(" 동작을 일부러 바꿀 때는 기대값 파일을 고친다.\n\n"));
    if (!ports.isEmpty()) {
      sb.append("## 운영 전에 구현할 외부 연동 어댑터\n\n")
          .append(
              "아래 포트는 base 패키지 아래 인터페이스만 있다(테스트는 기록용 구현을 끼우고, 조회형은 원본이 받은 값을 재생한다). 앱을 띄우려면 운영 어댑터 빈이 있어야 한다.\n\n");
      for (ExternalPorts.Port p : ports) {
        sb.append("- `")
            .append(p.simpleName())
            .append("` (원본 `")
            .append(p.type())
            .append("`) — ")
            .append(p.query() ? "값을 돌려받는 조회형" : "내보내기")
            .append(": ")
            .append(String.join(", ", p.methods().stream().map(m -> "`" + m + "`").toList()))
            .append('\n');
      }
      sb.append('\n');
    }
    sb.append(opsSection());
    return sb.toString();
  }

  private static boolean hasProdConfig(Path res) throws IOException {
    if (!Files.isDirectory(res)) {
      return false;
    }
    try (var files = Files.list(res)) {
      return files.anyMatch(f -> PROD_FILE.matcher(f.getFileName().toString()).matches());
    }
  }

  /** 실행 클래스 FQCN(첫 {@code @SpringBootApplication} 파일의 패키지 + 파일 이름). 없으면 null. */
  static String bootApp(Path src) throws IOException {
    for (Path f : JavaBuild.javaFiles(src)) {
      String text = Files.readString(f, StandardCharsets.UTF_8);
      if (BOOT_APP.matcher(text).find()) {
        java.util.regex.Matcher m =
            java.util.regex.Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;").matcher(text);
        String name = f.getFileName().toString().replaceFirst("\\.java$", "");
        return m.find() ? m.group(1) + "." + name : name;
      }
    }
    return null;
  }

  /** 실행 클래스 옆 {@code ServletInitializer.java} 경로. */
  static String servletInitPath(String appFqcn) {
    int dot = appFqcn.lastIndexOf('.');
    String pkg = dot < 0 ? "" : appFqcn.substring(0, dot);
    return "src/main/java/"
        + (pkg.isEmpty() ? "" : pkg.replace('.', '/') + "/")
        + "ServletInitializer.java";
  }

  /**
   * 외부 WAS 진입(D-056): war 를 올리면 컨테이너가 이 {@code SpringBootServletInitializer} 로 실행 클래스를 띄운다. 실행 클래스와
   * 따로 두어 사람이 고친 실행 클래스를 건드리지 않는다. jar 로 띄울 때는 쓰이지 않는다.
   */
  static String servletInitializer(String appFqcn) {
    int dot = appFqcn.lastIndexOf('.');
    String pkg = dot < 0 ? "" : appFqcn.substring(0, dot);
    String cls = appFqcn.substring(dot + 1);
    return (pkg.isEmpty() ? "" : "package " + pkg + ";\n\n")
        + """
        import org.springframework.boot.builder.SpringApplicationBuilder;
        import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;

        /** 외부 WAS(Tomcat 10.1 등)에 war 로 올릴 때의 진입 — SYS-MRI 현대화 에이전트가 넣었다(D-056). {@code mvn -Pwar package}. */
        public class ServletInitializer extends SpringBootServletInitializer {

          @Override
          protected SpringApplicationBuilder configure(SpringApplicationBuilder b) {
            return b.sources(%s.class);
          }
        }
        """
            .formatted(cls);
  }

  private static boolean hasBootApp(Path src) throws IOException {
    for (Path f : JavaBuild.javaFiles(src)) {
      if (BOOT_APP.matcher(Files.readString(f, StandardCharsets.UTF_8)).find()) {
        return true;
      }
    }
    return false;
  }

  private static String put(Path project, String rel, String text) throws IOException {
    Path f = project.resolve(rel);
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
    return rel;
  }

  private static String xml(String s) {
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("--", "- -");
  }
}
