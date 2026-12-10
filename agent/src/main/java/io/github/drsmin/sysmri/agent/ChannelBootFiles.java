package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 채널 Boot 업그레이드(D-049)의 빌드 파일·설정·응답 보정·안내 원문. */
final class ChannelBootFiles {

  private ChannelBootFiles() {}

  record Dep(String group, String artifact, String version, String scope) {}

  record Pom(String groupId, String artifactId, String version, List<Dep> deps) {
    boolean jackson() {
      return deps.stream().anyMatch(d -> d.group().startsWith("com.fasterxml.jackson"));
    }
  }

  private static final Pattern DEP = Pattern.compile("(?s)<dependency>(.*?)</dependency>");

  static Pom readPom(String text) {
    // 프로젝트 의존성만(빌드 플러그인·의존성 관리·프로필 안의 것은 빼고)
    String noParent =
        text.replaceAll("(?s)<parent>.*?</parent>", "")
            .replaceAll("(?s)<build>.*?</build>", "")
            .replaceAll("(?s)<dependencyManagement>.*?</dependencyManagement>", "")
            .replaceAll("(?s)<profiles>.*?</profiles>", "")
            .replaceAll("(?s)<!--.*?-->", "");
    String head = noParent.replaceAll("(?s)<dependencies>.*", "");
    List<Dep> deps = new ArrayList<>();
    Matcher m = DEP.matcher(noParent);
    while (m.find()) {
      String d = m.group(1);
      deps.add(
          new Dep(tag(d, "groupId"), tag(d, "artifactId"), tag(d, "version"), tag(d, "scope")));
    }
    return new Pom(tag(head, "groupId"), tag(head, "artifactId"), tag(head, "version"), deps);
  }

  private static String tag(String xml, String name) {
    Matcher m = Pattern.compile("<" + name + ">\\s*([^<]*?)\\s*</" + name + ">").matcher(xml);
    return m.find() ? m.group(1) : null;
  }

  /** Boot 가 판을 정하거나 Boot 판으로 바꾸는 의존성 — 원본 pom 에서 뺀다. */
  static boolean replaced(Dep d) {
    String g = d.group() == null ? "" : d.group();
    return g.startsWith("org.springframework")
        || g.startsWith("com.fasterxml.jackson")
        || g.equals("javax.servlet")
        || g.startsWith("javax.servlet.")
        || g.equals("jakarta.servlet")
        || g.startsWith("jakarta.servlet.")
        || g.equals("taglibs")
        || g.equals("org.apache.taglibs")
        || g.equals("org.glassfish.web");
  }

  /**
   * starter-web 에 없는 Spring 모듈(spring-jdbc·spring-aspects·spring-tx 등) — 빼면 원본 XML 빈이 클래스를 못
   * 찾는다(D-054).
   */
  static boolean springModule(Dep d) {
    return "org.springframework".equals(d.group()) && !WEB_STARTER.contains(d.artifact());
  }

  private static final java.util.Set<String> WEB_STARTER =
      java.util.Set.of(
          "spring-webmvc",
          "spring-web",
          "spring-core",
          "spring-context",
          "spring-beans",
          "spring-aop",
          "spring-expression",
          "spring-jcl");

