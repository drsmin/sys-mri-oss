package io.github.drsmin.sysmri.app.server;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.mcp.Json;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code sysmri server}(FR-73, D-089): 웹 화면·/api 와 MCP Streamable HTTP 를 한 포트로 띄우고, 비교에 올린 스냅샷 그래프를
 * 웹과 MCP 가 LRU 하나로 나눠 쓴다.
 */
class ServerCliTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String INIT =
      "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}";

  @TempDir Path tmp;

  private static HttpResponse<String> post(
      URI url, String body, String session, String token, String origin) throws Exception {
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
    if (origin != null) {
      b.header("Origin", origin);
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private static HttpResponse<String> get(URI url) throws Exception {
    return HTTP.send(
        HttpRequest.newBuilder(url).GET().build(),
        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> cache(URI web) throws Exception {
    Map<String, Object> st =
        (Map<String, Object>) Json.parse(get(web.resolve("api/status")).body());
    assertThat(st.get("snapshot")).isEqualTo("s2");
    return (Map<String, Object>) st.get("cache");
  }

  private static int freePort() throws Exception {
    try (ServerSocket s = new ServerSocket(0)) {
      return s.getLocalPort();
    }
  }

  private static URI waitFor(CliHarness h, Pattern p) throws InterruptedException {
    for (int i = 0; i < 900; i++) {
      Matcher m = p.matcher(h.err());
      if (m.find()) {
        return URI.create(m.group(1));
      }
      Thread.sleep(100);
    }
    return null;
  }

  @Test
  @SuppressWarnings("unchecked")
  void 웹과_MCP_가_한_포트에서_같은_스냅샷_캐시를_쓴다() throws Exception {
    Path db = twoSnapshots();
    int port = freePort();
    CliHarness h = CliHarness.withInput("");
    int[] code = {-1};
    Thread t =
        new Thread(
            () ->
                code[0] =
                    h.run(
                        "server",
                        "--db",
                        db.toString(),
                        "--snapshot",
                        "s2",
                        "--port",
                        "" + port,
                        "--token",
                        "t0k",
                        "--cache",
                        "2"));
    t.start();
    URI web = waitFor(h, Pattern.compile("웹 (http://127\\.0\\.0\\.1:\\d+/)"));
    assertThat(web).as(h.err()).isNotNull();
    assertThat(h.err()).contains(web + "mcp").contains("Bearer 토큰 필요").contains("스냅샷 캐시 2");
    URI mcp = web.resolve("mcp");
    try {
      // 웹 화면과 /api 는 그대로
      assertThat(get(web).statusCode()).isEqualTo(200);
      assertThat(cache(web)).containsEntry("capacity", 2L).containsEntry("loads", 0L);

      // 웹 비교 화면이 s1 을 올린다
      HttpResponse<String> diff = get(web.resolve("api/snapshot-diff?base=s1"));
      assertThat(diff.statusCode()).isEqualTo(200);
      assertThat(diff.body()).contains("\"base\":\"s1\"").contains("\"same\":true");

      // 같은 포트의 /mcp: 토큰·Origin·세션 검사는 mcp --http 와 같다
      assertThat(post(mcp, INIT, null, null, null).statusCode()).isEqualTo(401);
      assertThat(post(mcp, INIT, null, "t0k", "http://evil.example").statusCode()).isEqualTo(403);
      assertThat(get(mcp).statusCode()).isIn(401, 405);
      HttpResponse<String> init = post(mcp, INIT, null, "t0k", "http://localhost:" + port);
      assertThat(init.statusCode()).as(init.body()).isEqualTo(200);
      String session = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
      assertThat(
              post(
                      mcp,
                      "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}",
                      null,
                      "t0k",
                      null)
                  .statusCode())
          .isEqualTo(400);
      HttpResponse<String> call =
          post(
              mcp,
              "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"diff_snapshots\",\"arguments\":{\"base\":\"s1\"}}}",
              session,
              "t0k",
              null);
      assertThat(call.body()).contains("\"isError\":false").contains("s1");

      // MCP 는 웹이 올린 s1 을 캐시에서 받았다
      assertThat(cache(web))
          .containsEntry("loads", 1L)
          .containsEntry("hits", 1L)
          .containsEntry("held", List.of("s1"));
    } finally {
      t.interrupt();
      t.join(20_000);
    }
    assertThat(t.isAlive()).isFalse();
    assertThat(code[0]).isZero();
  }

  /** 벤치 앱을 같은 db 에 s1·s2 로 두 번 저장한다. */
  private Path twoSnapshots() {
    Path db = tmp.resolve("bench.db");
    for (String snap : List.of("s1", "s2")) {
      CliHarness a = CliHarness.withInput("");
      assertThat(a.run("analyze", BENCH.toString(), "--out", db.toString(), "--snapshot", snap))
          .as(a.err())
          .isZero();
    }
    assertThat(Files.exists(db)).isTrue();
    return db;
  }

  @Test
  void 루프백_밖에_토큰_없이_묶으면_거절한다() {
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("server", "--src", BENCH.toString(), "--host", "0.0.0.0")).isNotZero();
    assertThat(h.err()).contains("토큰");
  }
}
