package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.revision.RevisionJobs;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.core.vuln.VulnExceptionStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.Ordered;

/**
 * 시각화 서버(D-014·D-023). 스냅샷 하나(여러 시스템이면 요청이 고른 하나, D-091)를 읽기 전용으로 보여 준다(쓰기는 명시해 켠 예외 목록 파일뿐,
 * D-078): {@code /api/*} 는 core 질의 결과(MCP 와 같은 모양, FR-45), 그 밖은 jar 에 든 React 화면. 기본은 {@code
 * 127.0.0.1} 에만 묶는다. 사내 공유 서버는 웹 로그인 {@link WebAuth}(내장 계정 파일·신뢰 프록시 SSO 머리, FR-76·D-090)를 켠다.
 */
public final class WebServer implements AutoCloseable {

  /** 기본 바인딩 주소. */
  public static final String DEFAULT_HOST = "127.0.0.1";

  /** 기본 포트. */
  public static final int DEFAULT_PORT = 7300;

  private final ConfigurableApplicationContext app;
  private final String host;
  private final int port;

  private WebServer(ConfigurableApplicationContext app, String host, int port) {
    this.app = app;
    this.host = host;
    this.port = port;
  }

  /**
   * 띄운다(돌아오면 요청을 받는 중).
   *
   * @param port 0 이면 빈 포트
   */
  public static WebServer start(SnapshotContext ctx, String host, int port) {
    return start(ctx, host, port, null);
  }

  /**
   * @param font 결과서 PDF 한글 글꼴({@code a.ttf[,b.ttf]}, D-063). null 이면 환경 변수·기본 위치
   */
  public static WebServer start(SnapshotContext ctx, String host, int port, String font) {
    return start(ctx, host, port, font, null);
  }

  /**
   * @param exceptions 예외 목록 파일(D-078). null 이면 예외 목록 없이. 쓰기 허용 여부는 이것이 정한다(기본 읽기 전용)
   */
  public static WebServer start(
      SnapshotContext ctx, String host, int port, String font, VulnExceptionStore exceptions) {
    return start(ctx, host, port, font, exceptions, Map.of());
  }

  /**
   * @param mounts 경로 → 그대로 붙일 처리기(D-089, 예: {@code /mcp} → MCP Streamable HTTP). {@code /api}·화면보다
   *     먼저 맞는다
   */
  public static WebServer start(
      SnapshotContext ctx,
      String host,
      int port,
      String font,
      VulnExceptionStore exceptions,
      Map<String, RawEndpoint> mounts) {
    return start(ctx, host, port, font, exceptions, new Extras(mounts, WebAuth.OFF));
  }

  /**
   * 덧붙이는 것.
   *
   * @param mounts 경로 → 그대로 붙일 처리기(D-089)
   * @param auth 웹 로그인(FR-76, D-090). {@link WebAuth#OFF} 면 인증 없이(지금까지와 같다)
   * @param revisions 웹에서 브랜치 골라 분석하기(D-130). null 이면 꺼짐(기본)
   * @param launcher 명령어 없이 쓰는 실행 화면(D-139, {@code sysmri ui}). null 이면 꺼짐(기본)
   * @param fixDecisions 에이전트 작업 화면이 판단을 적을 파일(D-152). null 이면 적지 않는다
   */
  public record Extras(
      Map<String, RawEndpoint> mounts,
      WebAuth auth,
      RevisionJobs revisions,
      Launcher launcher,
      java.nio.file.Path fixDecisions) {
    public Extras {
      Objects.requireNonNull(mounts, "mounts");
      Objects.requireNonNull(auth, "auth");
    }

    public Extras(
        Map<String, RawEndpoint> mounts, WebAuth auth, RevisionJobs revisions, Launcher launcher) {
      this(mounts, auth, revisions, launcher, null);
    }

    /** 에이전트 작업 화면의 판단 파일(D-152). null 이면 판단은 읽기 전용(파일 없음). */
    public Extras withFixDecisions(java.nio.file.Path file) {
      return new Extras(mounts, auth, revisions, launcher, file);
    }

    public Extras(Map<String, RawEndpoint> mounts, WebAuth auth) {
      this(mounts, auth, null, null);
    }

    public Extras(Map<String, RawEndpoint> mounts, WebAuth auth, RevisionJobs revisions) {
      this(mounts, auth, revisions, null);
    }
  }

