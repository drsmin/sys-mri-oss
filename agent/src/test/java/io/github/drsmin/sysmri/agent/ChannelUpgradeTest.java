package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 채널 Boot 업그레이드 손 보정을 명령으로(D-049). 벤치 채널(web.xml·Spring 4 XML·JSP·JSTL·JNDI)에서 D-047 에서 손으로 만든 것과
 * 같은 일(pom·실행 클래스·기본 서블릿·JSON charset)을 하는지, 만든 실행 클래스가 Boot 클래스패스로 컴파일되는지 본다. 전후 응답 판정(7/7)은
 * docs/verification/channel-boot3/.
 */
class ChannelUpgradeTest {

  private static final Path CHANNEL = Path.of("..", "benchmark", "bank-channel").normalize();

  @Test
  void 벤치_채널을_Boot_앱으로_바꾸고_실행_클래스가_컴파일된다(@TempDir Path tmp) throws IOException {
    Path module = tmp.resolve("module");
    copy(CHANNEL, module);
    Path out = tmp.resolve("boot");
    ChannelUpgrade.Result r = ChannelUpgrade.upgrade(module, out, null, null);

    assertThat(r.application()).isEqualTo("com.bank.channel.boot.BankChannelApplication");
    assertThat(r.imported()).containsExactly("/WEB-INF/config/dispatcher-servlet.xml");
    assertThat(r.mappings()).containsExactly("*.do");
    assertThat(r.jndi()).containsExactly("jdbc/channelDS");
    assertThat(out.resolve("src/main/webapp/WEB-INF/web.xml")).doesNotExist();
    assertThat(module.resolve("src/main/webapp/WEB-INF/web.xml")).exists();
    Path app = out.resolve("src/main/java/com/bank/channel/boot/BankChannelApplication.java");
    assertThat(app)
        .content(StandardCharsets.UTF_8)
        .contains(
            "@SpringBootApplication(exclude = WebMvcAutoConfiguration.class)",
            "@ImportResource({\"/WEB-INF/config/dispatcher-servlet.xml\"})",
            "new ServletRegistrationBean<>(ds, \"*.do\")",
            "return () -> \"\";",
            "tomcat.enableNaming();",
            "setRegisterErrorPageFilter(false);",
            "add(context, \"jdbc/channelDS\", \"channelDS\");");
    assertThat(out.resolve("pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "<artifactId>spring-boot-starter-parent</artifactId>",
            "<packaging>war</packaging>",
            "tomcat-embed-jasper",
            "jakarta.servlet.jsp.jstl-api",
            "HikariCP",
            "<artifactId>bank-channel</artifactId>",
            // 외부 WAS war(D-056): 내장 Tomcat·Jasper 는 provided
            "<artifactId>spring-boot-starter-tomcat</artifactId><scope>provided</scope>",
            "<artifactId>tomcat-embed-jasper</artifactId><scope>provided</scope>")
        .doesNotContain(
            "spring-webmvc", "jackson-databind", "servlet-api", "<version>1.2</version>");
    assertThat(out.resolve("src/main/webapp/META-INF/context.xml"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "<Resource name=\"jdbc/channelDS\"",
            "factory=\"com.zaxxer.hikari.HikariJNDIFactory\"",
            "jdbcUrl=\"${jndi.channelDS.url}\"",
            "username=\"${jndi.channelDS.username:-}\"");
    assertThat(out.resolve("src/main/resources/application.properties"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "server.servlet.register-default-servlet=true",
            "server.servlet.encoding.charset=UTF-8",
            "jndi.channelDS.url=");
    assertThat(out.resolve("src/main/webapp/WEB-INF/config/dispatcher-servlet.xml"))
        .content(StandardCharsets.UTF_8)
        .contains("<mvc:message-converters>", "application/json;charset=UTF-8")
        .doesNotContain("<mvc:annotation-driven/>");
    assertThat(r.jsonCharset())
        .containsExactly("src/main/webapp/WEB-INF/config/dispatcher-servlet.xml");
    // OpenRewrite(①)를 안 돌린 원본이라 javax.servlet 이 남았다고 알린다
    assertThat(r.notes())
        .anyMatch(n -> n.contains("javax.servlet 이 남았다"))
        .noneMatch(n -> n.contains("타일즈") || n.contains("Thymeleaf"));
    assertThat(out.resolve(ChannelUpgrade.NOTES))
        .content(StandardCharsets.UTF_8)
        .contains("BankChannelApplication", "jndi.channelDS.url", "javax.servlet");

    JavaBuild.Result built =
        JavaBuild.compile(List.of(app), targetCp(), tmp.resolve("classes"), 21);
    assertThat(built.ok()).as(built.log()).isTrue();

    assertThatThrownBy(() -> ChannelUpgrade.upgrade(module, out, null, null))
        .hasMessageContaining("비어 있지 않다");
  }

  @Test
  void 루트_컨텍스트_필터_서블릿_리스너는_등록_빈으로_못_옮긴_항목은_알린다(@TempDir Path tmp) throws IOException {
    Path module = tmp.resolve("m");
    Files.createDirectories(module.resolve("src/main/webapp/WEB-INF"));
    Files.createDirectories(module.resolve("src/main/java/com/x/web"));
    Files.writeString(
        module.resolve("src/main/java/com/x/web/A.java"), "package com.x.web;\nclass A {}\n");
    Files.writeString(
        module.resolve("pom.xml"),
        """
        <project><groupId>com.x</groupId><artifactId>x-web</artifactId><version>3.1</version>
        <dependencies>
          <dependency><groupId>org.springframework</groupId><artifactId>spring-webmvc</artifactId><version>4.3.30.RELEASE</version></dependency>
          <dependency><groupId>commons-lang</groupId><artifactId>commons-lang</artifactId><version>2.6</version></dependency>
        </dependencies>
        <build><plugins><plugin><artifactId>p</artifactId>
          <dependencies><dependency><groupId>org.openrewrite.recipe</groupId><artifactId>rewrite-spring</artifactId><version>1</version></dependency></dependencies>
        </plugin></plugins></build></project>
        """);
    Files.writeString(
        module.resolve("src/main/webapp/WEB-INF/web.xml"),
        """
        <web-app xmlns="https://jakarta.ee/xml/ns/jakartaee" version="6.0">
          <context-param><param-name>contextConfigLocation</param-name><param-value>classpath:spring/root.xml, classpath:spring/dao.xml</param-value></context-param>
          <listener><listener-class>org.springframework.web.context.ContextLoaderListener</listener-class></listener>
          <listener><listener-class>com.x.web.AuditListener</listener-class></listener>
          <filter><filter-name>auth</filter-name><filter-class>com.x.web.AuthFilter</filter-class>
            <init-param><param-name>skip</param-name><param-value>/login</param-value></init-param></filter>
          <filter-mapping><filter-name>auth</filter-name><url-pattern>/app/*</url-pattern></filter-mapping>
          <servlet><servlet-name>app</servlet-name><servlet-class>org.springframework.web.servlet.DispatcherServlet</servlet-class></servlet>
          <servlet-mapping><servlet-name>app</servlet-name><url-pattern>/app/*</url-pattern></servlet-mapping>
          <servlet><servlet-name>img</servlet-name><servlet-class>com.x.web.ImageServlet</servlet-class><load-on-startup>2</load-on-startup></servlet>
          <servlet-mapping><servlet-name>img</servlet-name><url-pattern>/img/*</url-pattern></servlet-mapping>
          <error-page><error-code>404</error-code><location>/404.jsp</location></error-page>
        </web-app>
        """);
    ChannelUpgrade.Result r = ChannelUpgrade.upgrade(module, tmp.resolve("o"), "3.3.0", null);
    assertThat(r.imported())
        .containsExactly(
            "classpath:spring/root.xml", "classpath:spring/dao.xml", "/WEB-INF/app-servlet.xml");
    String app =
        Files.readString(tmp.resolve("o/src/main/java/com/x/web/boot/XWebApplication.java"));
    assertThat(app)
        .contains(
            "@SpringBootApplication\n",
            "return () -> \"/app\";",
            "new ServletRegistrationBean<>(new com.x.web.ImageServlet(), \"/img/*\")",
            "r.setLoadOnStartup(2);",
            "new FilterRegistrationBean<>(new com.x.web.AuthFilter())",
            "r.addInitParameter(\"skip\", \"/login\");",
            "new ServletListenerRegistrationBean<>(new com.x.web.AuditListener())")
        .doesNotContain("WebMvcAutoConfiguration", "enableNaming");
    assertThat(tmp.resolve("o/pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains("<version>3.3.0</version>", "commons-lang", "<version>3.1</version>")
        .doesNotContain("rewrite-spring", "spring-webmvc", "jasper");
    assertThat(r.notes())
        .anyMatch(n -> n.contains("<error-page>"))
        .anyMatch(n -> n.contains("못 찾았다") && n.contains("classpath:spring/root.xml"));
  }

  @Test
  void 루트_XML_와일드카드를_풀고_starter_web_밖_Spring_모듈은_판_없이_남긴다(@TempDir Path tmp) throws IOException {
    Path module = tmp.resolve("m");
    Files.createDirectories(module.resolve("src/main/webapp/WEB-INF"));
    Files.createDirectories(module.resolve("src/main/resources/spring"));
    for (String p : List.of("com/bank/a/A", "com/bank/b/B", "sysmri/verify/V")) {
      Path f = module.resolve("src/main/java/" + p + ".java");
      Files.createDirectories(f.getParent());
      Files.writeString(
          f, "package " + p.substring(0, p.lastIndexOf('/')).replace('/', '.') + ";\nclass X {}\n");
    }
    Files.writeString(module.resolve("src/main/resources/spring/context-common.xml"), "<beans/>");
    Files.writeString(module.resolve("src/main/resources/spring/context-service.xml"), "<beans/>");
    Files.writeString(
        module.resolve("src/main/webapp/WEB-INF/d-servlet.xml"),
        """
        <beans>
          <bean class="org.springframework.web.servlet.view.tiles3.TilesConfigurer"/>
          <bean class="org.thymeleaf.spring5.view.ThymeleafViewResolver"/>
        </beans>
        """);
    Files.writeString(
        module.resolve("pom.xml"),
        """
        <project><groupId>com.bank</groupId><artifactId>bank-core</artifactId><version>1</version>
        <dependencies>
          <dependency><groupId>org.springframework</groupId><artifactId>spring-webmvc</artifactId><version>4.3.30.RELEASE</version></dependency>
          <dependency><groupId>org.springframework</groupId><artifactId>spring-jdbc</artifactId><version>4.3.30.RELEASE</version></dependency>
          <dependency><groupId>org.springframework</groupId><artifactId>spring-aspects</artifactId><version>4.3.30.RELEASE</version></dependency>
        </dependencies></project>
        """);
    Files.writeString(
        module.resolve("src/main/webapp/WEB-INF/web.xml"),
        """
        <web-app xmlns="https://jakarta.ee/xml/ns/jakartaee" version="6.0">
          <context-param><param-name>contextConfigLocation</param-name><param-value>classpath:spring/context-*.xml</param-value></context-param>
          <listener><listener-class>org.springframework.web.context.ContextLoaderListener</listener-class></listener>
          <servlet><servlet-name>d</servlet-name><servlet-class>org.springframework.web.servlet.DispatcherServlet</servlet-class></servlet>
          <servlet-mapping><servlet-name>d</servlet-name><url-pattern>*.do</url-pattern></servlet-mapping>
        </web-app>
        """);
    ChannelUpgrade.Result r = ChannelUpgrade.upgrade(module, tmp.resolve("o"), null, null);
    // 공통 접두가 없으면 앞 두 마디가 가장 많은 패키지(검증용 sysmri.verify 하나가 섞여도 com.bank)
    assertThat(r.application()).isEqualTo("com.bank.boot.BankCoreApplication");
    assertThat(r.notes())
        .noneMatch(n -> n.contains("못 찾았다"))
        // Spring 6 에서 빠지거나 바뀐 뷰 엔진(D-057)
        .anyMatch(n -> n.contains("타일즈 지원을 뺐다") && n.contains("WEB-INF/d-servlet.xml"))
        .anyMatch(n -> n.contains("thymeleaf-spring6") && n.contains("WEB-INF/d-servlet.xml"));
    String pom = Files.readString(tmp.resolve("o/pom.xml"));
    assertThat(pom)
        .contains(
            "<artifactId>spring-jdbc</artifactId></dependency>",
            "<artifactId>spring-aspects</artifactId></dependency>")
        .doesNotContain("4.3.30", "<artifactId>spring-webmvc</artifactId>");
  }

  private static List<Path> targetCp() {
    String v = System.getProperty("sysmri.target.cp");
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 sysmri.target.cp").isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  private static void copy(Path from, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(from)) {
      for (Path p : s.toList()) {
        Path t = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(t);
        } else {
          Files.copy(p, t);
        }
      }
    }
  }
}
