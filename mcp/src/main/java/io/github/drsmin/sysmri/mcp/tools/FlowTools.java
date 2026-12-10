package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.minConfidence;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.next;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.strings;

import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.ImpactResult;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.ResultMaps;
import io.github.drsmin.sysmri.core.query.TraceResult;
import io.github.drsmin.sysmri.core.report.ImpactReport;
import io.github.drsmin.sysmri.core.report.ReportMaps;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotReports;
import io.github.drsmin.sysmri.mcp.Tool;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 흐름 질의 도구: 영향도·추적·경로·변경 영향. core {@code GraphQuery}·{@code ChangeImpactQuery} 를 감싸기만 하고, 결과 모양은
 * core {@link ResultMaps}(CLI {@code --json} 과 같음, FR-45).
 */
final class FlowTools {

  private final SnapshotContext ctx;

  FlowTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(impactOf(), traceFlow(), findPaths(), changeImpact(), crudMatrix());
  }

  private Tool impactOf() {
    return new Tool(
        "impact_of",
        "이 노드(메서드·SQL·테이블) 또는 테이블 컬럼을 바꾸면 어디가 영향받는지 — 영향 화면·메서드와, 항목마다 근거 경로(홉별 파일:줄·신뢰도). "
            + "\"TB_ACCOUNT.BALANCE 를 바꾸면 어느 화면이 깨지나\" 같은 질문에 쓴다. candidate:true 는 근거 없이 이은 후보라 확인이 필요하다. "
            + "id 를 모르면 find_nodes 로 먼저 찾는다.",
        object(
            List.of(),
            "id",
            str(
                "대상 노드 id(예 java:com.bank.AccountService#transfer, table:TB_ACCOUNT). table 과 둘 중 하나"),
            "table",
            str("테이블 이름(예 TB_ACCOUNT). column 과 함께 쓰면 컬럼 단위 영향"),
            "column",
            str("컬럼 이름(예 BALANCE). table 이 있어야 한다"),
            "kinds",
            strings(Schemas.KINDS_DESC + ". 기본 ENTRYPOINT,FUNCTION, all 이면 전부"),
            "min_confidence",
            minConfidence(),
            "max_depth",
            integer("따라갈 최대 홉 수", 10, 30),
            "limit",
            integer("결과 상한", 30, 200)),
        this::runImpact);
  }

  private Map<String, Object> runImpact(ToolArgs a) {
    QueryOptions o =
        options(a, 30)
            .onlyKinds(
                Schemas.kinds(a, "kinds", EnumSet.of(NodeKind.ENTRYPOINT, NodeKind.FUNCTION)));
    ImpactResult r;
    try {
      if (a.has("table")) {
        String t = a.string("table");
        String table = t.startsWith("table:") ? t : "table:" + t;
        String column =
            a.has("column") ? a.string("column").toUpperCase(java.util.Locale.ROOT) : null;
        r = ctx.query().impactOfColumn(table, column, o);
      } else if (a.has("id")) {
        if (a.has("column")) {
          throw new IllegalArgumentException("column 은 table 과 함께 쓴다(id 와는 쓰지 않는다)");
        }
        r = ctx.query().impactOf(a.string("id"), o);
      } else {
        throw new IllegalArgumentException("id 또는 table 이 필요하다");
      }
    } catch (IllegalArgumentException e) {
      throw e.getMessage().startsWith("그래프에 없는 노드") ? Schemas.notFound(e) : e;
    }
    Map<String, Object> m = ResultMaps.impact(r);
    Map<String, Long> byKind = new TreeMap<>();
    r.hits().forEach(h -> byKind.merge(h.kind().name(), 1L, Long::sum));
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("target", m.get("target"));
    out.put("total", m.get("total"));
    out.put("truncated", m.get("truncated"));
    out.put("shownByKind", byKind);
    out.put("shownCandidates", r.hits().stream().filter(ImpactResult.Impacted::candidate).count());
    out.put("hits", m.get("hits"));
    if (!r.hits().isEmpty()) {
      out.put("next", next("get_source", "근거 원문 확인", "location", r.hits().get(0).location()));
    }
    return out;
  }

  private Tool traceFlow() {
    return new Tool(
        "trace_flow",
        "화면·URL 진입점에서 출발해 어떤 메서드·SQL 을 거쳐 어느 테이블을 무슨 CRUD 로 건드리는지 — endpoints(테이블·CRUD·신뢰도)·"
            + "paths(홉별 근거 위치·거래코드)·sqlWithoutTables(테이블이 없는 SQL: 시퀀스 채번·프로시저·동적 SQL, 있을 때만). \"이 화면은 어떤 테이블을 쓰나\", \"이체 화면의 처리 흐름\" 같은 질문에 쓴다. "
            + "진입점 id 는 find_nodes(kind=ENTRYPOINT) 로 찾는다.",
        object(
            List.of("entry"),
            "entry",
            str("진입점 노드 id(예 jsp:/WEB-INF/jsp/account/balance.jsp, ria:/screens/TR/TR0201.xml)"),
            "min_confidence",
            minConfidence(),
            "max_depth",
            integer("따라갈 최대 홉 수", 10, 30),
            "limit",
            integer("경로 상한", 20, 100)),
        a -> {
          try {
            TraceResult r = ctx.query().traceFrom(a.string("entry"), options(a, 20));
            return ResultMaps.trace(r);
          } catch (IllegalArgumentException e) {
            throw e.getMessage().startsWith("그래프에 없는 노드") ? Schemas.notFound(e) : e;
          }
        });
  }

  private Tool findPaths() {
    return new Tool(
        "find_paths",
        "두 노드가 호출·라우팅·SQL 로 어떻게 이어지는지 경로 목록(홉별 근거 위치). \"이 화면이 이 메서드를 부르나\", "
            + "\"A 에서 B 까지 어떻게 가나\" 에 쓴다. 이어지지 않으면 paths 가 빈다.",
        object(
            List.of("from", "to"),
            "from",
            str("출발 노드 id"),
            "to",
            str("도착 노드 id"),
            "min_confidence",
            minConfidence(),
            "max_depth",
            integer("최대 홉 수", 10, 30),
            "max_paths",
            integer("경로 상한", 5, 50)),
        a -> {
          QueryOptions o =
              new QueryOptions(
                  a.integer("max_depth", 10, 30),
                  Schemas.confidence(a),
                  a.integer("max_paths", 5, 50),
                  java.util.Set.of());
          try {
            return ResultMaps.trace(ctx.query().pathsBetween(a.string("from"), a.string("to"), o));
          } catch (IllegalArgumentException e) {
            throw e.getMessage().startsWith("그래프에 없는 노드") ? Schemas.notFound(e) : e;
          }
        });
  }

  private Tool changeImpact() {
    return new Tool(
        "change_impact",
        "변경 영향도 리포트(변경 심의·테스트 범위): 변경요청 목록 또는 두 커밋의 git diff → 영향 화면(패턴)·거래코드(MCI 포함)·테이블 CRUD·"
            + "함께 고칠 코드·테스트 대상(위험도 순, 점수 구성 공개)·경고. 변경 형식: column:TB_ACCOUNT.BALANCE · table:TB_X · "
            + "method:<id> 또는 Class#method · url:/account/list.do · tx:AC0101 · file:<경로>. base·head 는 원문 루트의 git 에서 diff 한다"
            + "(head 없으면 작업 트리). unresolved·warnings 는 추적하지 못한 것이다. 항목 근거(evidence)는 기본 compact — 첫 줄이 출발 노드, "
            + "다음 줄부터 홉마다 \"종류 → 도착 @ 위치\"(tx=거래코드, 높음이 아니면 신뢰도). 홉 객체가 필요하면 full, 목록만이면 none.",
        object(
            List.of(),
            "changes",
            strings(
                "변경 목록(예 [\"column:TB_ACCOUNT.BALANCE\", \"tx:AC0101\", \"file:bank-core/src/main/resources/mci/layout/ACC0102.xml\"])"),
            "base",
            str("git diff 기준 커밋·브랜치(선택)"),
            "head",
            str("git diff 대상 커밋·브랜치(선택, 없으면 작업 트리)"),
            "min_confidence",
            minConfidence(),
            "max_depth",
            integer("최대 홉 수", 10, 30),
            "limit",
            integer("구역별 상한", 50, 200),
            "evidence",
            Schemas.choice(
                "항목 근거 모양: compact(줄인 문자열) · full(홉 객체, 웹·CLI 와 같음) · none(뺌)",
                "compact",
                "compact",
                "full",
                "none")),
        a -> {
          QueryOptions o = options(a, 50).withLimit(100_000);
          String evidence = a.string("evidence", "compact");
          if (!ReportMaps.EVIDENCE_MODES.contains(evidence)) {
            throw new IllegalArgumentException(
                "evidence 는 " + ReportMaps.EVIDENCE_MODES + " 중 하나다: " + evidence);
          }
          ImpactReport r =
              SnapshotReports.report(
                  ctx, a.strings("changes"), a.string("base", null), a.string("head", null), o);
          return ReportMaps.evidence(ReportMaps.report(r, a.integer("limit", 50, 200)), evidence);
        });
  }

  private Tool crudMatrix() {
    return new Tool(
        "crud_matrix",
        "CRUD 매트릭스: 화면·거래코드 × 테이블의 C·R·U·D(그 화면·거래에서 닿는 SQL 이 하는 일). table 을 주면 그 테이블만, columns=true 면 "
            + "칸마다 컬럼별 CRUD 와 SQL id. 후보(낮음 신뢰도)는 candidate=true.",
        object(
            List.of(),
            "table",
            str("이 테이블만(예 TB_ACCOUNT, 선택)"),
            "columns",
            Schemas.choice("컬럼 드릴다운 포함", "false", "false", "true"),
            "min_confidence",
            minConfidence()),
        a -> {
          QueryOptions o = new QueryOptions(10, Schemas.confidence(a), 100_000, java.util.Set.of());
          CrudMatrix m = SnapshotReports.crud(ctx, o).onlyTable(a.string("table", null));
          return ResultMaps.crud(m, "true".equals(a.string("columns", "false")));
        });
  }

  private static QueryOptions options(ToolArgs a, int limit) {
    return new QueryOptions(
        a.integer("max_depth", 10, 30),
        Schemas.confidence(a),
        a.integer("limit", limit, 200),
        java.util.Set.of());
  }
}
