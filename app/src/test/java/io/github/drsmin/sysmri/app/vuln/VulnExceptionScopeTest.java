package io.github.drsmin.sysmri.app.vuln;

import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.body;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.call;
import static io.github.drsmin.sysmri.app.vuln.VulnBenchmarkTest.replies;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-45(D-080): 모듈 단위 예외와 만료 임박 알림 — 벤치 앱에서 CVE-2015-9251 을 화면 폴더 하나(main)에만 예외로 주면 그 근거만 가려지고
 * transfer 쪽은 그대로 보인다. 그 예외가 30일 안에 만료되면 vulns 절·MCP·결과서 소견이 알리고 --fail-on-expiring 이 종료 코드 3 을 낸다.
 * 기준 파일 vuln.expiring.days 를 줄이면 임박이 아니다.
 */
class VulnExceptionScopeTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path SAMPLE = BENCH.resolve("vuln-sample/sysmri-vuln-sample.tsv");
  private static final String MAIN = "bank-channel/src/main/webapp/WEB-INF/jsp/main";
  private static final String DATE = "2026-11-28";

  private static Path exceptions(Path dir) throws IOException {
    Path f = dir.resolve("bank-exceptions.tsv");
    Files.writeString(
        f,
        "# format = sysmri-vuln-exceptions/1\n"
            + "CVE-2015-9251\tnpm:jquery@1.8.3["
            + MAIN
            + "]\t2026-12-10\t정보보호팀 가상승인자\t메인 화면만 — 교차 출처 Ajax 없음\n",
        StandardCharsets.UTF_8);
    return f;
  }

  private static String[] args(Path exc, String command, String... more) {
    List<String> a =
        new ArrayList<>(
            List.of(
                command,
                "--src",
                BENCH.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--vuln-exceptions",
                exc.toString(),
                "--date",
                DATE));
    a.addAll(List.of(more));
    return a.toArray(String[]::new);
  }

  @Test
  void AC45_모듈_범위_예외는_그_모듈_근거만_가리고_임박이면_종료_코드_3(@TempDir Path dir) throws IOException {
    Path exc = exceptions(dir);
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run(args(exc, "vulns"))).as(h.err()).isZero();
    assertThat(h.out())
        .contains("[예외 처리됨 1건]")
        .contains(MAIN + "/mainWidget.jsp:8")
        .contains("[만료 임박 예외 1줄 — 30일 안, 기준일 2026-11-28]")
        .contains("npm:jquery@1.8.3[" + MAIN + "]  만료 2026-12-10(12일 남음)")
        .contains("가리는 근거 1곳");
    // transfer 화면의 같은 CVE 는 예외 밖이라 그대로 보인다
    assertThat(h.out().substring(0, h.out().indexOf("[예외 처리됨")))
        .contains("CVE-2015-9251")
        .contains("transfer/transferHistList.jsp:7");

    CliHarness fail = CliHarness.withInput("");
    assertThat(fail.run(args(exc, "vulns", "--fail-on-expiring"))).isEqualTo(3);
    assertThat(fail.err()).contains("예외 만료 임박 1줄(30일 안) · 이미 만료 0줄");

    Path crit = dir.resolve("bank.criteria");
    Files.writeString(
        crit, "format = sysmri-mri-criteria/1\nvuln.expiring.days = 7\n", StandardCharsets.UTF_8);
    CliHarness week = CliHarness.withInput("");
    assertThat(week.run(args(exc, "vulns", "--fail-on-expiring", "--criteria", crit.toString())))
        .as(week.err())
        .isZero();
    assertThat(week.out()).doesNotContain("[만료 임박 예외");
  }

  @Test
  void MCP_는_만료_임박_줄과_모듈_범위를_준다(@TempDir Path dir) throws IOException {
    Path exc = exceptions(dir);
    String in =
        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\","
            + "\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"0\"}}}\n"
            + call(2, Map.of());
    CliHarness h = CliHarness.withInput(in);
    assertThat(h.run(args(exc, "mcp"))).as(h.err()).isZero();
    Map<String, Object> m = body(replies(h.out()).get(2L));
    assertThat(m.get("exceptedTotal")).isEqualTo(1L);
    @SuppressWarnings("unchecked")
    Map<String, Object> ex = (Map<String, Object>) m.get("exceptions");
    assertThat(ex.get("soonDays")).isEqualTo(30L);
    assertThat(ex.get("expiresSoon")).isEqualTo(1L);
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> soon = (List<Map<String, Object>>) ex.get("expiring");
    assertThat(soon).hasSize(1);
    assertThat(soon.get(0).get("modules")).isEqualTo(List.of(MAIN));
    assertThat(soon.get(0).get("daysLeft")).isEqualTo(12L);
    assertThat(soon.get(0).get("covers")).isEqualTo(1L);
  }

  @Test
  void 결과서에_만료_임박_소견과_모듈_범위가_실리고_파일은_다_쓴_뒤_종료_코드_3(@TempDir Path dir) throws IOException {
    Path exc = exceptions(dir);
    Path md = dir.resolve("r.md");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run(args(exc, "mri-report", "--out", md.toString(), "--fail-on-expiring")))
        .isEqualTo(3);
    String text = Files.readString(md, StandardCharsets.UTF_8);
    assertThat(text)
        .contains("은행 예외 1줄이 30일 안에 만료된다(가장 가까운 2026-12-10)")
        .contains("npm:jquery · 모듈 " + MAIN + "만")
        .contains("2026-12-10 (12일 남음)");
    assertThat(dir.resolve("r.mri-digest.txt")).exists();
  }
}
