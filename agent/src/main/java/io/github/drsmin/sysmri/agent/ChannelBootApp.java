package io.github.drsmin.sysmri.agent;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * web.xml 대신 쓸 Boot 실행 클래스 원문(D-049): 원본 XML {@code @ImportResource}·DispatcherServlet
 * 매핑·서블릿·필터·리스너·JNDI.
 */
final class ChannelBootApp {

  private final ChannelWebXml web;
  private final Set<String> imports = new TreeSet<>();
  private final StringBuilder beans = new StringBuilder();

  private ChannelBootApp(ChannelWebXml web) {
    this.web = web;
  }

  /** JNDI 이름 → 설정 키 조각(jdbc/channelDS → channelDS). */
  static String jndiKey(String name) {
    String n = name.startsWith("jdbc/") ? name.substring(5) : name;
    return n.replaceAll("[^A-Za-z0-9]+", "-");
  }

  static String dispatcherPath(List<String> mappings) {
    for (String m : mappings) {
      if (m.endsWith("/*") && m.length() > 2) {
        return m.substring(0, m.length() - 2);
      }
    }
    return "";
  }

  static String source(
      String pkg, String cls, ChannelWebXml web, List<String> imported, boolean mvcXml) {
    ChannelBootApp a = new ChannelBootApp(web);
    a.imports.add("org.springframework.boot.SpringApplication");
    a.imports.add("org.springframework.boot.autoconfigure.SpringBootApplication");
    a.imports.add("org.springframework.boot.builder.SpringApplicationBuilder");
    a.imports.add("org.springframework.boot.web.servlet.support.SpringBootServletInitializer");
    a.imports.add("org.springframework.context.annotation.ImportResource");
    a.dispatcher();
    a.servlets();
    a.filters();
    a.listeners();
    a.jndi();
    return a.render(pkg, cls, imported, mvcXml);
  }

  private void dispatcher() {
    boolean customMapping = !web.mappings().isEmpty() && !web.mappings().equals(List.of("/"));
    if (customMapping) {
      imports.add("org.springframework.boot.autoconfigure.web.servlet.DispatcherServletPath");
      imports.add("org.springframework.boot.web.servlet.ServletRegistrationBean");
      imports.add("org.springframework.context.annotation.Bean");
      imports.add("org.springframework.web.servlet.DispatcherServlet");
      beans.append(
          """

            /** web.xml 의 %1$s 매핑 %2$s 그대로(Boot 기본은 "/"). 그 밖의 경로는 원본처럼 DispatcherServlet 에 오지 않는다. */
            @Bean
            ServletRegistrationBean<DispatcherServlet> dispatcherServletRegistration(DispatcherServlet ds) {
              ServletRegistrationBean<DispatcherServlet> r = new ServletRegistrationBean<>(ds, %3$s);
              r.setName("%1$s");
              r.setLoadOnStartup(1);
              return r;
            }

            /** 오류 페이지 구성이 찾는 DispatcherServlet 경로. */
            @Bean
            DispatcherServletPath dispatcherServletPath() {
              return () -> "%4$s";
            }
          """
              .formatted(
                  web.dispatcherName(),
                  String.join(" ", web.mappings()),
                  quoted(web.mappings()),
                  dispatcherPath(web.mappings())));
    }
  }

  private void servlets() {
    int n = 0;
    for (ChannelWebXml.Servlet s : web.servlets()) {
      imports.add("org.springframework.boot.web.servlet.ServletRegistrationBean");
      imports.add("org.springframework.context.annotation.Bean");
      beans.append(
          """

            /** web.xml servlet %1$s. */
            @Bean
            ServletRegistrationBean<%2$s> servlet%3$d() {
              ServletRegistrationBean<%2$s> r = new ServletRegistrationBean<>(new %2$s(), %4$s);
              r.setName("%1$s");
          %5$s%6$s    return r;
            }
          """
              .formatted(
                  s.name(),
                  s.cls(),
                  n++,
                  quoted(s.urls()),
                  initParams(s.params()),
                  s.load() >= 0 ? "    r.setLoadOnStartup(" + s.load() + ");\n" : ""));
    }
  }

  private void filters() {
    int n = 0;
    for (ChannelWebXml.Filter f : web.filters()) {
      imports.add("org.springframework.boot.web.servlet.FilterRegistrationBean");
      imports.add("org.springframework.context.annotation.Bean");
      beans.append(
          """

            /** web.xml filter %1$s. */
            @Bean
            FilterRegistrationBean<%2$s> filter%3$d() {
              FilterRegistrationBean<%2$s> r = new FilterRegistrationBean<>(new %2$s());
              r.setName("%1$s");
              r.addUrlPatterns(%4$s);
          %5$s    return r;
            }
          """
              .formatted(f.name(), f.cls(), n++, quoted(f.urls()), initParams(f.params())));
    }
  }

