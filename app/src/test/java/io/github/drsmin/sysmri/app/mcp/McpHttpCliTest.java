package io.github.drsmin.sysmri.app.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.mcp.Json;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** {@code sysmri mcp --http}(FR-46, D-088): 벤치 앱을 HTTP 로 띄워 stdio 와 같은 도구 목록·답을 받는다. */
class McpHttpCliTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  private static HttpResponse<String> post(URI url, String body, String session, String token)
      throws Exception {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (session != null) {
      b.header("Mcp-Session-Id", session);
    }
    if (token != null) {
      b.header("Authorization", "Bearer " + token);
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  @Test
  @SuppressWarnings("unchecked")
  void HTTP_로_띄운_서버가_stdio_와_같은_도구를_준다() throws Exception {
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort();
    }
    CliHarness h = CliHarness.withInput("");
    int[] code = {-1};
    Thread t =
        new Thread(
            () ->
                code[0] =
                    h.run(
                        "mcp",
                        "--src",
                        BENCH.toString(),
                        "--http",
                        "--port",
                        "" + port,
                        "--token",
                        "t0k"));
    t.start();
    URI url = null;
    Pattern p = Pattern.compile("(http://127\\.0\\.0\\.1:\\d+/mcp)");
    for (int i = 0; i < 600 && url == null; i++) {
      Matcher m = p.matcher(h.err());
      if (m.find()) {
        url = URI.create(m.group(1));
      } else {
        Thread.sleep(100);
      }
    }
    assertThat(url).as(h.err()).isNotNull();
    try {
      String init =
          "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}";
      assertThat(post(url, init, null, null).statusCode()).isEqualTo(401);
      HttpResponse<String> r = post(url, init, null, "t0k");
      assertThat(r.statusCode()).isEqualTo(200);
      String session = r.headers().firstValue("Mcp-Session-Id").orElseThrow();
      HttpResponse<String> list =
          post(url, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", session, "t0k");
      Map<String, Object> body = (Map<String, Object>) Json.parse(list.body());
      List<Map<String, Object>> tools =
          (List<Map<String, Object>>) ((Map<String, Object>) body.get("result")).get("tools");
      assertThat(tools).extracting(m -> m.get("name")).contains("trace_flow", "diff_snapshots");
      HttpResponse<String> status =
          post(
              url,
              "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"analysis_status\"}}",
              session,
              "t0k");
      assertThat(status.body()).contains("\"isError\":false").contains("nodesByKind");
    } finally {
      t.interrupt();
      t.join(10_000);
    }
    assertThat(t.isAlive()).isFalse();
    assertThat(code[0]).isZero();
  }

  @Test
  void 루프백_밖에_토큰_없이_묶으면_거절한다() {
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("mcp", "--src", BENCH.toString(), "--http", "--host", "0.0.0.0")).isNotZero();
    assertThat(h.err()).contains("토큰");
  }
}