  static String pom(Pom p, String boot, boolean jsp, boolean jstl, boolean jndi) {
    StringBuilder deps = new StringBuilder();
    dep(deps, "org.springframework.boot", "spring-boot-starter-web", null, null, null);
    dep(
        deps,
        "org.springframework.boot",
        "spring-boot-starter-tomcat",
        null,
        "provided",
        "외부 WAS(Tomcat 10.1 등)에 war 로 올릴 때 컨테이너 것과 부딪치지 않게 provided(D-056) — java -jar 는 WEB-INF/lib-provided 로 그대로 뜬다");
    if (jsp) {
      dep(
          deps,
          "org.apache.tomcat.embed",
          "tomcat-embed-jasper",
          null,
          "provided",
          "JSP(원본 web.xml 의 컨테이너가 하던 일) — 외부 WAS 는 자기 Jasper 를 쓴다");
    }
    if (jstl) {
      dep(
          deps,
          "jakarta.servlet.jsp.jstl",
          "jakarta.servlet.jsp.jstl-api",
          null,
          null,
          "JSTL 3 — JSP taglib uri 는 그대로 읽힌다");
      dep(deps, "org.glassfish.web", "jakarta.servlet.jsp.jstl", null, null, null);
    }
    if (jndi) {
      dep(
          deps,
          "com.zaxxer",
          "HikariCP",
          null,
          null,
          "web.xml resource-ref 데이터소스(내장 Tomcat JNDI). JDBC 드라이버는 운영 DB 것을 더한다");
    }
    for (Dep d : p.deps()) {
      if (!replaced(d)) {
        dep(deps, d.group(), d.artifact(), d.version(), d.scope(), "원본 의존성 그대로");
      } else if (springModule(d)) {
        dep(deps, d.group(), d.artifact(), null, d.scope(), "원본 Spring 모듈 — 판은 Boot 가 정한다(D-054)");
      }
    }
    return """
        <?xml version="1.0" encoding="UTF-8"?>
        <!-- SYS-MRI channel-upgrade(D-049)가 원본 pom 좌표로 다시 쓴 Spring Boot %2$s 빌드. Spring·서블릿·JSTL·Jackson 판은 Boot 가 정한다 -->
        <project xmlns="http://maven.apache.org/POM/4.0.0">
            <modelVersion>4.0.0</modelVersion>
            <parent>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-starter-parent</artifactId>
                <version>%2$s</version>
                <relativePath/>
            </parent>
            <groupId>%1$s</groupId>
            <artifactId>%3$s</artifactId>
            <version>%4$s</version>
            <packaging>war</packaging>
            <properties>
                <java.version>21</java.version>
                <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
            </properties>
            <dependencies>
        %5$s    </dependencies>
            <build>
                <plugins>
                    <plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin>
                </plugins>
            </build>
        </project>
        """
        .formatted(
            p.groupId(), boot, p.artifactId(), p.version() == null ? "1.0.0" : p.version(), deps);
  }

  private static void dep(
      StringBuilder sb, String g, String a, String v, String scope, String why) {
    if (why != null) {
      sb.append("        <!-- ").append(why).append(" -->\n");
    }
    sb.append("        <dependency><groupId>")
        .append(g)
        .append("</groupId><artifactId>")
        .append(a)
        .append("</artifactId>");
    if (v != null) {
      sb.append("<version>").append(v).append("</version>");
    }
    if (scope != null) {
      sb.append("<scope>").append(scope).append("</scope>");
    }
    sb.append("</dependency>\n");
  }

  /**
   * 외부 WAS 용 {@code META-INF/context.xml}(D-056): web.xml resource-ref 데이터소스를 WAS 컨텍스트 자원으로. 값은 내장
   * Tomcat 과 같은 이름의 시스템 속성({@code -Djndi.<이름>.url} 등 — Tomcat 이 {@code ${…}} 를 시스템 속성으로 바꾼다). 원본에
   * context.xml 이 있으면 쓰지 않는다.
   */
  static String contextXml(List<String> dataSources) {
    StringBuilder sb =
        new StringBuilder(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<!-- SYS-MRI channel-upgrade(D-056): 외부 WAS(Tomcat)에 war 로 올릴 때의 JNDI 데이터소스. 값은 -Djndi.<이름>.url·username·password\n"
                + "     (java -jar 내장 Tomcat 과 같은 이름). 운영 WAS 가 자원을 server.xml·conf/Catalina 에서 주면 이 파일은 지운다 -->\n"
                + "<Context>\n");
    for (String ds : dataSources) {
      String k = ChannelBootApp.jndiKey(ds);
      sb.append("    <Resource name=\"")
          .append(ds)
          .append("\" auth=\"Container\" type=\"javax.sql.DataSource\"\n")
          .append("              factory=\"com.zaxxer.hikari.HikariJNDIFactory\"\n")
          .append("              jdbcUrl=\"${jndi.")
          .append(k)
          .append(".url}\" username=\"${jndi.")
          .append(k)
          .append(".username:-}\" password=\"${jndi.")
          .append(k)
          .append(".password:-}\"/>\n");
    }
    return sb.append("</Context>\n").toString();
  }

