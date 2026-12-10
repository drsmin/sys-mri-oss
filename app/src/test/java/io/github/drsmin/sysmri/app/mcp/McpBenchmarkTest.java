package io.github.drsmin.sysmri.app.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.ResultMaps;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.mcp.ResponseBudget;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 벤치마크 앱에 {@code sysmri mcp} 를 띄워 stdio 로 묻는다(AC-3·AC-7, FR-41~45). 한 번 띄워 여러 요청을 보낸 뒤 답을 id 로 찾는다.
 */
class McpBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Map<Long, Map<String, Object>> REPLIES = new LinkedHashMap<>();
  private static final List<String> LINES = new ArrayList<>();

  private static final List<Map<String, Object>> CALLS =
      List.of(
          call(2, "impact_of", Map.of("table", "TB_ACCOUNT", "kinds", List.of("ENTRYPOINT"))),
          call(3, "trace_flow", Map.of("entry", "ria:/screens/TR/TR0201.xml")),
          call(4, "find_nodes", Map.of("query", "transfer", "kind", List.of("FUNCTION"))),
          call(5, "search", Map.of("text", "LAST_TRN_DTM")),
          call(6, "get_source", Map.of("location", "../../etc/passwd:1")),
          call(7, "get_source", Map.of("id", "jsp:/WEB-INF/jsp/account/balance.jsp")),
          call(8, "impact_of", Map.of("id", "table:없는테이블")),
          call(9, "change_impact", Map.of("changes", List.of("column:TB_ACCOUNT.LAST_TRN_DTM"))),
          call(10, "neighbors", Map.of("id", "table:TB_ACCOUNT", "direction", "in")),
          call(11, "analysis_status", Map.of()),
          call(
              12,
              "impact_of",
              Map.of("table", "TB_ACCOUNT", "kinds", List.of("all"), "limit", 200)),
          call(
              13,
              "find_paths",
              Map.of("from", "ria:/screens/TR/TR0201.xml", "to", "table:TB_ACCOUNT")),
          call(14, "find_nodes", Map.of("query", "", "kind", List.of("ENTRYPOINT"))),
          call(15, "search", Map.of("text", "tx.do")),
          call(16, "search", Map.of("text", "ACC0102")),
          call(17, "list_patterns", Map.of()),
          call(18, "list_review_queue", Map.of()),
          call(19, "get_transaction", Map.of("entry", "balance.jsp")),
          call(21, "get_transaction", Map.of("entry", ".jsp")),
          call(22, "tech_stack", Map.of()),
          call(23, "tech_stack", Map.of("category", "DBMS", "evidence_limit", 1)),
          call(24, "tech_stack", Map.of("category", "NOPE")),
          call(
              25,
              "change_impact",
              Map.of("changes", List.of("column:TB_ACCOUNT.BALANCE"), "evidence", "full")),
          call(26, "change_impact", Map.of("changes", List.of("column:TB_ACCOUNT.BALANCE"))),
          call(
              27,
              "change_impact",
              Map.of("changes", List.of("column:TB_ACCOUNT.BALANCE"), "evidence", "none")),
          call(28, "list_unresolved", Map.of()),
          call(29, "list_unresolved", Map.of("kind", "sql", "limit", 1)),
          call(30, "list_unresolved", Map.of("kind", List.of("nope"))),
          call(31, "diff_snapshots", Map.of()));

  @BeforeAll
  static void serve() {
    StringBuilder in = new StringBuilder();
    in.append(
            Json.write(
                Map.of(
                    "jsonrpc",
                    "2.0",
                    "id",
                    1,
                    "method",
                    "initialize",
                    "params",
                    Map.of(
                        "protocolVersion",
                        "2025-06-18",
                        "capabilities",
                        Map.of(),
                        "clientInfo",
                        Map.of("name", "test", "version", "0")))))
        .append('\n');
    in.append("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}\n");
    in.append("{\"jsonrpc\":\"2.0\",\"id\":20,\"method\":\"tools/list\"}\n");
    CALLS.forEach(c -> in.append(Json.write(c)).append('\n'));
    CliHarness h = CliHarness.withInput(in.toString());
    assertThat(h.run("mcp", "--src", BENCH.toString())).isZero();
    for (String line : h.out().split("\n")) {
      LINES.add(line);
      @SuppressWarnings("unchecked")
      Map<String, Object> m = (Map<String, Object>) Json.parse(line);
      REPLIES.put((Long) m.get("id"), m);
    }
  }

  private static Map<String, Object> call(int id, String tool, Map<String, Object> args) {
    return Map.of(
        "jsonrpc",
        "2.0",
        "id",
        id,
        "method",
        "tools/call",
        "params",
        Map.of("name", tool, "arguments", args));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> result(long id) {
    return (Map<String, Object>) REPLIES.get(id).get("result");
  }

  /** 도구 결과 본문(JSON 텍스트)을 읽는다. */
  @SuppressWarnings("unchecked")
  private static Object body(long id) {
    List<Map<String, Object>> content = (List<Map<String, Object>>) result(id).get("content");
    String text = (String) content.get(0).get("text");
    return Boolean.TRUE.equals(result(id).get("isError")) ? text : Json.parse(text);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(long id) {
    return (Map<String, Object>) body(id);
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> list(long id, String key) {
    return (List<Map<String, Object>>) map(id).get(key);
  }

  @Test
  void 알림에는_답하지_않고_요청마다_한_줄로_답한다() {
    assertThat(REPLIES).hasSize(2 + CALLS.size());
    assertThat(result(1).get("protocolVersion")).isEqualTo("2025-06-18");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> tools = (List<Map<String, Object>>) result(20).get("tools");
    assertThat(tools)
        .extracting(t -> t.get("name"))
        .contains(
            "find_nodes",
            "search",
            "get_node",
            "neighbors",
            "impact_of",
            "trace_flow",
            "find_paths",
            "change_impact",
            "crud_matrix",
            "get_source",
            "analysis_status",
            "list_unresolved",
            "diff_snapshots",
            "tech_stack",
            "list_patterns",
            "get_transaction",
            "list_review_queue");
  }

  @Test
  void AC3_테이블_영향에_정답_화면이_모두_있고_위치가_있다() throws IOException {
    List<String> expected =
        Files.readAllLines(BENCH.resolve("expected/impact.tsv")).stream()
            .filter(l -> l.startsWith("table:TB_ACCOUNT\t"))
            .map(l -> l.split("\t")[1])
            .toList();
    List<Map<String, Object>> hits = list(2, "hits");
    assertThat(hits).extracting(h -> h.get("id")).containsAll(expected);
    assertThat(hits).allSatisfy(h -> assertThat((String) h.get("location")).contains(":"));
    assertThat(hits).allSatisfy(h -> assertThat((List<?>) h.get("path")).isNotEmpty());
  }

  @Test
  void FR45_MCP_결과는_core_질의_결과와_같다() {
    GraphQuery q = new GraphQuery(CliHarness.benchmarkGraph());
    var r =
        q.impactOfColumn(
            "table:TB_ACCOUNT",
            null,
            QueryOptions.DEFAULT
                .withLimit(30)
                .onlyKinds(
                    java.util.Set.of(io.github.drsmin.sysmri.core.model.NodeKind.ENTRYPOINT)));
    Object direct = Json.parse(Json.write(ResultMaps.impact(r).get("hits")));
    assertThat(map(2).get("hits")).isEqualTo(direct);
  }

  @Test
  void 추적은_끝점_CRUD_를_준다() {
    assertThat(list(3, "endpoints"))
        .anySatisfy(
            e -> {
              assertThat(e.get("table")).isEqualTo("table:TB_ACCOUNT");
              assertThat(e.get("crud")).isEqualTo("RU");
            });
    assertThat(list(13, "paths")).isNotEmpty();
    // 테이블 없는 계좌 이체 채번(SEQ_TRANSFER.NEXTVAL FROM DUAL)도 따로 싣는다 — 경로·끝점에는 없다
    assertThat(list(3, "sqlWithoutTables"))
        .singleElement()
        .satisfies(
            q -> {
              assertThat(q.get("sql")).isEqualTo("sqlmap:transfer.selectNextTrnSeq");
              assertThat(q.get("reason")).isEqualTo("시퀀스 SEQ_TRANSFER");
              assertThat(q.get("via"))
                  .isEqualTo("java:com.bank.transfer.dao.TransferDao#selectNextTrnSeq");
              assertThat((String) q.get("location")).endsWith("Transfer_SqlMap.xml:7");
            });
    assertThat(map(13)).doesNotContainKey("sqlWithoutTables");
  }

  @Test
  void 이름_찾기와_전문검색은_id_와_위치를_준다() {
    assertThat(list(4, "nodes"))
        .isNotEmpty()
        .allSatisfy(n -> assertThat(n.get("kind")).isEqualTo("FUNCTION"));
    assertThat(list(5, "hits"))
        .anySatisfy(h -> assertThat((String) h.get("snippet")).contains("LAST_TRN_DTM"));
  }

  @Test
  void AC6_빈_이름과_종류로_화면_목록을_한_번에_본다() {
    assertThat(list(14, "nodes")).hasSize(7);
  }

  @Test
  void AC6_화면의_URL_문자열도_찾고_한_노드는_한_번만_나온다() {
    assertThat(list(15, "hits"))
        .anySatisfy(
            h -> {
              assertThat(h.get("id")).isEqualTo("jsp:/WEB-INF/jsp/main/mainWidget.jsp");
              assertThat(h.get("field")).isEqualTo("text.literals");
            });
    assertThat(list(16, "hits")).extracting(h -> h.get("id")).doesNotHaveDuplicates();
    assertThat(map(16).get("next")).asString().contains("change_impact");
  }

  @Test
  void FR44_분석_루트_밖은_거절하고_안쪽은_줄번호와_함께_준다() {
    assertThat(result(6).get("isError")).isEqualTo(true);
    assertThat((String) body(6)).contains("분석 루트 밖");
    assertThat((String) map(7).get("text")).contains(">");
  }

  @Test
  void 없는_노드는_다음_할_일을_알려_주는_도구_오류다() {
    assertThat(result(8).get("isError")).isEqualTo(true);
    assertThat((String) body(8)).contains("find_nodes");
  }

  @Test
  void 변경_영향과_이웃과_상태() {
    assertThat(list(9, "screens"))
        .extracting(s -> s.get("id"))
        .contains("ria:/screens/TR/TR0201.xml", "jsp:/WEB-INF/jsp/account/balance.jsp")
        .doesNotContain("jsp:/WEB-INF/jsp/account/accountList.jsp");
    assertThat(list(10, "edges"))
        .allSatisfy(e -> assertThat(e.get("to")).isEqualTo("table:TB_ACCOUNT"));
    assertThat(((Number) map(11).get("nodes")).intValue()).isPositive();
  }

  @Test
  @SuppressWarnings("unchecked")
  void change_impact_근거는_기본으로_줄이고_full_은_홉_객체_none_은_뺀다() {
    // AC-6 때 한 컬럼 변경 응답이 1만 자를 넘었다(full 은 응답 상한에 걸려 잘린다) — compact 는 같은 근거를 훨씬 짧게
    String full = Json.write(list(25, "screens").get(0).get("evidence"));
    String compact = Json.write(list(26, "screens").get(0).get("evidence"));
    assertThat(compact.length()).isLessThan(full.length() * 3 / 4);
    assertThat(text(27).length()).isLessThan(text(26).length());
    assertThat(list(26, "screens").get(0).get("id"))
        .isEqualTo(list(25, "screens").get(0).get("id"));
    Map<String, Object> s = list(26, "screens").get(0);
    List<String> ev = (List<String>) s.get("evidence");
    assertThat(ev.get(0)).isEqualTo(s.get("id"));
    assertThat(ev.get(1)).startsWith("ROUTES_TO → java:").contains(" @ ");
    assertThat(String.join("\n", ev)).contains(" tx=");
    assertThat(list(27, "screens")).allSatisfy(x -> assertThat(x).doesNotContainKey("evidence"));
  }

  @SuppressWarnings("unchecked")
  private static String text(long id) {
    List<Map<String, Object>> content = (List<Map<String, Object>>) result(id).get("content");
    return (String) content.get(0).get("text");
  }

  @Test
  void 분석이_끊긴_곳은_벤치의_후보_호출과_채번_SQL_이다() {
    assertThat(map(28).get("counts"))
        .isEqualTo(
            Map.of("candidate", 1L, "ambiguous", 0L, "sql", 2L, "entry", 0L, "telegram", 0L));
    assertThat(list(28, "items"))
        .extracting(i -> i.get("kind") + "|" + i.get("node") + "|" + i.get("reason"))
        .containsExactly(
            "candidate|java:com.bank.transfer.service.impl.TransferServiceImpl#transfer|주입 설정 ref"
                + " '${notice.sender}' 를 소스에서 못 찾아 구현 2개를 후보로 이음"
                + " (java:com.bank.common.notice.NoticeSender#send)",
            "sql|sqlmap:account.selectNextAcctNo|시퀀스 SEQ_ACCOUNT",
            "sql|sqlmap:transfer.selectNextTrnSeq|시퀀스 SEQ_TRANSFER");
    assertThat(list(28, "items").get(0).get("targets"))
        .isEqualTo(
            List.of(
                "java:com.bank.common.notice.PushNoticeSender#send",
                "java:com.bank.common.notice.SmsNoticeSender#send"));
    assertThat(map(29).get("total")).isEqualTo(2L);
    assertThat(map(29).get("truncated")).isEqualTo(true);
    assertThat(list(29, "items")).hasSize(1);
    assertThat(result(30).get("isError")).isEqualTo(true);
    assertThat((String) body(30)).contains("candidate");
  }

  @Test
  void AC7_어떤_응답도_상한을_넘지_않는다() {
    for (long id = 2; id <= 16; id++) {
      @SuppressWarnings("unchecked")
      List<Map<String, Object>> content = (List<Map<String, Object>>) result(id).get("content");
      assertThat(((String) content.get(0).get("text")).length())
          .as("응답 %d", id)
          .isLessThanOrEqualTo(ResponseBudget.DEFAULT_MAX_CHARS);
    }
  }

  @Test
  void AC12_패턴_도구는_한_번에_구조와_비정형_거래를_준다() {
    assertThat(map(17).get("rules")).asString().startsWith("java-default@");
    assertThat(list(17, "patterns"))
        .filteredOn(p -> p.get("id").equals("P01"))
        .singleElement()
        .satisfies(p -> assertThat(p.get("transactions")).isEqualTo(3L));
    assertThat(map(17).get("unclassified"))
        .isEqualTo(List.of("jsp:/WEB-INF/jsp/branch/branchList.jsp"));
    assertThat(list(18, "items"))
        .extracting(i -> i.get("entry"))
        .containsExactly(
            "jsp:/WEB-INF/jsp/branch/branchList.jsp",
            "jsp:/WEB-INF/jsp/account/balance.jsp",
            "jsp:/WEB-INF/jsp/main/mainWidget.jsp");
    Map<String, Object> balance = list(18, "items").get(1);
    assertThat(balance.get("deviations")).isEqualTo(List.of("SERVICE 누락"));
    assertThat(balance.get("tables")).isEqualTo(List.of("table:TB_ACCOUNT R"));
    assertThat((List<?>) balance.get("steps")).hasSize(6);
  }

  @Test
  void AC12_거래_하나는_어긋난_단계와_판정_근거를_준다() {
    Map<String, Object> t = map(19);
    assertThat(t.get("entry")).isEqualTo("jsp:/WEB-INF/jsp/account/balance.jsp");
    assertThat(t.get("match")).isEqualTo("PARTIAL");
    assertThat(t.get("rate")).isEqualTo(86L);
    assertThat(t.get("reasons")).isEqualTo(List.of("MISSING_REQUIRED"));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> steps =
        (List<Map<String, Object>>) list(19, "flows").get(0).get("steps");
    assertThat(steps)
        .anySatisfy(
            st -> {
              assertThat(st.get("stage")).isEqualTo("DAO");
              assertThat((String) st.get("basis")).startsWith("strong:");
            });
    assertThat(body(21)).asString().contains("후보가 여럿");
  }

  @Test
  @SuppressWarnings("unchecked")
  void 기술_스택은_한_번에_버전_근거_EOL_을_준다() {
    Map<String, Object> all = map(22);
    Map<String, Object> summary = (Map<String, Object>) all.get("summary");
    assertThat((List<String>) summary.get("LANGUAGE")).contains("Java 1.6");
    assertThat((List<String>) summary.get("PERSISTENCE")).contains("iBATIS SqlMap 2.3.4.726");
    assertThat((List<String>) summary.get("MIDDLEWARE"))
        .contains("MCI (HTTP 허브)", "MCI (TCP 고정길이 전문)");
    assertThat((List<String>) all.get("flagged"))
        .contains("Java 1.6", "Spring Framework 4.3.30.RELEASE", "jQuery 1.8.3");
    assertThat((List<String>) all.get("eolAsOf")).isNotEmpty();
    List<Map<String, Object>> dbms = list(23, "items");
    assertThat(dbms).extracting(i -> i.get("name")).containsExactly("Oracle");
    assertThat((List<?>) dbms.get(0).get("evidence")).hasSize(1);
    assertThat((Long) dbms.get(0).get("evidenceTotal")).isGreaterThan(1L);
    assertThat(result(24).get("isError")).isEqualTo(true);
    assertThat((String) body(24)).contains("있는 분류");
  }

  @Test
  void 견줄_스냅샷이_없으면_diff_snapshots_는_이유와_목록을_준다() {
    assertThat(map(31)).containsEntry("available", false).containsKey("hint");
  }
}
