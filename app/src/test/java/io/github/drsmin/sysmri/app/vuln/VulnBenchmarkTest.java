package io.github.drsmin.sysmri.app.vuln;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.StackVuln;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.vuln.OsvImport;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.web.WebServer;
import java.io.IOException;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-36(D-066): 오프라인 취약점 번들 — 샘플 OSV 입력으로 만든 번들을 벤치 앱에 맞춰 정답셋({@code expected/vulns.tsv})과 견주고,
 * CLI·MCP·웹·결과서가 같은 결과와 데이터 기준일을 내는지 본다.
 */
class VulnBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path SAMPLE = BENCH.resolve("vuln-sample/sysmri-vuln-sample.tsv");
  private static final Path OSV = BENCH.resolve("vuln-sample/osv");

  private static VulnBundle bundle;
  private static TechStack stack;

  @BeforeAll
  static void load() throws IOException {
    bundle = VulnBundle.load(SAMPLE);
    stack =
        TechStack.of(
            CliHarness.benchmarkGraph(),
            EolTable.load(VulnBenchmarkTest.class.getClassLoader(), List.of()).withVulns(bundle));
  }

  @Test
  void 리포의_샘플_번들은_샘플_OSV_로_다시_만든_것과_같다() throws IOException {
    VulnBundle fresh =
        new OsvImport(OsvImport.DEFAULT_ECOSYSTEMS, Set.of()).add(OSV).bundle("2026-11-28");
    assertThat(fresh.write()).isEqualTo(Files.readString(SAMPLE, StandardCharsets.UTF_8));
    assertThat(bundle.asOf()).isEqualTo("2026-11-20");
  }

  @Test
  void AC36_정답셋의_취약점이_모두_나오고_오탐은_없다() throws IOException {
    List<String[]> rows =
        Files.readAllLines(BENCH.resolve("expected/vulns.tsv")).stream()
            .filter(l -> !l.startsWith("#") && !l.startsWith("expect\t") && !l.isBlank())
            .map(l -> l.split("\t"))
            .toList();
    List<String> got =
        stack.vulnerabilities().stream()
            .map(
                v ->
                    String.join(
                        "\t",
                        v.match().advisory().primaryId(),
                        v.match().coord(),
                        v.match().version(),
                        v.match().advisory().severity(),
                        v.match().fixed(),
                        v.location()))
            .toList();
    List<String> yes =
        rows.stream()
            .filter(r -> r[0].equals("yes"))
            .map(r -> String.join("\t", List.of(r).subList(1, 7)))
            .toList();
    assertThat(got).containsExactlyInAnyOrderElementsOf(yes);
    List<String> noIds = rows.stream().filter(r -> r[0].equals("no")).map(r -> r[1]).toList();
    assertThat(stack.vulnerabilities())
        .extracting(v -> v.match().advisory().primaryId())
        .doesNotContainAnyElementsOf(noIds);
    assertThat(stack.vulnerabilities()).allMatch(v -> v.match().exact());
    // 심각도 높은 것부터, 스택 판정에도 버전마다 한 줄 요약(데이터 기준일 포함)이 붙는다
    assertThat(stack.vulnerabilities().get(0).match().advisory().severity()).isEqualTo("CRITICAL");
    assertThat(stack.find("LIBRARY", "Jackson Databind").orElseThrow().eol())
        .anyMatch(
            e ->
                e.note().startsWith("알려진 취약점 1건(최고 CRITICAL) CVE-2017-7525")
                    && e.note().contains("기준일 2026-11-20"));
  }

  @Test
  void 시스템_패키지만_담은_번들은_작고_결과는_같다(@TempDir Path dir) throws IOException {
    Path out = dir.resolve("only.tsv.gz");
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "vuln-bundle",
                "--osv",
                OSV.toString(),
                "--out",
                out.toString(),
                "--built",
                "2026-11-28",
                "--src",
                BENCH.toString()))
        .as(h.err())
        .isZero();
    assertThat(h.out()).contains("철회 1건 뺌").contains("데이터 기준일").contains("시스템 패키지");
    VulnBundle only = VulnBundle.load(out);
    assertThat(only.advisories())
        .extracting(a -> a.pkg())
        .doesNotContain("org.apache.logging.log4j:log4j-core", "org.springframework:spring-web");
    TechStack s =
        TechStack.of(
            CliHarness.benchmarkGraph(),
            EolTable.load(getClass().getClassLoader(), List.of()).withVulns(only));
    assertThat(s.vulnerabilities())
        .extracting(StackVuln::location)
        .containsExactlyElementsOf(
            stack.vulnerabilities().stream().map(StackVuln::location).toList());
  }

  @Test
  void CLI_vulns_는_심각도와_검색어로_거른다() {
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "vulns",
                "--src",
                BENCH.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--severity",
                "HIGH"))
        .as(h.err())
        .isZero();
    assertThat(h.out())
        .contains("알려진 취약점 1건 · 데이터 기준일 2026-11-20")
        .contains("CVE-2017-7525")
        .contains("2.6.7.1 이상")
        .doesNotContain("jquery");
    CliHarness j = CliHarness.withInput("");
    assertThat(
            j.run(
                "vulns",
                "--src",
                BENCH.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--q",
                "jquery",
                "--json"))
        .isZero();
    @SuppressWarnings("unchecked")
    Map<String, Object> m = (Map<String, Object>) Json.parse(j.out().strip());
    assertThat(m.get("total")).isEqualTo(4L);
    assertThat(m.get("modules")).isEqualTo(List.of("bank-channel"));
    CliHarness none = CliHarness.withInput("");
    assertThat(none.run("vulns", "--src", BENCH.toString())).isEqualTo(2);
    assertThat(none.err()).contains("sysmri vuln-bundle");
  }

  @Test
  void MCP_vulnerabilities_는_시스템과_번들_범위로_답한다() {
    String in =
        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\","
            + "\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"0\"}}}\n"
            + call(2, Map.of())
            + call(3, Map.of("scope", "bundle", "query", "CVE-2021-44228"))
            + call(4, Map.of("scope", "bundle", "query", "jquery"));
    CliHarness h = CliHarness.withInput(in);
    assertThat(h.run("mcp", "--src", BENCH.toString(), "--vuln", SAMPLE.toString())).isZero();
    Map<Long, Map<String, Object>> r = replies(h.out());
    Map<String, Object> sys = body(r.get(2L));
    assertThat(sys.get("asOf")).isEqualTo("2026-11-20");
    assertThat(sys.get("total")).isEqualTo(5L);
    assertThat(sys.get("bySeverity")).isEqualTo(Map.of("CRITICAL", 1L, "MEDIUM", 2L));
    Map<String, Object> log4j = body(r.get(3L));
    assertThat(item(log4j, 0).get("affectsSystem")).isEqualTo(false);
    Map<String, Object> jq = body(r.get(4L));
    assertThat(jq.get("total")).isEqualTo(2L);
    assertThat(item(jq, 0).get("affectsSystem")).isEqualTo(true);
    assertThat((List<?>) item(jq, 0).get("systemHits")).hasSize(2);
  }

  @Test
  void 웹_api_vulns_는_MCP_와_같은_답이고_번들이_없으면_만드는_법을_준다() throws Exception {
    Path db = Files.createTempFile("sysmri-vuln-", ".db");
    try (GraphStore store = GraphStores.open("sqlite:" + db)) {
      SnapshotRef ref = new SnapshotRef("bench", "t1");
      CodeGraph g = CliHarness.benchmarkGraph();
      store.save(ref, g);
      ClassLoader cl = getClass().getClassLoader();
      EolTable eol = EolTable.load(cl, List.of());
      for (boolean withBundle : List.of(true, false)) {
        SnapshotContext ctx =
            new SnapshotContext(
                store,
                ref,
                store.load(ref).orElseThrow(),
                BENCH,
                PatternRules.load(cl, List.of()),
                withBundle ? eol.withVulns(bundle) : eol);
        try (WebServer server = WebServer.start(ctx, WebServer.DEFAULT_HOST, 0)) {
          String body = get(server, "api/vulns?scope=system&severity=MEDIUM");
          @SuppressWarnings("unchecked")
          Map<String, Object> m = (Map<String, Object>) Json.parse(body);
          assertThat(m.get("loaded")).isEqualTo(withBundle);
          if (withBundle) {
            assertThat(m.get("asOf")).isEqualTo("2026-11-20");
            assertThat(m.get("total")).isEqualTo(5L);
            assertThat(item(m, 0).get("module")).isEqualTo("bank-channel");
            String stackBody = get(server, "api/stack?category=LIBRARY");
            assertThat(stackBody).contains("\"vulnAsOf\":\"2026-11-20\"").contains("\"vulns\"");
          } else {
            assertThat((String) m.get("hint")).contains("sysmri vuln-bundle");
          }
        }
      }
    } finally {
      Files.deleteIfExists(db);
    }
  }

  @Test
  void 결과서에_취약점_절과_소견과_기준일이_실린다(@TempDir Path dir) throws IOException {
    Path md = dir.resolve("r.md");
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "mri-report",
                "--src",
                BENCH.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--out",
                md.toString()))
        .as(h.err())
        .isZero();
    String text = Files.readString(md, StandardCharsets.UTF_8);
    assertThat(text)
        .contains("알려진 취약점")
        .contains("CVE-2017-7525")
        .contains("기준일 2026-11-20 · OSV Maven(4) npm(2)")
        .contains("알려진 취약점(CVE) 3건(치명 1·중간 2)");
    Path plain = dir.resolve("p.md");
    assertThat(
            CliHarness.withInput("")
                .run("mri-report", "--src", BENCH.toString(), "--out", plain.toString()))
        .isZero();
    assertThat(Files.readString(plain, StandardCharsets.UTF_8))
        .contains("오프라인 번들 없음")
        .doesNotContain("CVE-2015-9251");
  }

  static String call(int id, Map<String, Object> args) {
    return Json.write(
            Map.of(
                "jsonrpc",
                "2.0",
                "id",
                id,
                "method",
                "tools/call",
                "params",
                Map.of("name", "vulnerabilities", "arguments", args)))
        + "\n";
  }

  @SuppressWarnings("unchecked")
  static Map<Long, Map<String, Object>> replies(String out) {
    Map<Long, Map<String, Object>> r = new java.util.HashMap<>();
    for (String line : out.split("\n")) {
      Map<String, Object> m = (Map<String, Object>) Json.parse(line);
      r.put((Long) m.get("id"), m);
    }
    return r;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> body(Map<String, Object> reply) {
    Map<String, Object> result = (Map<String, Object>) reply.get("result");
    assertThat(result.get("isError")).as(String.valueOf(result)).isNotEqualTo(true);
    List<Map<String, Object>> content = (List<Map<String, Object>>) result.get("content");
    return (Map<String, Object>) Json.parse((String) content.get(0).get("text"));
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> item(Map<String, Object> m, int i) {
    return ((List<Map<String, Object>>) m.get("items")).get(i);
  }

  static String get(WebServer server, String path) throws Exception {
    HttpResponse<String> r =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create(server.url() + path)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return r.body();
  }
}
