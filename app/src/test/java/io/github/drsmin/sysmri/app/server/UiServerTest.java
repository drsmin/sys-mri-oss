package io.github.drsmin.sysmri.app.server;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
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
 * AC-68(D-139): 명령어 없이 쓰는 실행 화면. {@code sysmri ui} 는 시스템 없이 뜨고(다른 /api 는 409 로 실행 화면을 가리킨다), 화면이 고른
 * 폴더· 옵션으로 분석·결과서·소견 파일을 차례로 만들고, 끝나면 그 시스템을 웹 화면에 올린다. 같은 시스템을 다시 띄우면 작업 폴더에서 그대로 열린다.
 */
class UiServerTest {

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @TempDir Path tmp;

  @Test
  @SuppressWarnings("unchecked")
  void AC68_폴더를_골라_분석하고_결과를_저장하고_웹에서_연다() throws Exception {
    Path src = source();
    Path ws = tmp.resolve("work");
    int port = freePort();
    CliHarness cli = CliHarness.withInput("");
    Thread t = start(cli, ws, port);
    URI web = waitFor(cli, Pattern.compile("sysmri ui: (http://127\\.0\\.0\\.1:\\d+/)"));
    assertThat(web).as(cli.err()).isNotNull();
    try {
      // 아직 분석한 것이 없다: 다른 /api 는 409, 실행 화면 상태는 켜져 있다
      assertThat(get(web, "api/status").statusCode()).isEqualTo(409);
      assertThat(json(get(web, "api/systems")).get("systems")).isEqualTo(List.of());
      Map<String, Object> st = json(get(web, "api/launch/state"));
      assertThat(st).containsEntry("enabled", true).containsEntry("workspace", ws.toString());

      // 폴더 고르기: 소스 폴더의 하위 폴더·파일
      Map<String, Object> b = json(get(web, "api/launch/browse?path=" + enc(src.toString())));
      assertThat(b.get("entries").toString()).contains("name=src", "kind=dir");

      String body =
          "{\"src\":"
              + Json.write(src.toString())
              + ",\"system\":\"bank\",\"name\":\"가상 은행\",\"git\":false,"
              + "\"formats\":[\"md\"],\"sets\":[\"sast\",\"vulns\"]}";
      // 같은 출처 머리 없이 맡기면 거절, 없는 폴더는 400
      assertThat(post(web, "api/launch/runs", body, false).statusCode()).isEqualTo(403);
      assertThat(post(web, "api/launch/runs", "{\"src\":\"/no/such\"}", true).statusCode())
          .isEqualTo(400);

      HttpResponse<String> ok = post(web, "api/launch/runs", body, true);
      assertThat(ok.statusCode()).as(ok.body()).isEqualTo(202);
      Map<String, Object> job = (Map<String, Object>) Json.parse(ok.body());
      List<Map<String, Object>> steps = (List<Map<String, Object>>) job.get("steps");
      assertThat(steps)
          .extracting(s -> s.get("key"))
          .containsExactly("analyze", "report-md", "sast", "vulns");
      assertThat((String) steps.get(0).get("command"))
          .startsWith("sysmri analyze ")
          .contains("--system bank");
      Map<String, Object> done = waitJob(web, (String) job.get("id"));
      assertThat(done.get("state")).as(done.toString()).isIn("done", "warned");
      assertThat(done.get("files").toString()).contains("mri-report.md", "sast.xlsx", "vulns.txt");

      // 웹 화면에 올라왔다
      assertThat(json(get(web, "api/systems")).get("systems").toString())
          .contains("id=bank", "label=가상 은행");
      assertThat(json(get(web, "api/status?system=bank"))).containsEntry("system", "bank");
      assertThat(get(web, "api/search?text=AccountService").body()).contains("AccountService");

      // 결과 파일 내려받기(폴더 밖은 막는다)
      HttpResponse<String> md =
          get(web, "api/launch/file?system=bank&name=" + enc("mri-report.md"));
      assertThat(md.statusCode()).isEqualTo(200);
      assertThat(md.body()).contains("AccountService");
      assertThat(get(web, "api/launch/file?system=bank&name=" + enc("../bank.db")).statusCode())
          .isEqualTo(404);
      Map<String, Object> st2 = json(get(web, "api/launch/state"));
      assertThat(st2.get("recent").toString()).contains(src.toString());
      assertThat(st2.get("last").toString()).contains("formats=[md]");
    } finally {
      stop(t);
    }
    assertThat(ws.resolve("bank/bank.db")).exists();
    assertThat(ws.resolve("bank/run.json")).exists();

    // 다시 띄우면 작업 폴더의 시스템이 바로 열린다
    CliHarness again = CliHarness.withInput("");
    Thread t2 = start(again, ws, port);
    URI web2 = waitFor(again, Pattern.compile("sysmri ui: (http://127\\.0\\.0\\.1:\\d+/)"));
    assertThat(web2).as(again.err()).isNotNull();
    try {
      assertThat(again.err()).contains("분석해 둔 시스템 [bank]");
      assertThat(json(get(web2, "api/status"))).containsEntry("system", "bank");
    } finally {
      stop(t2);
    }
  }

  @Test
  void 실행_화면은_루프백에만_묶는다() {
    CliHarness cli = CliHarness.withInput("");
    assertThat(cli.run("ui", "--host", "0.0.0.0", "--workspace", tmp.toString())).isEqualTo(2);
    assertThat(cli.err()).contains("이 컴퓨터에서만");
  }

  private static Thread start(CliHarness cli, Path ws, int port) {
    Thread t = new Thread(() -> cli.run("ui", "--workspace", ws.toString(), "--port", "" + port));
    t.start();
    return t;
  }

  private static void stop(Thread t) throws InterruptedException {
    t.interrupt();
    t.join(20_000);
    assertThat(t.isAlive()).isFalse();
  }

  private Path source() throws IOException {
    Path pkg = Files.createDirectories(tmp.resolve("bank-core/src/bank"));
    Files.writeString(
        pkg.resolve("AccountService.java"),
        "package bank;\n\npublic class AccountService {\n  public int balance() { return 1; }\n}\n");
    return tmp.resolve("bank-core");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> waitJob(URI web, String id) throws Exception {
    for (int i = 0; i < 1200; i++) {
      Map<String, Object> j = json(get(web, "api/launch/runs/" + id));
      if (Boolean.TRUE.equals(j.get("finished"))) {
        return j;
      }
      Thread.sleep(100);
    }
    throw new AssertionError("작업이 끝나지 않았다: " + json(get(web, "api/launch/runs/" + id)));
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }

  private static HttpResponse<String> get(URI web, String path) throws Exception {
    return HTTP.send(
        HttpRequest.newBuilder(web.resolve(path)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static HttpResponse<String> post(URI web, String path, String body, boolean writeHeader)
      throws Exception {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(web.resolve(path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (writeHeader) {
      b.header("X-Sysmri-Write", "1");
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(HttpResponse<String> r) {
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