  static String properties(ChannelWebXml web, boolean defaultServlet) {
    StringBuilder sb = new StringBuilder("\n# ---- SYS-MRI channel-upgrade(D-049) ----\n");
    if (web.encoding() != null) {
      sb.append("# web.xml CharacterEncodingFilter(/*) — Boot 인코딩 필터가 같은 일을 한다\n")
          .append("server.servlet.encoding.charset=")
          .append(web.encoding())
          .append('\n');
      if (web.forceEncoding()) {
        sb.append("server.servlet.encoding.force=true\n");
      }
    }
    if (defaultServlet) {
      sb.append("# 원본 web.xml 이 없던 경로(정적 파일)는 컨테이너 기본 서블릿이 줬다 — Boot 는 기본으로 안 올린다\n")
          .append("server.servlet.register-default-servlet=true\n");
    }
    for (String ds : web.dataSources()) {
      String k = ChannelBootApp.jndiKey(ds);
      sb.append("# JNDI ")
          .append(ds)
          .append(" (내장 Tomcat) — 운영 값은 환경 변수로\njndi.")
          .append(k)
          .append(".url=${SYSMRI_JNDI_")
          .append(k.toUpperCase(java.util.Locale.ROOT).replace('-', '_'))
          .append("_URL}\n");
    }
    return sb.toString();
  }

  static String jsonCharset(String text, Matcher m) {
    String p = m.group(1);
    String block =
        "<"
            + p
            + ":annotation-driven>\n"
            + "        <!-- SYS-MRI channel-upgrade(D-049): Spring 5.2+ 는 application/json 에 charset 을 붙이지 않는다 — 원본(Spring 4) 응답 헤더 그대로 -->\n"
            + "        <"
            + p
            + ":message-converters>\n"
            + "            <bean class=\"org.springframework.http.converter.json.MappingJackson2HttpMessageConverter\">\n"
            + "                <property name=\"supportedMediaTypes\" value=\"application/json;charset=UTF-8\"/>\n"
            + "            </bean>\n"
            + "        </"
            + p
            + ":message-converters>\n"
            + "    </"
            + p
            + ":annotation-driven>";
    return text.substring(0, m.start()) + block + text.substring(m.end());
  }

  static String notes(
      ChannelUpgrade.Result r,
      Pom p,
      boolean jsp,
      boolean jstl,
      boolean defaultServlet,
      boolean mvcXml) {
    StringBuilder sb =
        new StringBuilder("# 채널 Spring Boot 업그레이드 — SYS-MRI channel-upgrade (D-049)\n\n");
    sb.append("원본 `")
        .append(p.groupId())
        .append(':')
        .append(p.artifactId())
        .append(
            "` 을 OpenRewrite(jakarta·Spring 6) 뒤 Boot 앱으로 바꿨다. 행동은 바꾸지 않는다 — 판정은 같은 흉내 백엔드에 붙인 전후 응답 차등")
        .append("(`docs/verification/channel-boot3/compare.sh`).\n\n## 바꾼 것\n\n")
        .append("- `web.xml` 지움 → 실행 클래스 `")
        .append(r.application())
        .append("`\n- 원본 XML 그대로 `@ImportResource`: ")
        .append(String.join(", ", r.imported().stream().map(s -> "`" + s + "`").toList()))
        .append(mvcXml ? " (XML 이 MVC 를 켜서 Boot MVC 자동 구성 끔)" : "")
        .append("\n- DispatcherServlet 매핑 그대로: ")
        .append(r.mappings().isEmpty() ? "(없음)" : String.join(" ", r.mappings()))
        .append("\n- pom: Boot parent·war")
        .append(jsp ? "·Jasper(JSP)" : "")
        .append(jstl ? "·JSTL 3" : "")
        .append(r.jndi().isEmpty() ? "" : "·HikariCP(JNDI)")
        .append(", Spring·서블릿·JSTL·Jackson 은 Boot 판\n");
    if (defaultServlet) {
      sb.append("- 정적 파일용 기본 서블릿 켬(`server.servlet.register-default-servlet=true`)\n");
    }
    for (String ds : r.jndi()) {
      sb.append("- JNDI `")
          .append(ds)
          .append("` → 내장 Tomcat naming, 설정 `jndi.")
          .append(ChannelBootApp.jndiKey(ds))
          .append(".url`·username·password\n");
    }
    for (String x : r.jsonCharset()) {
      sb.append("- `").append(x).append("`: JSON 응답에 `charset=UTF-8` 변환기(Spring 5.2+ 가 뗀 것)\n");
    }
    sb.append("\n## 사람이 볼 것\n\n");
    if (r.notes().isEmpty()) {
      sb.append("- 없음\n");
    }
    r.notes().forEach(n -> sb.append("- ").append(n).append('\n'));
    sb.append("\nJNDI 드라이버(운영 DB)는 pom 에 더한다. 외부 WAS 에 war 로 올리면 JNDI·기본 서블릿은 WAS 설정을 따른다.\n");
    return sb.toString();
  }
}
