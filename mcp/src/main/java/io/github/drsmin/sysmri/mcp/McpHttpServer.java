package io.github.drsmin.sysmri.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Streamable HTTP 전송(FR-46, D-088) — 사내 공유 서버용. 엔드포인트 하나({@code /mcp})에 JSON-RPC 메시지 하나를 POST 하면
 * 요청에는 {@code application/json} 답 하나를, 알림·응답에는 {@code 202} 를 준다. 서버가 먼저 보낼 것이 없어 SSE 흐름은 열지 않는다(GET
 * 은 {@code 405}). 메시지 처리는 stdio 와 같은 {@link McpServer#handle} 이고, 검사·세션은 {@link McpHttpHandler}(웹
 * 서버 {@code /mcp} 와 같은 것, D-089).
 *
 * <p>지키는 것: {@code initialize} 답에 {@code Mcp-Session-Id} 를 주고 그 뒤 요청은 이 값을 요구한다(없으면 400, 모르거나 끝낸 것은
 * 404, DELETE 로 끝낸다). {@code MCP-Protocol-Version} 머리가 모르는 판이면 400. {@code Origin} 머리가 있으면 허용 목록(기본
 * localhost·127.0.0.1·[::1])에 있어야 한다(DNS 리바인딩 방어, 403). 토큰을 주면 {@code Authorization: Bearer} 가 맞아야
 * 한다(401). 도구는 한 번에 하나씩 돈다(스냅샷 문맥의 지연 계산을 나누지 않게).
 */
public final class McpHttpServer implements AutoCloseable {

  /** 기본 묶을 주소. 다른 주소에 묶으려면 토큰을 준다. */
  public static final String DEFAULT_HOST = "127.0.0.1";

  /** 기본 포트. */
  public static final int DEFAULT_PORT = 7400;

  /** 엔드포인트 경로. */
  public static final String PATH = "/mcp";

  /** 세션 머리 이름. */
  public static final String SESSION_HEADER = "Mcp-Session-Id";

  /** 요청 몸통 상한(바이트). */
  static final int MAX_BODY = McpHttpHandler.MAX_BODY;

  /** 살아 있는 세션 상한. */
  static final int MAX_SESSIONS = McpHttpHandler.MAX_SESSIONS;

  /**
   * @param host 묶을 주소
   * @param port 포트(0 이면 빈 포트)
   * @param token Bearer 토큰(null·빈 값이면 인증 없음)
   * @param allowedOrigins 더 허용할 Origin(예: {@code https://mri.bank.local}). localhost 는 늘 허용
   */
  public record Options(String host, int port, String token, List<String> allowedOrigins) {

    public Options {
      host = host == null || host.isBlank() ? DEFAULT_HOST : host.trim();
      token = token == null || token.isBlank() ? null : token.trim();
      allowedOrigins =
          allowedOrigins == null
              ? List.of()
              : allowedOrigins.stream()
                  .map(o -> o.trim().replaceAll("/+$", "").toLowerCase(Locale.ROOT))
                  .filter(o -> !o.isEmpty())
                  .toList();
    }

    /** 루프백에만 묶는가. */
    public boolean local() {
      return McpHttpHandler.LOCAL_HOSTS.contains(host.toLowerCase(Locale.ROOT));
    }
  }

  private final McpHttpHandler handler;
  private final PrintStream log;
  private final HttpServer http;
  private final ExecutorService pool;

  private McpHttpServer(McpHttpHandler handler, Options options, PrintStream log)
      throws IOException {
    this.handler = handler;
    this.log = log;
    this.http = HttpServer.create(new InetSocketAddress(options.host(), options.port()), 0);
    this.pool = Executors.newFixedThreadPool(4);
    http.setExecutor(pool);
    http.createContext(PATH, this::exchange);
    http.createContext("/", this::exchange);
  }

  /**
   * 서버를 띄운다.
   *
   * @throws IllegalArgumentException 루프백이 아닌 주소에 토큰 없이 묶으려 할 때(원문까지 내주는 도구가 있다)
   */
  public static McpHttpServer start(McpServer mcp, Options options, PrintStream log)
      throws IOException {
    McpHttpServer s = new McpHttpServer(new McpHttpHandler(mcp, options, log), options, log);
    s.http.start();
    return s;
  }

  /** 엔드포인트 주소(예: {@code http://127.0.0.1:7400/mcp}). */
  public URI url() {
    String host = handler.options().host();
    host = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
    return URI.create("http://" + host + ":" + http.getAddress().getPort() + PATH);
  }

  /** 닫힐 때까지(또는 끼어들 때까지) 기다린다. */
  public void awaitStop() throws InterruptedException {
    pool.awaitTermination(Long.MAX_VALUE, TimeUnit.DAYS);
  }

  @Override
  public void close() {
    http.stop(0);
    pool.shutdownNow();
  }

  private void exchange(HttpExchange ex) throws IOException {
    try (ex) {
      McpHttpHandler.Reply r;
      if (!ex.getRequestURI().getPath().equals(PATH)) {
        ex.getRequestBody().transferTo(OutputStream.nullOutputStream());
        r = McpHttpHandler.plain(404, "MCP 엔드포인트는 " + PATH + " 하나다");
      } else {
        r =
            handler.handle(
                ex.getRequestMethod(), ex.getRequestHeaders()::getFirst, ex.getRequestBody());
      }
      r.headers().forEach((k, v) -> ex.getResponseHeaders().set(k, v));
      if (r.body() == null) {
        ex.sendResponseHeaders(r.status(), -1);
        return;
      }
      byte[] b = r.body().getBytes(StandardCharsets.UTF_8);
      ex.sendResponseHeaders(r.status(), b.length);
      try (OutputStream os = ex.getResponseBody()) {
        os.write(b);
      }
    } catch (RuntimeException e) {
      log.println("sysmri-mcp http: 처리 실패: " + e);
    }
  }

  /** 세션 수(시험용). */
  int sessionCount() {
    return handler.sessionCount();
  }

  /** Origin 허용 여부(시험용). */
  boolean originAllowed(String origin) {
    return handler.originAllowed(origin);
  }
}
