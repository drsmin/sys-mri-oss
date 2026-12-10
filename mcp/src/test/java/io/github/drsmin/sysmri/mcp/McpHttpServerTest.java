package io.github.drsmin.sysmri.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Streamable HTTP 전송(FR-46, D-088): 세션·알림 202·머리 검사·토큰. 가짜 도구 하나로 본다. */
class McpHttpServerTest {

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String INIT =
      "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}";

  private final PrintStream log =
      new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);

  private final McpServer mcp =
      new McpServer(
          List.of(
              new Tool(
                  "echo",
                  "인자를 그대로",
                  Map.of("type", "object"),
                  a -> Map.of("text", a.string("text", "")))),
          new ResponseBudget(10_000),
          "안내",
          "0.0.1");

  private McpHttpServer server;

  @AfterEach
  void stop() {
    if (server != null) {
      server.close();
    }
  }

  private McpHttpServer start(String token, List<String> origins) throws IOException {
    server =
        McpHttpServer.start(mcp, new McpHttpServer.Options("127.0.0.1", 0, token, origins), log);
    return server;
  }

  private static HttpResponse<String> send(HttpRequest.Builder b) throws Exception {
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private HttpRequest.Builder post(String body, String session) {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(server.url())
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (session != null) {
      b.header(McpHttpServer.SESSION_HEADER, session).header("MCP-Protocol-Version", "2025-06-18");
    }
    return b;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(HttpResponse<String> r) {
    return (Map<String, Object>) Json.parse(r.body());
  }

  @Test
  void initialize_가_세션을_주고_그_세션으로_도구를_부르고_DELETE_로_끝낸다() throws Exception {
    start(null, List.of());
    assertThat(server.url().toString()).startsWith("http://127.0.0.1:").endsWith("/mcp");
    HttpResponse<String> init = send(post(INIT, null));
    assertThat(init.statusCode()).isEqualTo(200);
    assertThat(init.headers().firstValue("Content-Type"))
        .hasValueSatisfying(t -> assertThat(t).startsWith("application/json"));
    String session = init.headers().firstValue(McpHttpServer.SESSION_HEADER).orElseThrow();
    assertThat(session).hasSize(36);
    @SuppressWarnings("unchecked")
    Map<String, Object> result = (Map<String, Object>) json(init).get("result");
    assertThat(result).containsEntry("protocolVersion", "2025-06-18");

    // 알림은 202, 몸통 없음
    HttpResponse<String> note =
        send(post("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", session));
    assertThat(note.statusCode()).isEqualTo(202);
    assertThat(note.body()).isEmpty();

    HttpResponse<String> call =
        send(
            post(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"안녕\"}}}",
                session));
    assertThat(call.statusCode()).isEqualTo(200);
    // stdio 와 같은 처리 — 같은 줄을 McpServer.handle 에 넣은 답과 같다
    assertThat(call.body())
        .isEqualTo(
            mcp.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"안녕\"}}}",
                log));
    assertThat(call.body()).contains("안녕");

    HttpResponse<String> del =
        send(
            HttpRequest.newBuilder(server.url())
                .header(McpHttpServer.SESSION_HEADER, session)
                .DELETE());
    assertThat(del.statusCode()).isEqualTo(204);
    assertThat(
            send(post("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}", session)).statusCode())
        .isEqualTo(404);
    assertThat(server.sessionCount()).isZero();
  }

  @Test
  void 세션_없는_요청_모르는_판_GET_틀린_몸통은_HTTP_오류로_답한다() throws Exception {
    start(null, List.of());
    String ping = "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}";
    assertThat(send(post(ping, null)).statusCode()).isEqualTo(400);
    assertThat(send(post(ping, "nope")).statusCode()).isEqualTo(404);
    String session =
        send(post(INIT, null)).headers().firstValue(McpHttpServer.SESSION_HEADER).orElseThrow();
    assertThat(send(post(ping, session)).statusCode()).isEqualTo(200);
    assertThat(
            send(post(ping, session).setHeader("MCP-Protocol-Version", "1999-01-01")).statusCode())
        .isEqualTo(400);
    HttpResponse<String> get = send(HttpRequest.newBuilder(server.url()).GET());
    assertThat(get.statusCode()).isEqualTo(405);
    assertThat(get.headers().firstValue("Allow")).hasValue("POST, DELETE");
    HttpResponse<String> bad = send(post("{깨진", session));
    assertThat(bad.statusCode()).isEqualTo(400);
    assertThat(json(bad)).containsKey("error");
    assertThat(send(post(ping, session).setHeader("Content-Type", "text/plain")).statusCode())
        .isEqualTo(415);
    assertThat(send(post(ping, session).setHeader("Accept", "text/html")).statusCode())
        .isEqualTo(406);
    URI other = URI.create(server.url().toString().replace("/mcp", "/x"));
    assertThat(send(HttpRequest.newBuilder(other).GET()).statusCode()).isEqualTo(404);
  }

  @Test
  void Origin_은_localhost_와_허용_목록만_받는다() throws Exception {
    start(null, List.of("https://mri.bank.local/"));
    assertThat(send(post(INIT, null).header("Origin", "http://localhost:5173")).statusCode())
        .isEqualTo(200);
    assertThat(send(post(INIT, null).header("Origin", "https://MRI.bank.local")).statusCode())
        .isEqualTo(200);
    assertThat(send(post(INIT, null).header("Origin", "https://evil.example")).statusCode())
        .isEqualTo(403);
    assertThat(server.originAllowed("null")).isFalse();
  }

  @Test
  void 토큰을_주면_Bearer_가_맞아야_하고_루프백_밖은_토큰_없이_못_연다() throws Exception {
    start("s3cret", List.of());
    HttpResponse<String> none = send(post(INIT, null));
    assertThat(none.statusCode()).isEqualTo(401);
    assertThat(none.headers().firstValue("WWW-Authenticate"))
        .hasValueSatisfying(v -> assertThat(v).startsWith("Bearer"));
    assertThat(send(post(INIT, null).header("Authorization", "Bearer wrong")).statusCode())
        .isEqualTo(401);
    assertThat(send(post(INIT, null).header("Authorization", "Bearer s3cret")).statusCode())
        .isEqualTo(200);
    server.close();
    server = null;
    assertThatThrownBy(
            () ->
                McpHttpServer.start(
                    mcp, new McpHttpServer.Options("0.0.0.0", 0, null, List.of()), log))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("토큰");
    assertThat(new McpHttpServer.Options(null, 0, " ", null).local()).isTrue();
  }
}
