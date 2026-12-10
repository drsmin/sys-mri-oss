package io.github.drsmin.sysmri.app.vuln;

import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.get;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.core.vuln.VulnExceptionStore;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.web.WebServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-43(D-078): 웹 취약점 탭에서 예외를 고친다 — 기본 읽기 전용, --vuln-exceptions-writable 일 때만 쓰고, 다른 출처·그사이 바뀐 파일은
 * 거절하며, 고친 즉시 판정(/api/vulns)이 바뀌고 파일 옆 이력에 남는다. 손으로 고친 파일도 다음 요청에 반영된다.
 */
class VulnExceptionWebTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path SAMPLE = BENCH.resolve("vuln-sample/sysmri-vuln-sample.tsv");
  private static final Path EXC = BENCH.resolve("vuln-sample/sysmri-vuln-exceptions-sample.tsv");
  private static final LocalDate DATE = LocalDate.parse("2026-11-28");

  private interface Body {
    void run(WebServer server) throws Exception;
  }

  private static void serve(Path exc, boolean writable, Body body) throws Exception {
    Path db = Files.createTempFile("sysmri-vulnweb-", ".db");
    try (GraphStore store = GraphStores.open("sqlite:" + db)) {
      SnapshotRef ref = new SnapshotRef("bench", "t1");
      store.save(ref, CliHarness.benchmarkGraph());
      ClassLoader cl = VulnExceptionWebTest.class.getClassLoader();
      VulnExceptionStore ex =
          new VulnExceptionStore(List.of(exc), DATE, writable, Clock.systemDefaultZone());
      EolTable eol =
          EolTable.load(cl, List.of())
              .withVulns(VulnBundle.load(SAMPLE))
              .withExceptions(ex.exceptions());
      SnapshotContext ctx =
          new SnapshotContext(
              store,
              ref,
              store.load(ref).orElseThrow(),
              BENCH,
              PatternRules.load(cl, List.of()),
              eol);
      try (WebServer server = WebServer.start(ctx, WebServer.DEFAULT_HOST, 0, null, ex)) {
        body.run(server);
      }
    } finally {
      Files.deleteIfExists(db);
    }
  }

  private static HttpResponse<String> post(
      WebServer s, Map<String, Object> body, boolean header, String origin) throws Exception {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create(s.url() + "api/vuln-exceptions"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8));
    if (header) {
      b.header("X-Sysmri-Write", "1");
    }
    if (origin != null) {
      b.header("Origin", origin);
    }
    return HttpClient.newHttpClient()
        .send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> list(WebServer s) throws Exception {
    return (Map<String, Object>) Json.parse(get(s, "api/vuln-exceptions"));
  }

  @SuppressWarnings("unchecked")
  private static String version(Map<String, Object> list) {
    return (String) ((List<Map<String, Object>>) list.get("files")).get(0).get("version");
  }

  private static Map<String, Object> change(String action, String file, int line, String version) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("action", action);
    m.put("file", file);
    m.put("line", line);
    m.put("version", version);
    m.put("id", "CVE-2020-11022");
    m.put("target", "npm:jquery");
    m.put("expires", "2027-02-28");
    m.put("approver", "정보보호팀 가상승인자");
    m.put("reason", "재검토 완료(가상 검토서 SEC-2026-044)");
    m.put("by", "가상 담당자");
    return m;
  }

  @Test
  @SuppressWarnings("unchecked")
  void AC43_기본은_읽기_전용이다(@TempDir Path dir) throws Exception {
    Path f = dir.resolve("bank.tsv");
    Files.copy(EXC, f);
    serve(
        f,
        false,
        s -> {
          Map<String, Object> l = list(s);
          assertThat(l.get("writable")).isEqualTo(false);
          assertThat((String) l.get("hint")).contains("--vuln-exceptions-writable");
          List<Map<String, Object>> rows = (List<Map<String, Object>>) l.get("entries");
          assertThat(rows).extracting(r -> r.get("line")).containsExactly(4L, 5L, 6L);
          assertThat(rows).extracting(r -> r.get("hits")).containsExactly(2L, 2L, 0L);
          HttpResponse<String> r =
              post(s, change("extend", f.toString(), 5, version(l)), true, null);
          assertThat(r.statusCode()).isEqualTo(403);
          assertThat(r.body()).contains("읽기 전용");
        });
    assertThat(Files.readString(f)).isEqualTo(Files.readString(EXC));
  }

  @Test
  @SuppressWarnings("unchecked")
  void AC43_만료된_예외를_연장하면_파일과_판정과_이력이_함께_바뀐다(@TempDir Path dir) throws Exception {
    Path f = dir.resolve("bank.tsv");
    Files.copy(EXC, f);
    String original = Files.readString(f);
    serve(
        f,
        true,
        s -> {
          Map<String, Object> before = (Map<String, Object>) Json.parse(get(s, "api/vulns"));
          assertThat(before.get("total")).isEqualTo(3L);
          Map<String, Object> l = list(s);
          String v = version(l);
          // 머리 없는 요청·다른 출처는 거절(다른 사이트가 몰래 보내는 쓰기)
          assertThat(post(s, change("extend", f.toString(), 5, v), false, null).statusCode())
              .isEqualTo(403);
          assertThat(
                  post(s, change("extend", f.toString(), 5, v), true, "http://evil.example")
                      .statusCode())
              .isEqualTo(403);
          // 승인자 빠지면 400
          Map<String, Object> noApprover = change("extend", f.toString(), 5, v);
          noApprover.put("approver", "");
          HttpResponse<String> bad = post(s, noApprover, true, null);
          assertThat(bad.statusCode()).isEqualTo(400);
          assertThat(bad.body()).contains("승인자");

          HttpResponse<String> ok =
              post(s, change("extend", f.toString(), 5, v), true, s.url().replaceAll("/$", ""));
          assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
          // 고친 줄 말고는 그대로(주석·순서)
          assertThat(Files.readString(f))
              .isEqualTo(
                  original.replace(
                      "CVE-2020-11022\tnpm:jquery\t2026-10-31\t정보보호팀 가상승인자\t입력값 HTML 삽입 없음 — 분기 재검토 대상",
                      "CVE-2020-11022\tnpm:jquery\t2027-02-28\t정보보호팀 가상승인자\t재검토 완료(가상 검토서 SEC-2026-044)"));
          Map<String, Object> after = (Map<String, Object>) Json.parse(get(s, "api/vulns"));
          assertThat(after.get("total")).isEqualTo(1L);
          assertThat(after.get("exceptedTotal")).isEqualTo(4L);
          Map<String, Object> l2 = list(s);
          List<Map<String, Object>> h = (List<Map<String, Object>>) l2.get("history");
          assertThat(h).hasSize(1);
          assertThat(h.get(0).get("by")).isEqualTo("가상 담당자");
          assertThat(h.get(0).get("action")).isEqualTo("extend");
          assertThat(h.get(0).get("location")).isEqualTo(f + ":5");
          // 본 판이 낡았으면 409
          HttpResponse<String> stale = post(s, change("delete", f.toString(), 6, v), true, null);
          assertThat(stale.statusCode()).isEqualTo(409);
          assertThat(stale.body()).contains("\"conflict\":true");
          // 손으로 고친 파일도 다음 요청에 반영된다
          Files.writeString(f, Files.readString(f).replace("2027-03-31", "2026-11-01"));
          Map<String, Object> hand = (Map<String, Object>) Json.parse(get(s, "api/vulns"));
          assertThat(hand.get("total")).isEqualTo(3L);
        });
    assertThat(Files.exists(VulnExceptionStore.historyOf(f))).isTrue();
  }

  @Test
  void 예외_목록_없이_띄우면_만드는_법만_준다() throws Exception {
    Path db = Files.createTempFile("sysmri-vulnweb-", ".db");
    try (GraphStore store = GraphStores.open("sqlite:" + db)) {
      SnapshotRef ref = new SnapshotRef("bench", "t1");
      store.save(ref, CliHarness.benchmarkGraph());
      SnapshotContext ctx = new SnapshotContext(store, ref, store.load(ref).orElseThrow(), BENCH);
      try (WebServer s = WebServer.start(ctx, WebServer.DEFAULT_HOST, 0)) {
        assertThat(get(s, "api/vuln-exceptions"))
            .contains("\"configured\":false")
            .contains(VulnExceptions.FORMAT);
      }
    } finally {
      Files.deleteIfExists(db);
    }
  }
}