  /** 띄운다 — 붙일 처리기와 웹 로그인까지. */
  public static WebServer start(
      SnapshotContext ctx,
      String host,
      int port,
      String font,
      VulnExceptionStore exceptions,
      Extras extras) {
    Objects.requireNonNull(ctx, "ctx");
    return start(SnapshotSystems.single(ctx), host, port, font, exceptions, extras);
  }

  /** 여러 시스템을 띄운다(D-091): 요청마다 {@code ?system=} 으로 고르고, 없으면 기본 시스템. 시스템이 하나면 지금까지와 같다. */
  public static WebServer start(
      SnapshotSystems systems,
      String host,
      int port,
      String font,
      VulnExceptionStore exceptions,
      Extras extras) {
    Objects.requireNonNull(systems, "systems");
    WebSystems web = new WebSystems(systems);
    Map<String, RawEndpoint> mounts = extras.mounts();
    WebAuth auth = extras.auth();
    AuthState authState = new AuthState(auth, userFile(auth), Clock.systemUTC());
    SpringApplication spring = new SpringApplication(WebApp.class);
    spring.setBannerMode(Banner.Mode.OFF);
    spring.setLogStartupInfo(false);
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("server.address", host);
    props.put("server.port", port);
    props.put("server.error.whitelabel.enabled", false);
    props.put("server.compression.enabled", true);
    props.put("logging.level.root", "WARN");
    props.put("spring.main.lazy-initialization", false);
    props.put("spring.web.resources.cache.period", "1h");
    if (font != null && !font.isBlank()) {
      props.put("sysmri.font", font);
    }
    spring.setDefaultProperties(props);
    spring.addInitializers(
        c -> {
          GenericApplicationContext g = (GenericApplicationContext) c;
          g.registerBean(WebSystems.class, () -> web);
          g.registerBean(ExceptionFiles.class, () -> new ExceptionFiles(exceptions, systems));
          g.registerBean(AuthState.class, () -> authState);
          g.registerBean(
              RevisionController.Access.class,
              () -> new RevisionController.Access(extras.revisions()));
          g.registerBean(
              LaunchController.Access.class, () -> new LaunchController.Access(extras.launcher()));
          g.registerBean(
              AgentWorkController.Access.class,
              () -> new AgentWorkController.Access(extras.fixDecisions()));
          g.registerBean(
              "systemFilter",
              FilterRegistrationBean.class,
              () -> {
                FilterRegistrationBean<SystemFilter> b =
                    new FilterRegistrationBean<>(new SystemFilter(web));
                b.addUrlPatterns("/api/*");
                b.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
                return b;
              });
          if (auth.enabled()) {
            g.registerBean(
                "authFilter",
                FilterRegistrationBean.class,
                () -> {
                  FilterRegistrationBean<AuthFilter> b =
                      new FilterRegistrationBean<>(new AuthFilter(authState));
                  b.addUrlPatterns("/api/*");
                  b.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
                  return b;
                });
          }
          mounts.forEach(
              (path, endpoint) ->
                  g.registerBean(
                      "rawEndpoint" + path.replaceAll("[^A-Za-z0-9]", "_"),
                      ServletRegistrationBean.class,
                      () -> {
                        ServletRegistrationBean<RawEndpointServlet> b =
                            new ServletRegistrationBean<>(new RawEndpointServlet(endpoint), path);
                        b.setName("rawEndpoint" + path);
                        return b;
                      }));
        });
    ConfigurableApplicationContext app = spring.run();
    int actual = ((WebServerApplicationContext) app).getWebServer().getPort();
    return new WebServer(app, host, actual);
  }

  private static UserFile userFile(WebAuth auth) {
    if (auth.users() == null) {
      return null;
    }
    try {
      return new UserFile(auth.users());
    } catch (IOException e) {
      throw new UncheckedIOException("계정 파일을 읽지 못했다: " + e.getMessage(), e);
    }
  }

  /** 실제 포트. */
  public int port() {
    return port;
  }

  /** 브라우저로 열 주소. */
  public String url() {
    String h = host.contains(":") ? "[" + host + "]" : host;
    return "http://" + h + ":" + port + "/";
  }

  /** 멈출 때까지 기다린다(Ctrl+C 로 끝낸다). */
  public void awaitStop() throws InterruptedException {
    Object lock = new Object();
    synchronized (lock) {
      while (app.isActive()) {
        lock.wait(1000);
      }
    }
  }

  @Override
  public void close() {
    app.close();
  }
}