  private void listeners() {
    int n = 0;
    for (String l : web.listeners()) {
      imports.add("org.springframework.boot.web.servlet.ServletListenerRegistrationBean");
      imports.add("org.springframework.context.annotation.Bean");
      beans.append(
          """

            /** web.xml listener. */
            @Bean
            ServletListenerRegistrationBean<%1$s> listener%2$d() {
              return new ServletListenerRegistrationBean<>(new %1$s());
            }
          """
              .formatted(l, n++));
    }
  }

  private void jndi() {
    if (web.dataSources().isEmpty()) {
      return;
    }
    imports.add("org.apache.catalina.Context");
    imports.add("org.apache.tomcat.util.descriptor.web.ContextResource");
    imports.add("org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory");
    imports.add("org.springframework.boot.web.embedded.tomcat.TomcatWebServer");
    imports.add("org.springframework.context.annotation.Bean");
    imports.add("org.springframework.core.env.Environment");
    StringBuilder res = new StringBuilder();
    for (String ds : web.dataSources()) {
      res.append("        add(context, \"")
          .append(ds)
          .append("\", \"")
          .append(jndiKey(ds))
          .append("\");\n");
    }
    beans.append(
        """

            /**
             * web.xml resource-ref 데이터소스 %1$s — 내장 Tomcat 은 JNDI 가 꺼져 있어 켜고 등록한다. 값은 설정 jndi.<이름>.url·username·password
             * (외부 WAS 에 war 로 올리면 이 빈은 안 쓰이고 WAS 의 JNDI 를 쓴다).
             */
            @Bean
            TomcatServletWebServerFactory tomcat(Environment env) {
              return new TomcatServletWebServerFactory() {
                @Override
                protected TomcatWebServer getTomcatWebServer(org.apache.catalina.startup.Tomcat tomcat) {
                  tomcat.enableNaming();
                  return super.getTomcatWebServer(tomcat);
                }

                @Override
                protected void postProcessContext(Context context) {
          %2$s      }

                private void add(Context context, String name, String key) {
                  ContextResource r = new ContextResource();
                  r.setName(name);
                  r.setType("javax.sql.DataSource");
                  r.setProperty("factory", "com.zaxxer.hikari.HikariJNDIFactory");
                  r.setProperty("jdbcUrl", env.getRequiredProperty("jndi." + key + ".url"));
                  r.setProperty("username", env.getProperty("jndi." + key + ".username", ""));
                  r.setProperty("password", env.getProperty("jndi." + key + ".password", ""));
                  context.getNamingResources().addResource(r);
                }
              };
            }
          """
            .formatted(String.join(", ", web.dataSources()), res));
  }

  private String render(String pkg, String cls, List<String> imported, boolean mvcXml) {
    String exclude = "";
    if (mvcXml) {
      imports.add("org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration");
      exclude = "(exclude = WebMvcAutoConfiguration.class)";
    }
    StringBuilder head = new StringBuilder("package " + pkg + ";\n\n");
    imports.forEach(i -> head.append("import ").append(i).append(";\n"));
    return head
        + """

        /**
         * web.xml 대신 — SYS-MRI channel-upgrade(D-049)가 원본 web.xml 에서 만들었다. 빈 구성은 원본 XML 을 그대로 읽는다(%3$s).%4$s
         * 이 클래스는 %1$s 에 두어 Boot 스캔이 원본 패키지를 다시 훑지 않는다.
         */
        @SpringBootApplication%5$s
        @ImportResource({%6$s})
        public class %2$s extends SpringBootServletInitializer {

          /**
           * 외부 WAS 에 war 로 올릴 때(D-056) 처리 못 한 예외는 원본처럼 컨테이너가 500 으로 낸다. Boot 의 ErrorPageFilter 는 {@code /error} 로
           * 넘기는데 DispatcherServlet 이 원본 매핑만 받아 404 가 된다.
           */
          public %2$s() {
            setRegisterErrorPageFilter(false);
          }

          public static void main(String[] args) {
            SpringApplication.run(%2$s.class, args);
          }

          @Override
          protected SpringApplicationBuilder configure(SpringApplicationBuilder b) {
            return b.sources(%2$s.class);
          }
        %7$s}
        """
            .formatted(
                pkg,
                cls,
                String.join(", ", imported),
                mvcXml
                    ? "\n * XML 의 annotation-driven·뷰 리졸버가 MVC 를 맡으므로 Boot MVC 자동 구성은 끈다(켜 두면 같은 이름 빈이 부딪친다)."
                    : "",
                exclude,
                quoted(imported),
                beans);
  }

  private static String quoted(List<String> v) {
    return String.join(", ", v.stream().map(s -> "\"" + s.replace("\"", "\\\"") + "\"").toList());
  }

  private static String initParams(Map<String, String> params) {
    StringBuilder sb = new StringBuilder();
    params.forEach(
        (k, v) ->
            sb.append("    r.addInitParameter(\"")
                .append(k)
                .append("\", \"")
                .append(v == null ? "" : v.replace("\"", "\\\""))
                .append("\");\n"));
    return sb.toString();
  }
}
