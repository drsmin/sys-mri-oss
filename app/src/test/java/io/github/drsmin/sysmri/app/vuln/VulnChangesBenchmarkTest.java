package io.github.drsmin.sysmri.app.vuln;

import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.body;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.call;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.get;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.item;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.replies;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.stack.VulnChanges;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.web.WebServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-37(D-068): 번들 두 판 비교 — 샘플 지난 판(손으로 쓴 가상)과 이번 판으로 벤치 앱을 맞춰 정답셋({@code
 * expected/vuln-changes.tsv})과 견주고, CLI·MCP·웹·결과서가 같은 바뀜을 내는지 본다.
 */
class VulnChangesBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path SAMPLE = BENCH.resolve("vuln-sample/sysmri-vuln-sample.tsv");
  private static final Path PREV = BENCH.resolve("vuln-sample/sysmri-vuln-sample-prev.tsv");

  private static EolTable eol() throws IOException {
    return EolTable.load(VulnChangesBenchmarkTest.class.getClassLoader(), List.of())
        .withVulns(VulnBundle.load(SAMPLE))
        .withPreviousVulns(VulnBundle.load(PREV));
  }

  @Test
  void AC37_정답셋의_바뀜이_그_순서로_나온다() throws IOException {
    List<String> want =
        Files.readAllLines(BENCH.resolve("expected/vuln-changes.tsv")).stream()
            .filter(l -> !l.startsWith("#") && !l.startsWith("change\t") && !l.isBlank())
            .toList();
    VulnChanges c = TechStack.of(CliHarness.benchmarkGraph(), eol()).vulnChanges();
    assertThat(c.changes())
        .extracting(
            x ->
                String.join(
                    "\t",
                    x.kind().name(),
                    x.vuln().match().advisory().primaryId(),
                    x.vuln().match().coord(),
                    x.vuln().match().version(),
                    x.reason(),
                    x.vuln().location()))
        .containsExactlyElementsOf(want);
    assertThat(c.unchanged()).isEqualTo(2); // CVE-2015-9251 jQuery 두 곳
    assertThat(c.reversed()).isFalse();
  }

  @Test
  void CLI_vuln_diff_는_머리_숫자와_사유를_보이고_뒤바뀐_파일을_알린다() {
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "vuln-diff",
                "--src",
                BENCH.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--vuln-prev",
                PREV.toString()))
        .as(h.err())
        .isZero();
    assertThat(h.out())
        .contains("지난 기준일 2026-08-31 → 이번 2026-11-20")
        .contains("새로 걸림 2곳(공지 1건) · 바뀜 1곳 · 해소 2곳 · 그대로 2곳")
        .contains("[새로 걸림]")
        .contains("CVE-2020-11022  npm:jquery 1.8.3 → 3.5.0 이상  (새 공지)")
        .contains("(심각도 HIGH → CRITICAL · 고친 버전 나옴 2.6.7.1)")
        .contains("[해소]")
        .doesNotContain("주의:");
    CliHarness swapped = CliHarness.withInput("");
    assertThat(
            swapped.run(
                "vuln-diff",
                "--src",
                BENCH.toString(),
                "--vuln",
                PREV.toString(),
                "--vuln-prev",
                SAMPLE.toString()))
        .isZero();
    assertThat(swapped.out()).contains("주의: 지난 번들의 기준일이 이번 것보다 늦다");
    CliHarness none = CliHarness.withInput("");
    assertThat(none.run("vuln-diff", "--src", BENCH.toString(), "--vuln", SAMPLE.toString()))
        .isEqualTo(2);
    assertThat(none.err()).contains("--vuln-prev");
  }

  @Test
  void MCP_와_웹은_changes_범위로_같은_답을_준다() throws Exception {
    String in =
        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\","
            + "\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"0\"}}}\n"
            + call(2, Map.of("scope", "changes"))
            + call(3, Map.of("scope", "changes", "min_severity", "HIGH"));
    CliHarness h = CliHarness.withInput(in);
    assertThat(
            h.run(
                "mcp",
                "--src",
                BENCH.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--vuln-prev",
                PREV.toString()))
        .as(h.err())
        .isZero();
    Map<Long, Map<String, Object>> r = replies(h.out());
    Map<String, Object> all = body(r.get(2L));
    assertThat(((Map<?, ?>) all.get("previous")).get("asOf")).isEqualTo("2026-08-31");
    assertThat(all.get("counts"))
        .isEqualTo(Map.of("NEW", 2L, "CHANGED", 1L, "RESOLVED", 2L, "UNCHANGED", 2L));
    assertThat(item(all, 0).get("change")).isEqualTo("NEW");
    Map<String, Object> high = body(r.get(3L));
    assertThat(high.get("total")).isEqualTo(3L);

    Path db = Files.createTempFile("sysmri-vulndiff-", ".db");
    try (GraphStore store = GraphStores.open("sqlite:" + db)) {
      SnapshotRef ref = new SnapshotRef("bench", "t1");
      store.save(ref, CliHarness.benchmarkGraph());
      ClassLoader cl = getClass().getClassLoader();
      SnapshotContext ctx =
          new SnapshotContext(
              store,
              ref,
              store.load(ref).orElseThrow(),
              BENCH,
              PatternRules.load(cl, List.of()),
              eol());
      try (WebServer server = WebServer.start(ctx, WebServer.DEFAULT_HOST, 0)) {
        @SuppressWarnings("unchecked")
        Map<String, Object> m =
            (Map<String, Object>) Json.parse(get(server, "api/vulns?scope=changes"));
        assertThat(m.get("loaded")).isEqualTo(true);
        assertThat(m.get("counts")).isEqualTo(all.get("counts"));
        assertThat(m.get("items")).isEqualTo(all.get("items"));
      }
    } finally {
      Files.deleteIfExists(db);
    }
  }

  @Test
  void 결과서에_지난_번들_대비_절과_소견이_실린다(@TempDir Path dir) throws IOException {
    Path md = dir.resolve("r.md");
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "mri-report",
                "--src",
                BENCH.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--vuln-prev",
                PREV.toString(),
                "--out",
                md.toString()))
        .as(h.err())
        .isZero();
    String text = Files.readString(md, StandardCharsets.UTF_8);
    assertThat(text)
        .contains("## 4. 지난 번들 대비 (4)")
        .contains("| 새로 걸림 | 중간 | CVE-2020-11022 | npm:jquery | 1.8.3 | 3.5.0 이상 | 새 공지 |")
        .contains("지난 번들 기준일 2026-08-31 대비")
        .contains("그중 지난 번들(기준일 2026-08-31) 뒤 새로 걸린 공지 CVE-2020-11022.")
        .contains("공지 빠짐(철회·삭제)");
  }
}
