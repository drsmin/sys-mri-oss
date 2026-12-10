package io.github.drsmin.sysmri.app.vuln;

import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.body;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.call;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.get;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.replies;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.web.WebServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-39(D-070): 은행 예외 목록 — 벤치 앱 + 샘플 번들 + 가상 예외 목록(2026-11-28 기준)에서 CVE-2015-9251 은 예외 처리됨으로 따로,
 * CVE-2020-11022 는 예외 만료로 다시, log4j 줄은 쓰이지 않은 예외로. CLI·MCP·웹·결과서가 같은 구분을 낸다.
 */
class VulnExceptionBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path SAMPLE = BENCH.resolve("vuln-sample/sysmri-vuln-sample.tsv");
  private static final Path EXC = BENCH.resolve("vuln-sample/sysmri-vuln-exceptions-sample.tsv");
  private static final String DATE = "2026-11-28";

  private static String[] args(String command, String... more) {
    List<String> a =
        new java.util.ArrayList<>(
            List.of(
                command,
                "--src",
                BENCH.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--vuln-exceptions",
                EXC.toString(),
                "--date",
                DATE));
    a.addAll(List.of(more));
    return a.toArray(String[]::new);
  }

  @Test
  void AC39_유효한_예외는_따로_만료된_예외는_다시_보인다() throws IOException {
    TechStack s =
        TechStack.of(
            CliHarness.benchmarkGraph(),
            EolTable.empty()
                .withVulns(VulnBundle.load(SAMPLE))
                .withExceptions(VulnExceptions.load(List.of(EXC), LocalDate.parse(DATE))));
    assertThat(s.exceptedVulnerabilities())
        .extracting(v -> v.match().advisory().primaryId())
        .containsExactly("CVE-2015-9251", "CVE-2015-9251");
    assertThat(s.vulnerabilities())
        .extracting(v -> v.match().advisory().primaryId())
        .containsExactly("CVE-2017-7525", "CVE-2020-11022", "CVE-2020-11022");
    assertThat(s.vulnerabilities().subList(1, 3))
        .allMatch(v -> v.exception().state() == VulnExceptions.State.EXPIRED);
    assertThat(s.unusedExceptions())
        .extracting(VulnExceptions.Entry::id)
        .containsExactly("CVE-2021-44228");
    // 만료 다음 날이면 CVE-2015-9251 도 다시 보인다
    TechStack later =
        TechStack.of(
            CliHarness.benchmarkGraph(),
            EolTable.empty()
                .withVulns(VulnBundle.load(SAMPLE))
                .withExceptions(VulnExceptions.load(List.of(EXC), LocalDate.parse("2027-04-01"))));
    assertThat(later.exceptedVulnerabilities()).isEmpty();
    assertThat(later.vulnerabilities()).hasSize(5);
  }

  @Test
  void CLI_는_예외_처리됨을_따로_적고_만료와_쓰이지_않은_예외를_알린다() {
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run(args("vulns"))).as(h.err()).isZero();
    assertThat(h.out())
        .startsWith("알려진 취약점 3건")
        .contains("예외 목록 3줄 · 만료 판정 기준일 2026-11-28 · 예외 처리됨 2건은 아래에 따로")
        .contains("[예외 만료 2026-10-31 · 정보보호팀 가상승인자 — 다시 검토]")
        .contains("[예외 처리됨 2건]")
        .contains("사유: 교차 출처 Ajax 응답을 쓰지 않음(검토서 SEC-2026-031), 화면 현대화 때 교체")
        .contains("[쓰이지 않은 예외 1줄")
        .contains("CVE-2021-44228  *  만료 2027-06-30");
    CliHarness bad = CliHarness.withInput("");
    assertThat(bad.run(args("vulns", "--date", "28/11/2026"))).isEqualTo(2);
  }

  @Test
  void MCP_와_웹은_excepted_를_따로_같은_모양으로_준다() throws Exception {
    String in =
        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\","
            + "\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"0\"}}}\n"
            + call(2, Map.of());
    CliHarness h = CliHarness.withInput(in);
    assertThat(h.run(args("mcp"))).as(h.err()).isZero();
    Map<String, Object> m = body(replies(h.out()).get(2L));
    assertThat(m.get("total")).isEqualTo(3L);
    assertThat(m.get("exceptedTotal")).isEqualTo(2L);
    @SuppressWarnings("unchecked")
    Map<String, Object> ex = (Map<String, Object>) m.get("exceptions");
    assertThat(ex.get("hidden")).isEqualTo(2L);
    assertThat(ex.get("expired")).isEqualTo(2L);
    assertThat((List<?>) ex.get("unused")).hasSize(1);
    @SuppressWarnings("unchecked")
    Map<String, Object> first = ((List<Map<String, Object>>) m.get("excepted")).get(0);
    assertThat(first.get("excepted")).isEqualTo(true);
    assertThat(((Map<?, ?>) first.get("exception")).get("expires")).isEqualTo("2027-03-31");

    Path db = Files.createTempFile("sysmri-vulnexc-", ".db");
    try (GraphStore store = GraphStores.open("sqlite:" + db)) {
      SnapshotRef ref = new SnapshotRef("bench", "t1");
      store.save(ref, CliHarness.benchmarkGraph());
      ClassLoader cl = getClass().getClassLoader();
      EolTable eol =
          EolTable.load(cl, List.of())
              .withVulns(VulnBundle.load(SAMPLE))
              .withExceptions(VulnExceptions.load(List.of(EXC), LocalDate.parse(DATE)));
      SnapshotContext ctx =
          new SnapshotContext(
              store,
              ref,
              store.load(ref).orElseThrow(),
              BENCH,
              PatternRules.load(cl, List.of()),
              eol);
      try (WebServer server = WebServer.start(ctx, WebServer.DEFAULT_HOST, 0)) {
        @SuppressWarnings("unchecked")
        Map<String, Object> w = (Map<String, Object>) Json.parse(get(server, "api/vulns"));
        assertThat(w.get("excepted")).isEqualTo(m.get("excepted"));
        assertThat(w.get("items")).isEqualTo(m.get("items"));
        assertThat(w.get("exceptions")).isEqualTo(m.get("exceptions"));
      }
    } finally {
      Files.deleteIfExists(db);
    }
  }

  @Test
  void 결과서에_예외_처리된_취약점_절과_소견이_실린다(@TempDir Path dir) throws IOException {
    Path md = dir.resolve("r.md");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run(args("mri-report", "--out", md.toString()))).as(h.err()).isZero();
    String text = Files.readString(md, StandardCharsets.UTF_8);
    assertThat(text)
        .contains("예외 처리된 취약점")
        .contains(
            "| 중간 | CVE-2015-9251 | npm:jquery | 1.8.3 | 정보보호팀 가상승인자 | 2027-03-31 | 교차 출처 Ajax 응답을 쓰지 않음(검토서 SEC-2026-031), 화면 현대화 때 교체 |")
        .contains("[예외 만료 2026-10-31 · 정보보호팀 가상승인자 — 재검토]")
        .doesNotContain("| 중간 | CVE-2015-9251 | npm:jquery | 1.8.3 | 3.0.0 이상");
  }
}
