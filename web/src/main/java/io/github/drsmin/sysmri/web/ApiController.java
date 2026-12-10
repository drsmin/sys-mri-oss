package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternMaps;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.ImpactResult;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.ResultMaps;
import io.github.drsmin.sysmri.core.query.TraceResult;
import io.github.drsmin.sysmri.core.query.Unresolved;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotDiffs;
import io.github.drsmin.sysmri.core.snapshot.SnapshotMaps;
import io.github.drsmin.sysmri.core.stack.StackMaps;
import io.github.drsmin.sysmri.core.stack.VulnQuery;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 읽기 전용 REST API(FR-30~37). 모든 질의는 core 를 부르고 결과 모양은 core {@code ResultMaps}·{@code
 * PatternMaps}·{@code StackMaps}·{@code SnapshotMaps} 그대로다 — MCP 도구와 같은 답(FR-45). 화면이 그래프를 그리도록
 * 흐름·영향 응답에만 {@code nodes}(등장한 노드 요약)를 덧붙인다. 노드 id 에 {@code /}·{@code #} 가 들어 있어 경로가 아니라 쿼리 인자로
 * 받는다.
 */
@RestController
@RequestMapping("/api")
class ApiController {

  private static final int MAX_LIMIT = 500;

  private final WebSystems systems;

  ApiController(WebSystems systems) {
    this.systems = systems;
  }

  /** 이 요청이 고른 시스템의 스냅샷(D-091). */
  private SnapshotContext ctx() {
    return systems.current();
  }

  /** 스냅샷 상태(크기·종류별·신뢰도별 개수). */
  @GetMapping("/status")
  Map<String, Object> status() {
    Map<String, Object> m = SnapshotMaps.status(ctx());
    m.put("sourceAvailable", ctx().sourceRoot() != null);
    return m;
  }

  /**
   * 분석이 끊긴 곳(D-085). {@code kind} 는 쉼표 목록(candidate·ambiguous·sql·entry·telegram). MCP
   * list_unresolved 와 같은 답.
   */
  @GetMapping("/unresolved")
  Map<String, Object> unresolved(
      @RequestParam(required = false) String kind, @RequestParam(defaultValue = "50") int limit) {
    Set<String> kinds =
        kind == null || kind.isBlank()
            ? Set.of()
            : Arrays.stream(kind.split(","))
                .filter(k -> !k.isBlank())
                .map(Unresolved::kind)
                .collect(Collectors.toSet());
    return Unresolved.map(ctx().query(), kinds, clamp(limit, MAX_LIMIT));
  }

  /**
   * 두 스냅샷 그래프 차이(D-088). MCP diff_snapshots 와 같은 답 — base·head 를 비우면 같은 규칙(지난 분석 → head 바로 앞 스냅샷).
   * {@code kind} 는 노드·엣지 종류 쉼표 목록(목록만 거르고 수는 늘 전체).
   */
  @GetMapping("/snapshot-diff")
  Map<String, Object> snapshotDiff(
      @RequestParam(defaultValue = "") String base,
      @RequestParam(defaultValue = "") String head,
      @RequestParam(required = false) String kind,
      @RequestParam(defaultValue = "" + SnapshotDiffs.DEFAULT_LIMIT) int limit) {
    List<String> kinds =
        kind == null || kind.isBlank()
            ? List.of()
            : Arrays.stream(kind.split(",")).filter(k -> !k.isBlank()).toList();
    return SnapshotDiffs.answer(ctx(), base, head, kinds, clamp(limit, MAX_LIMIT));
  }

  /** 비교 화면 고르개: 같은 시스템의 저장 스냅샷·지금 스냅샷·지난 분석(D-088). */
  @GetMapping("/snapshots")
  Map<String, Object> snapshots() {
    return SnapshotDiffs.choices(ctx());
  }

  /** 기술 스택(FR-90~94). */
  @GetMapping("/stack")
  Map<String, Object> stack(
      @RequestParam(required = false) String category,
      @RequestParam(defaultValue = "3") int evidenceLimit) {
    return StackMaps.stack(ctx().techStack(), category, clamp(evidenceLimit, 20));
  }

  /**
   * 오프라인 취약점 찾기(D-066). {@code scope=system}: 이 시스템에 걸린 것, {@code bundle}: 번들 전체. 번들이 없으면 {@code
   * loaded:false} 와 만드는 법만.
   */
  @GetMapping("/vulns")
  Map<String, Object> vulns(
      @RequestParam(defaultValue = "system") String scope,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String severity,
      @RequestParam(defaultValue = "200") int limit) {
    if (ctx().techStack().vulnBundle().isEmpty()) {
      return Map.of(
          "loaded",
          false,
          "hint",
          "취약점 번들이 없다: 인터넷 되는 곳에서 sysmri vuln-bundle 로 만들고, serve --vuln <번들>(또는 SYSMRI_VULN)로 띄운다");
    }
    Map<String, Object> m =
        VulnQuery.search(ctx().techStack(), scope, severity, q, clamp(limit, MAX_LIMIT));
    m.put("loaded", true);
    return m;
  }

  /** 거래 패턴 분포(FR-80~82). */
  @GetMapping("/patterns")
  Map<String, Object> patterns() {
    return PatternMaps.patterns(ctx().classification(), 50);
  }

  /** 검토 대기열(FR-83). */
  @GetMapping("/review-queue")
  Map<String, Object> reviewQueue(
      @RequestParam(required = false) Integer threshold,
      @RequestParam(defaultValue = "100") int limit) {
    Classification c = ctx().classification();
    int t = threshold == null ? c.rules().threshold() : clamp(threshold, 100);
    return PatternMaps.queue(c, t, clamp(limit, MAX_LIMIT));
  }

  /** 거래 하나의 단계·어긋남(FR-84). */
  @GetMapping("/transaction")
  Map<String, Object> transaction(@RequestParam String entry) {
    String id = ctx().classifier().resolveEntry(entry);
    Transaction t =
        ctx().classification().find(id).orElseGet(() -> ctx().classifier().classify(id));
    return PatternMaps.transaction(t, ctx().classification().rules().threshold());
  }

  /** 이름 찾기(FR-24). {@code kind} 는 쉼표 목록. */
  @GetMapping("/nodes")
  Map<String, Object> nodes(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(required = false) String kind,
      @RequestParam(required = false) String language,
      @RequestParam(defaultValue = "50") int limit) {
    return SnapshotMaps.find(ctx(), q, kinds(kind, Set.of()), language, clamp(limit, MAX_LIMIT));
  }

  /** 전문검색(FR-28). */
  @GetMapping("/search")
  Map<String, Object> search(
      @RequestParam String text,
      @RequestParam(required = false) String kind,
      @RequestParam(defaultValue = "30") int limit) {
    if (text.isBlank()) {
      throw new IllegalArgumentException("검색 낱말이 비었다");
    }
    return SnapshotMaps.search(ctx(), text, kinds(kind, Set.of()), clamp(limit, MAX_LIMIT));
  }

  /** 테이블 목록과 SQL 이 쓰는 컬럼. */
  @GetMapping("/tables")
  Map<String, Object> tables() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("tables", SnapshotMaps.tables(ctx()));
    return m;
  }

  /** 노드 상세 + 한 홉 이웃(FR-25·33). */
  @GetMapping("/node")
  Map<String, Object> node(@RequestParam String id) {
    CodeNode n = find(id);
    Map<String, Object> m = SnapshotMaps.node(ctx(), n);
    m.put("neighbors", SnapshotMaps.neighbors(ctx(), n, "both", Set.of(), 1, 100));
    return m;
  }

  /** 화면 → 테이블 흐름(FR-22·30, UC-2). */
  @GetMapping("/trace")
  Map<String, Object> trace(
      @RequestParam String entry,
      @RequestParam(defaultValue = "low") String minConfidence,
      @RequestParam(defaultValue = "10") int depth,
      @RequestParam(defaultValue = "50") int limit) {
    find(entry);
    TraceResult r = ctx().query().traceFrom(entry, options(minConfidence, depth, limit));
    return withNodes(ResultMaps.trace(r));
  }

  /** 두 노드 사이 경로(FR-22). */
  @GetMapping("/paths")
  Map<String, Object> paths(
      @RequestParam String from,
      @RequestParam String to,
      @RequestParam(defaultValue = "low") String minConfidence,
      @RequestParam(defaultValue = "10") int depth,
      @RequestParam(defaultValue = "10") int limit) {
    find(from);
    find(to);
    TraceResult r = ctx().query().pathsBetween(from, to, options(minConfidence, depth, limit));
    return withNodes(ResultMaps.trace(r));
  }

  /**
   * 영향도(FR-20·21·31, UC-1): {@code id} 또는 {@code table}(+{@code column}). {@code kinds} 기본
   * ENTRYPOINT,FUNCTION, {@code all} 이면 전부.
   */
  @GetMapping("/impact")
  Map<String, Object> impact(
      @RequestParam(required = false) String id,
      @RequestParam(required = false) String table,
      @RequestParam(required = false) String column,
      @RequestParam(required = false) String kinds,
      @RequestParam(defaultValue = "low") String minConfidence,
      @RequestParam(defaultValue = "200") int limit) {
    QueryOptions o =
        options(minConfidence, 10, limit)
            .onlyKinds(kinds(kinds, EnumSet.of(NodeKind.ENTRYPOINT, NodeKind.FUNCTION)));
    ImpactResult r;
    if (table != null && !table.isBlank()) {
      String t = table.startsWith("table:") ? table : "table:" + table;
      find(t);
      String col = column == null || column.isBlank() ? null : column.toUpperCase(Locale.ROOT);
      r = ctx().query().impactOfColumn(t, col, o);
    } else if (id != null && !id.isBlank()) {
      if (column != null && !column.isBlank()) {
        throw new IllegalArgumentException("column 은 table 과 함께 쓴다(id 와는 쓰지 않는다)");
      }
      find(id);
      r = ctx().query().impactOf(id, o);
    } else {
      throw new IllegalArgumentException("id 또는 table 이 필요하다");
    }
    return withNodes(ResultMaps.impact(r));
  }

  /** 원문 조각(FR-34·44): {@code location}(파일:줄) 또는 노드 {@code id}. */
  @GetMapping("/source")
  Map<String, Object> source(
      @RequestParam(required = false) String location,
      @RequestParam(required = false) String id,
      @RequestParam(defaultValue = "15") int context) {
    String loc;
    if (location != null && !location.isBlank()) {
      loc = location;
    } else if (id != null && !id.isBlank()) {
      loc = find(id).location();
    } else {
      throw new IllegalArgumentException("location 또는 id 가 필요하다");
    }
    return ctx().source().around(loc, clamp(context, 100));
  }

  private CodeNode find(String id) {
    try {
      return ctx().query().node(id);
    } catch (IllegalArgumentException e) {
      throw new ApiErrors.NotFound(e.getMessage(), e);
    }
  }

  private Map<String, Object> withNodes(Map<String, Object> result) {
    return NodeSummaries.attach(ctx(), result);
  }

  private static QueryOptions options(String minConfidence, int depth, int limit) {
    Confidence min;
    try {
      min = Confidence.parse(minConfidence);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(
          "minConfidence 는 low·medium·high 중 하나: " + minConfidence, e);
    }
    return new QueryOptions(clamp(depth, 30), min, clamp(limit, MAX_LIMIT), Set.of());
  }

  /** 쉼표 목록 → 종류 집합. 비면 {@code fallback}, {@code all} 이면 제한 없음. */
  private static Set<NodeKind> kinds(String csv, Set<NodeKind> fallback) {
    if (csv == null || csv.isBlank()) {
      return fallback;
    }
    if (csv.trim().equalsIgnoreCase("all")) {
      return Set.of();
    }
    try {
      return Arrays.stream(csv.split(","))
          .map(s -> NodeKind.valueOf(s.trim().toUpperCase(Locale.ROOT)))
          .collect(Collectors.toCollection(() -> EnumSet.noneOf(NodeKind.class)));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(
          "모르는 노드 종류: " + csv + ". 있는 것: " + Arrays.toString(NodeKind.values()), e);
    }
  }

  private static int clamp(int v, int max) {
    return Math.max(1, Math.min(v, max));
  }
}
