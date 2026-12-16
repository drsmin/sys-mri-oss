package io.github.drsmin.sysmri.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriDigest;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.mcp.Tool;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import io.github.drsmin.sysmri.mcp.tools.SysmriTools;
import io.github.drsmin.sysmri.web.WebServer;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 벤치마크 앱으로 시각화 서버를 띄워 REST API 를 부른다(FR-30~37). 같은 질의를 MCP 도구로도 불러 결과가 같은지 본다(FR-45, D-023) — 웹이
 * 덧붙이는 {@code nodes}, MCP 가 덧붙이는 {@code next} 만 빼고 비교한다.
 */
class WebApiBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String TR0201 = "ria:/screens/TR/TR0201.xml";
  private static final String BALANCE = "jsp:/WEB-INF/jsp/account/balance.jsp";

  private static Path db;
  private static GraphStore store;
  private static WebServer server;
  private static Map<String, Tool> tools;
  private static SnapshotContext context;
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @BeforeAll
  static void start() throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(BENCH).graph();
    db = Files.createTempFile("sysmri-web-", ".db");
    store = GraphStores.open("sqlite:" + db);
    SnapshotRef ref = new SnapshotRef("bench", "t1");
    store.save(ref, g);
    ClassLoader cl = WebApiBenchmarkTest.class.getClassLoader();
    SnapshotContext ctx =
        new SnapshotContext(
            store,
            ref,
            store.load(ref).orElseThrow(),
            BENCH,
            PatternRules.load(cl, List.of()),
            EolTable.load(cl, List.of()));
    context = ctx;
    server = WebServer.start(ctx, WebServer.DEFAULT_HOST, 0);
    tools =
        SysmriTools.all(ctx).stream()
            .collect(Collectors.toMap(Tool::name, t -> t, (a, b) -> a, LinkedHashMap::new));
  }

  @AfterAll
  static void stop() throws IOException {
    server.close();
    store.close();
    Files.deleteIfExists(db);
  }

  private static HttpResponse<String> get(String pathAndQuery) {
    try {
      HttpRequest req = HttpRequest.newBuilder(URI.create(server.url() + pathAndQuery)).build();
      return HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> api(String path, String... kv) {
    StringBuilder q = new StringBuilder("api/").append(path);
    for (int i = 0; i < kv.length; i += 2) {
      q.append(i == 0 ? '?' : '&')
          .append(kv[i])
          .append('=')
          .append(URLEncoder.encode(kv[i + 1], StandardCharsets.UTF_8));
    }
    HttpResponse<String> r = get(q.toString());
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return (Map<String, Object>) Json.parse(r.body());
  }

  /** MCP 도구를 직접 부르고, 웹 응답과 같은 JSON 왕복을 거친다(숫자 타입을 맞춘다). */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> mcp(String tool, Map<String, Object> args) {
    Map<String, Object> m = tools.get(tool).handler().call(new ToolArgs(args));
    return (Map<String, Object>) Json.parse(Json.write(m));
  }

  private static Map<String, Object> without(Map<String, Object> m, String... keys) {
    Map<String, Object> copy = new LinkedHashMap<>(m);
    for (String k : keys) {
      copy.remove(k);
    }
    return copy;
  }

  @Test
  @SuppressWarnings("unchecked")
  void MCP_fix_plan_은_분야를_거른_작업을_고칠_순서로_준다() {
    Map<String, Object> m = mcp("fix_plan", Map.of("area", "sast", "limit", 100));
    assertThat(m).containsEntry("format", "sysmri-fix-plan/1");
    assertThat((Map<String, Object>) m.get("summary")).containsEntry("total", 7L);
    List<Map<String, Object>> tasks = (List<Map<String, Object>>) m.get("tasks");
    assertThat(tasks).hasSize(7).allMatch(t -> t.get("id").toString().startsWith("sast-"));
    assertThat(tasks.get(0)).containsEntry("level", "높음");
    assertThat(
            ((Map<String, Object>) ((Map<String, Object>) tasks.get(0).get("verify")).get("mcp")))
        .containsEntry("tool", "code_security");
    assertThat(
            (Map<String, Object>) mcp("fix_plan", Map.of("level", "높음", "limit", 2)).get("filter"))
        .containsEntry("level", "높음");
  }

  @Test
  void SQL_튜닝_소견은_MCP_sql_tuning_과_같고_내려받을_수_있다() {
    Map<String, Object> web = api("sql-tuning");
    assertThat(web).containsEntry("total", 2L).isEqualTo(mcp("sql_tuning", Map.of("limit", 100)));
    assertThat(api("sql-tuning", "certainty", "확정(문장)", "rule", "or"))
        .isEqualTo(mcp("sql_tuning", Map.of("certainty", "확정(문장)", "rule", "or", "limit", 100)))
        .containsEntry("matched", 1L);
    assertThat(get("api/sql-tuning?level=x").statusCode()).isEqualTo(400);
    HttpResponse<String> md = get("api/sql-tuning/export?format=md");
    assertThat(md.statusCode()).isEqualTo(200);
    assertThat(md.body()).contains("SQL 튜닝 소견", "transfer.selectTransferHistList");
  }

  @Test
  @SuppressWarnings("unchecked")
  void 영어_화면은_소견_문구만_영어로_받고_거르는_값은_그대로다() {
    Map<String, Object> ko = api("sql-tuning");
    Map<String, Object> en = api("sql-tuning", "lang", "en");
    List<Map<String, Object>> kf = (List<Map<String, Object>>) ko.get("findings");
    List<Map<String, Object>> ef = (List<Map<String, Object>>) en.get("findings");
    assertThat(ef).hasSameSizeAs(kf);
    for (int i = 0; i < ef.size(); i++) {
      assertThat(ef.get(i).get("title")).isNotEqualTo(kf.get(i).get("title"));
      assertThat(ef.get(i).get("advice").toString()).doesNotContainPattern("[가-힣]");
      assertThat(without(ef.get(i), "title", "why", "advice"))
          .isEqualTo(without(kf.get(i), "title", "why", "advice"));
    }
    assertThat(en.get("certaintyNote").toString()).startsWith("Confirmed");
    // Accept-Language 도 듣고, lang 인자가 이긴다. MCP 는 늘 한국어.
    HttpRequest req =
        HttpRequest.newBuilder(URI.create(server.url() + "api/sql-tuning"))
            .header("Accept-Language", "en-US,en;q=0.9")
            .build();
    try {
      String body =
          HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body();
      assertThat(Json.parse(body)).isEqualTo(en);
    } catch (IOException | InterruptedException e) {
      throw new IllegalStateException(e);
    }
    assertThat(api("sql-tuning", "lang", "ko"))
        .isEqualTo(ko)
        .isEqualTo(mcp("sql_tuning", Map.of("limit", 100)));
  }

  @Test
  void 지난_분석_대비는_MCP_mri_diff_와_같고_요지를_내려받아_다시_붙일_수_있다() {
    assertThat(api("mri-diff"))
        .containsEntry("available", false)
        .isEqualTo(mcp("mri_diff", Map.of()));
    HttpResponse<String> r = get("api/mri-digest");
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.body()).startsWith("# " + MriDigest.FORMAT).contains("meta\t스냅샷\tt1");
    try {
      context.usePreviousDigest(MriDigest.parse(r.body(), "web"));
      Map<String, Object> web = api("mri-diff");
      assertThat(web)
          .containsEntry("available", true)
          .containsEntry("method", "digest")
          .containsEntry("changes", List.of())
          .doesNotContainKey("ruleGaps");
      assertThat(web).isEqualTo(mcp("mri_diff", Map.of("limit", 500)));
    } finally {
      context.clearPrevious();
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void 스냅샷_비교는_MCP_diff_snapshots_와_같고_고르개_목록을_준다() {
    assertThat(api("snapshot-diff"))
        .containsEntry("available", false)
        .isEqualTo(mcp("diff_snapshots", Map.of()));
    Map<String, Object> one = api("snapshots");
    assertThat(one).containsEntry("current", "t1").containsEntry("defaultBase", null);
    assertThat((List<?>) one.get("snapshots")).hasSize(1);

    // 잔액 화면이 없던 지난 스냅샷 t0
    CodeGraph g = context.graph();
    CodeGraph older =
        new CodeGraph(
            g.nodes().values().stream().filter(n -> !n.id().equals(BALANCE)).toList(),
            g.edges().stream()
                .filter(e -> !e.from().equals(BALANCE) && !e.to().equals(BALANCE))
                .toList());
    SnapshotRef t0 = new SnapshotRef("bench", "t0");
    store.save(t0, older);
    try {
      Map<String, Object> web = api("snapshot-diff", "base", "t0");
      assertThat(web).isEqualTo(mcp("diff_snapshots", Map.of("base", "t0")));
      assertThat(web).containsEntry("available", true).containsEntry("head", "t1");
      assertThat((List<Map<String, Object>>) web.get("addedNodes"))
          .extracting(n -> n.get("id"))
          .containsExactly(BALANCE);
      assertThat((Long) ((Map<String, Object>) web.get("edges")).get("added")).isPositive();
      assertThat(api("snapshot-diff", "base", "t0", "kind", "ENTRYPOINT,CALLS"))
          .isEqualTo(
              mcp("diff_snapshots", Map.of("base", "t0", "kind", List.of("ENTRYPOINT", "CALLS"))));
      Map<String, Object> two = api("snapshots");
      assertThat((List<Map<String, Object>>) two.get("snapshots"))
          .extracting(s -> s.get("id"))
          .containsExactlyInAnyOrder("t0", "t1");
      HttpResponse<String> bad = get("api/snapshot-diff?base=t0&kind=NOPE");
      assertThat(bad.statusCode()).isEqualTo(400);
      assertThat(bad.body()).contains("NOPE");
      assertThat(get("api/snapshot-diff?base=t9").statusCode()).isEqualTo(400);
    } finally {
      store.delete(t0);
    }
  }

  @Test
  void 분석_추이는_MCP_mri_trend_와_같고_그림을_SVG_로_준다() {
    assertThat(api("mri-trend"))
        .containsEntry("available", false)
        .isEqualTo(mcp("mri_trend", Map.of()));
    assertThat(get("api/mri-figure?name=trend").statusCode()).isEqualTo(404);
    MriDigest d = MriDigest.parse(get("api/mri-digest").body(), "web");
    try {
      context.useMriTrend(List.of(d.withDate("2026-05-29"), d.withDate("2026-08-28")));
      Map<String, Object> web = api("mri-trend");
      assertThat(web).containsEntry("available", true).containsEntry("ruleBreaks", false);
      assertThat(web).isEqualTo(mcp("mri_trend", Map.of()));
      assertThat(web.get("rounds").toString()).contains("current=true");
      assertThat(api("mri-trend", "series", "현대화 난이도"))
          .isEqualTo(mcp("mri_trend", Map.of("series", "현대화 난이도")));
      // 거래별 난이도 추이(D-079)
      assertThat(web).containsEntry("transactionsTotal", 7L);
      assertThat(api("mri-trend", "transaction", "계좌 이체", "limit", "5"))
          .isEqualTo(mcp("mri_trend", Map.of("transaction", "계좌 이체", "limit", 5)))
          .containsEntry("transactionsTotal", 1L);
      assertThat(api("mri-trend", "limit", "2").get("transactions").toString())
          .contains("계좌 이체")
          .doesNotContain("계좌 조회");
      HttpResponse<String> svg = get("api/mri-figure?name=trend");
      assertThat(svg.statusCode()).isEqualTo(200);
      assertThat(svg.body()).startsWith("<svg").contains("현대화 난이도");
    } finally {
      context.useMriTrend(List.of());
    }
  }

  @Test
  void 영향도는_MCP_impact_of_와_같다() {
    Map<String, Object> web =
        api("impact", "table", "TB_ACCOUNT", "kinds", "ENTRYPOINT", "limit", "30");
    Map<String, Object> mcp =
        mcp("impact_of", Map.of("table", "TB_ACCOUNT", "kinds", List.of("ENTRYPOINT")));
    assertThat(web.get("hits")).isEqualTo(mcp.get("hits"));
    assertThat(web.get("total")).isEqualTo(mcp.get("total"));
    assertThat(web.get("target")).isEqualTo("table:TB_ACCOUNT");
    // 화면이 그래프를 그리도록 경로에 나온 노드 요약을 붙인다
    @SuppressWarnings("unchecked")
    Map<String, Object> nodes = (Map<String, Object>) web.get("nodes");
    assertThat(nodes).containsKeys(TR0201, BALANCE, "table:TB_ACCOUNT");
  }

  @Test
  void 컬럼_영향도와_흐름은_MCP_와_같다() {
    Map<String, Object> web =
        api("impact", "table", "TB_ACCOUNT", "column", "last_trn_dtm", "limit", "30");
    Map<String, Object> mcp =
        mcp("impact_of", Map.of("table", "TB_ACCOUNT", "column", "last_trn_dtm"));
    assertThat(web.get("hits")).isEqualTo(mcp.get("hits"));

    Map<String, Object> trace = api("trace", "entry", TR0201, "limit", "20");
    assertThat(without(trace, "nodes")).isEqualTo(mcp("trace_flow", Map.of("entry", TR0201)));
    assertThat(trace.toString()).contains("TB_TRANSFER_HIST", "TR0201");
  }

  @Test
  void 패턴_검토_스택_찾기_검색_원문도_MCP_와_같다() {
    assertThat(api("review-queue", "limit", "20"))
        .isEqualTo(without(mcp("list_review_queue", Map.of()), "howToResolve", "next"));
    assertThat(api("transaction", "entry", "balance.jsp"))
        .isEqualTo(without(mcp("get_transaction", Map.of("entry", "balance.jsp")), "next"));
    assertThat(api("stack", "evidenceLimit", "3"))
        .isEqualTo(without(mcp("tech_stack", Map.of()), "next"));
    assertThat(api("nodes", "q", "transfer", "kind", "FUNCTION", "limit", "20"))
        .isEqualTo(
            without(
                mcp("find_nodes", Map.of("query", "transfer", "kind", List.of("FUNCTION"))),
                "next"));
    assertThat(api("search", "text", "LAST_TRN_DTM", "limit", "20"))
        .isEqualTo(without(mcp("search", Map.of("text", "LAST_TRN_DTM")), "next"));
    assertThat(api("source", "id", BALANCE, "context", "10"))
        .isEqualTo(mcp("get_source", Map.of("id", BALANCE)));
    Map<String, Object> status = api("status");
    assertThat(without(status, "sourceAvailable")).isEqualTo(mcp("analysis_status", Map.of()));
    assertThat(api("unresolved", "kind", "sql,candidate"))
        .isEqualTo(
            without(mcp("list_unresolved", Map.of("kind", List.of("sql", "candidate"))), "next"));
  }

  @Test
  void 요약_화면_재료가_나온다() {
    Map<String, Object> patterns = api("patterns");
    assertThat(patterns.get("transactions")).isEqualTo(7L);
    assertThat(patterns.get("reviewQueue")).isEqualTo(3L);
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> tables = (List<Map<String, Object>>) api("tables").get("tables");
    Map<String, Object> account =
        tables.stream().filter(t -> t.get("name").equals("TB_ACCOUNT")).findFirst().orElseThrow();
    assertThat(account.get("columns").toString()).contains("BALANCE", "LAST_TRN_DTM");
    assertThat(account.get("writes")).isEqualTo(2L);
    @SuppressWarnings("unchecked")
    Map<String, Object> node = api("node", "id", "table:TB_ACCOUNT");
    assertThat(node.get("kind")).isEqualTo("TABLE");
    assertThat(node.get("neighbors").toString()).contains("sqlmap:account.updateBalance");
    assertThat(api("status").get("sourceAvailable")).isEqualTo(true);
  }

  @Test
  @SuppressWarnings("unchecked")
  void 변경_영향도_리포트는_MCP_change_impact_와_같다() {
    Map<String, Object> web =
        api(
            "impact-report",
            "change",
            "column:TB_ACCOUNT.LAST_TRN_DTM",
            "change",
            "file:bank-core/src/main/resources/mci/layout/ACC0102.xml",
            "change",
            "tx:AC0101",
            "limit",
            "100");
    Map<String, Object> mcp =
        mcp(
            "change_impact",
            Map.of(
                "changes",
                List.of(
                    "column:TB_ACCOUNT.LAST_TRN_DTM",
                    "file:bank-core/src/main/resources/mci/layout/ACC0102.xml",
                    "tx:AC0101"),
                "limit",
                100,
                "evidence",
                "full"));
    assertThat(without(web, "nodes")).isEqualTo(mcp);
    assertThat((Map<String, Object>) web.get("nodes"))
        .containsKey("java:com.bank.channel.account.xsvc.AccountOpenController#open");
    assertThat((List<?>) web.get("tests")).isNotEmpty();
    assertThat((List<?>) web.get("code")).isNotEmpty();
  }

  @Test
  void CRUD_매트릭스는_MCP_crud_matrix_와_같고_내보내기가_된다() {
    assertThat(api("crud-matrix")).isEqualTo(mcp("crud_matrix", Map.of()));
    assertThat(api("crud-matrix", "table", "TB_ACCOUNT", "columns", "true"))
        .isEqualTo(mcp("crud_matrix", Map.of("table", "TB_ACCOUNT", "columns", "true")));
    HttpResponse<String> csv = get("api/crud-matrix/export?format=csv");
    assertThat(csv.statusCode()).isEqualTo(200);
    assertThat(csv.headers().firstValue("content-disposition").orElse(""))
        .contains("crud-matrix.csv");
    assertThat(csv.body()).contains("TB_ACCOUNT").contains("ria:/screens/TR/TR0201.xml");
    HttpResponse<String> html =
        get(
            "api/impact-report/export?format=html&change="
                + URLEncoder.encode("tx:TR0201", StandardCharsets.UTF_8));
    assertThat(html.statusCode()).isEqualTo(200);
    assertThat(html.body()).contains("<h2>테스트 대상</h2>", "TR0201");
    assertThat(get("api/impact-report").statusCode()).isEqualTo(400);
    assertThat(get("api/crud-matrix?table=TB_NOPE").statusCode()).isEqualTo(400);
  }

  @Test
  void 난이도는_MCP_difficulty_scores_와_같고_내보내기가_된다() {
    assertThat(api("difficulty")).isEqualTo(mcp("difficulty_scores", Map.of()));
    assertThat(api("difficulty", "scope", "module", "order", "hard_first"))
        .isEqualTo(mcp("difficulty_scores", Map.of("scope", "module", "order", "hard_first")));
    assertThat(api("difficulty", "limit", "3", "factors", "true"))
        .isEqualTo(mcp("difficulty_scores", Map.of("limit", 3, "factors", "true")));
    Map<String, Object> one = mcp("difficulty_scores", Map.of("entry", BALANCE));
    assertThat(without(one, "next")).isEqualTo(api("difficulty", "entry", BALANCE));
    HttpResponse<String> csv = get("api/difficulty/export?format=csv");
    assertThat(csv.statusCode()).isEqualTo(200);
    assertThat(csv.headers().firstValue("content-disposition").orElse(""))
        .contains("difficulty.csv");
    assertThat(csv.body()).contains(BALANCE).contains("총점");
    // 영어 판 내보내기(D-149): 표 머리는 영어, 원문 값(거래 이름)은 그대로
    HttpResponse<String> en = get("api/difficulty/export?format=md&lang=en");
    assertThat(en.statusCode()).isEqualTo(200);
    assertThat(en.body()).contains(BALANCE).doesNotContain("총점").doesNotContain("현대화 난이도");
    assertThat(get("api/difficulty?scope=nope").statusCode()).isEqualTo(400);
    assertThat(get("api/difficulty?entry=nope").statusCode()).isEqualTo(400);
  }

  @Test
  void 결과서는_CLI_와_같은_장으로_html_xlsx_를_내려받는다() {
    HttpResponse<String> html =
        get(
            "api/mri-report?format=html&org="
                + URLEncoder.encode("테스트 은행", StandardCharsets.UTF_8));
    assertThat(html.statusCode()).isEqualTo(200);
    assertThat(html.headers().firstValue("content-disposition").orElse(""))
        .contains("mri-report.html");
    assertThat(html.body())
        .contains("시스템 분석(MRI) 결과서")
        .contains("bench")
        .contains("테스트 은행")
        .contains("종합 소견")
        .contains("현대화 난이도");
    HttpResponse<String> xlsx = get("api/mri-report?format=xlsx");
    assertThat(xlsx.statusCode()).isEqualTo(200);
    assertThat(xlsx.body()).startsWith("PK");
    assertThat(get("api/mri-report?format=doc").statusCode()).isEqualTo(400);
    // 영어 결과서(D-148): ?lang=en 이면 장·표 머리가 영어, 이름(원문 값)은 그대로
    HttpResponse<String> en = get("api/mri-report?format=md&lang=en");
    assertThat(en.statusCode()).isEqualTo(200);
    assertThat(en.body())
        .contains("System Analysis (MRI) Report")
        .contains("Modernization difficulty")
        .doesNotContain("현대화 난이도");
    assertThat(get("api/mri-figure?name=modules&lang=en").statusCode()).isEqualTo(200);
  }

  @Test
  void 영어_화면_답과_오류는_원문_값_말고_한글이_없다() throws IOException {
    // D-151: 보이기만 하는 칸(메모·근거·한계·오류 …)은 사전으로 바꾼다. 중요도·확인 수준은 거르는 값이라 한국어 그대로(화면이 tr)
    java.util.Set<String> source = new java.util.HashSet<>();
    try (var files = Files.walk(BENCH)) {
      for (Path f : files.filter(Files::isRegularFile).toList()) {
        try {
          hangul(Files.readString(f, StandardCharsets.UTF_8), source);
        } catch (java.nio.charset.MalformedInputException e) {
          // 글 파일이 아니다
        }
      }
    }
    Map<String, Object> found = new LinkedHashMap<>();
    for (String p :
        List.of(
            "sast",
            "privacy",
            "sql-tuning",
            "batch",
            "infra",
            "quality",
            "contrib",
            "size",
            "stack",
            "review-queue",
            "patterns",
            "difficulty",
            "crud-matrix",
            "vulns",
            "unresolved",
            "impact-report?change=" + TR0201,
            "transaction",
            "nodes?kind=NOPE",
            "impact",
            "source?location=..%2Fx%3A1",
            "node?id=table%3Ax")) {
      Object body = Json.parse(get("api/" + p + (p.contains("?") ? "&" : "?") + "lang=en").body());
      java.util.Set<String> left = new java.util.TreeSet<>();
      shown(body, null, left);
      left.removeAll(source);
      if (!left.isEmpty()) {
        found.put(p, left);
      }
    }
    assertThat(found).as("사전에 없는 한글 — core text/en/*.txt 에 더한다").isEmpty();
  }

  private static void hangul(String text, java.util.Set<String> into) {
    java.util.regex.Matcher m = java.util.regex.Pattern.compile("[가-힣]+").matcher(text);
    while (m.find()) {
      into.add(m.group());
    }
  }

  private static void shown(Object v, String key, java.util.Set<String> into) {
    if (v instanceof Map<?, ?> m) {
      m.forEach((k, x) -> shown(x, String.valueOf(k), into));
    } else if (v instanceof List<?> l) {
      l.forEach(x -> shown(x, key, into));
    } else if (v instanceof String s && !"level".equals(key) && !"certainty".equals(key)) {
      hangul(s, into);
    }
  }

  @Test
  void 잘못된_입력은_400_없는_노드는_404_루트_밖은_거절() {
    HttpResponse<String> outside = get("api/source?location=..%2F..%2Fetc%2Fpasswd%3A1");
    assertThat(outside.statusCode()).isEqualTo(400);
    assertThat(outside.body()).contains("분석 루트 밖");
    HttpResponse<String> missing =
        get("api/node?id=table%3A%EC%97%86%EB%8A%94%ED%85%8C%EC%9D%B4%EB%B8%94");
    assertThat(missing.statusCode()).isEqualTo(404);
    assertThat(missing.body()).contains("그래프에 없는 노드");
    assertThat(get("api/impact").statusCode()).isEqualTo(400);
    assertThat(get("api/trace").body()).contains("entry");
    assertThat(get("api/nodes?kind=NOPE").body()).contains("모르는 노드 종류");
    assertThat(get("api/trace?entry=" + TR0201 + "&minConfidence=x").statusCode()).isEqualTo(400);
  }

  @Test
  void 화면은_jar_에_들어_있고_외부를_부르지_않는다() {
    HttpResponse<String> index = get("");
    assertThat(index.statusCode()).isEqualTo(200);
    assertThat(index.body()).contains("<div id=\"root\">", "SYS-MRI");
    assertThat(index.body()).doesNotContain("http://", "https://");
    assertThat(server.url()).startsWith("http://127.0.0.1:");
  }
}
