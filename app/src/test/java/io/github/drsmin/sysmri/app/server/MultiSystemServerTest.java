package io.github.drsmin.sysmri.app.server;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.web.Passwords;
import io.github.drsmin.sysmri.web.UserFile;
import io.github.drsmin.sysmri.web.WebAuth;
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
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-47(D-091): 한 서버가 시스템 목록 파일의 여러 스냅샷 DB 를 요청마다 골라 연다. 웹·/api 는 {@code ?system=}, MCP 는 도구 인자
 * {@code system} 과 {@code list_systems}. 계정 파일 넷째 칸이 볼 수 있는 시스템을 막는다. 옵션이 없으면 지금과 같다.
 */
class MultiSystemServerTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String PW = "가상-비밀번호-1234";
  private static final String INIT =
      "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}";

  @TempDir Path tmp;

  @Test
  @SuppressWarnings("unchecked")
  void AC47_요청마다_시스템을_고르고_계정이_볼_시스템을_막는다() throws Exception {
    Path systems = twoSystems();
    Path users = tmp.resolve("users.txt");
    String h = Passwords.hash(PW.toCharArray(), 10_000);
    UserFile.upsert(users, new UserFile.User("kim.all", WebAuth.Role.VIEWER, h));
    UserFile.upsert(users, new UserFile.User("lee.loan", WebAuth.Role.VIEWER, h, Set.of("loan")));
    assertThat(Files.readString(users)).contains("lee.loan\tviewer\t").contains("\tloan");

    int port = freePort();
    CliHarness cli = CliHarness.withInput("");
    int[] code = {-1};
    Thread t =
        new Thread(
            () ->
                code[0] =
                    cli.run(
                        "server",
                        "--systems",
                        systems.toString(),
                        "--users",
                        users.toString(),
                        "--port",
                        "" + port,
                        "--token",
                        "t0k"));
    t.start();
    URI web = waitFor(cli, Pattern.compile("웹 (http://127\\.0\\.0\\.1:\\d+/)"));
    assertThat(web).as(cli.err()).isNotNull();
    assertThat(cli.err()).contains("시스템 2개 [deposit, loan]").contains("deposit@s1");
    try {
      // 로그인 전에는 시스템 목록도 401
      assertThat(get(web, "api/systems", null).statusCode()).isEqualTo(401);

      String kim = login(web, "kim.all");
      Map<String, Object> list = json(get(web, "api/systems", kim));
      assertThat(list.get("default")).isEqualTo("deposit");
      List<Map<String, Object>> rows = (List<Map<String, Object>>) list.get("systems");
      assertThat(rows).extracting(r -> r.get("id")).containsExactly("deposit", "loan");
      assertThat(rows.get(0)).containsEntry("label", "수신 계").containsEntry("opened", true);
      assertThat(rows.get(1)).containsEntry("opened", false);

      // 시스템을 말하지 않으면 기본, ?system= 이면 그 시스템(처음 물을 때 연다)
      assertThat(json(get(web, "api/status", kim))).containsEntry("system", "deposit");
      Map<String, Object> loan = json(get(web, "api/status?system=loan", kim));
      assertThat(loan).containsEntry("system", "loan").containsEntry("sourceAvailable", true);
      assertThat(json(get(web, "api/systems", kim)).toString()).doesNotContain("opened=false");
      HttpResponse<String> nope = get(web, "api/status?system=nope", kim);
      assertThat(nope.statusCode()).isEqualTo(404);
      assertThat(nope.body()).contains("모르는 시스템").contains("loan");
      assertThat(get(web, "api/mri-report?format=html&system=loan", kim).statusCode())
          .isEqualTo(200);

      // loan 만 보는 사람: 목록은 loan 하나, 기본도 loan, deposit 은 403
      String lee = login(web, "lee.loan");
      Map<String, Object> leeList = json(get(web, "api/systems", lee));
      assertThat(leeList.get("default")).isEqualTo("loan");
      assertThat((List<Map<String, Object>>) leeList.get("systems"))
          .extracting(r -> r.get("id"))
          .containsExactly("loan");
      assertThat(json(get(web, "api/status", lee))).containsEntry("system", "loan");
      HttpResponse<String> denied = get(web, "api/status?system=deposit", lee);
      assertThat(denied.statusCode()).isEqualTo(403);
      assertThat(denied.body()).contains("deposit").contains("권한");

      mcpChecks(web.resolve("mcp"));
    } finally {
      t.interrupt();
      t.join(20_000);
    }
    assertThat(t.isAlive()).isFalse();
    assertThat(code[0]).isZero();
  }

  /** MCP: 도구마다 system 인자, list_systems, 답 맨 앞에 system. */
  private static void mcpChecks(URI mcp) throws Exception {
    HttpResponse<String> init = post(mcp, INIT, null);
    assertThat(init.statusCode()).as(init.body()).isEqualTo(200);
    assertThat(init.body()).contains("list_systems");
    String session = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
    String tools = post(mcp, rpc(2, "tools/list", "{}"), session).body();
    assertThat(tools).contains("\"list_systems\"").contains("\"enum\":[\"deposit\",\"loan\"]");
    assertThat(call(mcp, session, "list_systems", "{}"))
        .contains("\\\"default\\\":\\\"deposit\\\"");
    assertThat(call(mcp, session, "find_nodes", "{\"kind\":\"TABLE\",\"system\":\"loan\"}"))
        .contains("\"isError\":false")
        .contains("\\\"system\\\":\\\"loan\\\"");
    assertThat(call(mcp, session, "find_nodes", "{\"kind\":\"TABLE\"}"))
        .contains("\\\"system\\\":\\\"deposit\\\"");
    assertThat(call(mcp, session, "find_nodes", "{\"kind\":\"TABLE\",\"system\":\"nope\"}"))
        .contains("\"isError\":true")
        .contains("모르는 시스템");
  }

  @Test
  void 시스템_목록_파일이_틀리면_띄우지_않는다() throws Exception {
    Path systems = tmp.resolve("systems.txt");
    Files.writeString(systems, "# format = sysmri-systems/1\nloan  missing.db\n");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("server", "--systems", systems.toString())).isNotZero();
    assertThat(h.err()).contains("systems.txt:2").contains("스냅샷 파일이 없다");
    Files.writeString(systems, "# format = sysmri-systems/1\nloan  x.db  colour=red\n");
    Files.writeString(tmp.resolve("x.db"), "");
    CliHarness h2 = CliHarness.withInput("");
    assertThat(h2.run("serve", "--web", "--systems", systems.toString())).isNotZero();
    assertThat(h2.err()).contains("모르는 칸 colour=red");
  }

  @Test
  void 계정_파일_넷째_칸은_볼_시스템이다() throws Exception {
    Path f = tmp.resolve("u.txt");
    String h = Passwords.hash(PW.toCharArray(), 10_000);
    Files.writeString(
        f,
        "# format = sysmri-users/1\na viewer " + h + "\nb editor - loan,deposit\nc viewer - *\n",
        StandardCharsets.UTF_8);
    UserFile u = new UserFile(f);
    assertThat(u.find("a").systems()).isNull();
    assertThat(u.find("b").systems()).containsExactlyInAnyOrder("loan", "deposit");
    assertThat(u.find("b").sees("card")).isFalse();
    assertThat(u.find("c").sees("card")).isTrue();
    Files.writeString(f, "# format = sysmri-users/1\nd viewer - loan,,!x\n");
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> new UserFile(f))
        .hasMessageContaining("u.txt:2")
        .hasMessageContaining("!x");
  }

  /** deposit·loan 두 시스템 DB 와 목록 파일. */
  private Path twoSystems() throws Exception {
    analyze("deposit", tmp.resolve("dep/deposit.db"));
    analyze("loan", tmp.resolve("loan/loan.db"));
    Path systems = tmp.resolve("systems.txt");
    Files.writeString(
        systems,
        "# format = sysmri-systems/1\n"
            + "deposit  dep/deposit.db  name=수신_계\n"
            + "loan     loan/loan.db    snapshot=s1  root="
            + BENCH.toAbsolutePath()
            + "\n",
        StandardCharsets.UTF_8);
    return systems;
  }

  private void analyze(String system, Path db) throws Exception {
    Files.createDirectories(db.getParent());
    CliHarness a = CliHarness.withInput("");
    assertThat(
            a.run(
                "analyze",
                BENCH.toString(),
                "--out",
                db.toString(),
                "--system",
                system,
                "--snapshot",
                "s1"))
        .as(a.err())
        .isZero();
  }

  private static String rpc(int id, String method, String params) {
    return "{\"jsonrpc\":\"2.0\",\"id\":"
        + id
        + ",\"method\":\""
        + method
        + "\",\"params\":"
        + params
        + "}";
  }

  private static String call(URI mcp, String session, String tool, String args) throws Exception {
    return post(
            mcp,
            rpc(3, "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + args + "}"),
            session)
        .body();
  }

  private static HttpResponse<String> post(URI url, String body, String session) throws Exception {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("Authorization", "Bearer t0k")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (session != null) {
      b.header("Mcp-Session-Id", session);
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private static HttpResponse<String> get(URI web, String path, String cookie) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(web.resolve(path)).GET();
    if (cookie != null) {
      b.header("Cookie", cookie);
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private static String login(URI web, String id) throws Exception {
    HttpResponse<String> r =
        HTTP.send(
            HttpRequest.newBuilder(web.resolve("api/login"))
                .header("Content-Type", "application/json")
                .header("X-Sysmri-Write", "1")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        Json.write(Map.of("id", id, "password", PW)), StandardCharsets.UTF_8))
                .build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    String set = r.headers().firstValue("Set-Cookie").orElseThrow();
    return set.substring(0, set.indexOf(';'));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(HttpResponse<String> r) {
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return (Map<String, Object>) Json.parse(r.body());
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
}
