package io.github.drsmin.sysmri.core.query;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 테이블 없는 SQL 도 추적 결과에 싣는다(AC-6 후속).
 *
 * <pre>
 * screen:tr ─ROUTES_TO→ svc#tr ─EXECUTES→ q:seq   (SEQ_TR.NEXTVAL FROM DUAL, 테이블 없음)
 *                       svc#tr ─EXECUTES→ q:ins ─WRITES→ table:TR
 *                       svc#tr ─CALLS(low)→ util#call ─EXECUTES→ q:proc (CALL)
 *                       svc#tr ─EXECUTES→ q:dyn  (동적, 테이블 못 정함)
 * </pre>
 */
class LooseSqlsTest {

  static final GraphQuery Q =
      new GraphQuery(
          new CodeGraph(
              List.of(
                  node("screen:tr", NodeKind.ENTRYPOINT, Map.of()),
                  node("svc#tr", NodeKind.FUNCTION, Map.of()),
                  node("util#call", NodeKind.FUNCTION, Map.of()),
                  node(
                      "q:seq",
                      NodeKind.QUERY,
                      Map.of(
                          "sql.type", "SELECT", "text.sql", "SELECT seq_tr . nextval FROM DUAL")),
                  node("q:ins", NodeKind.QUERY, Map.of("sql.type", "INSERT")),
                  node(
                      "q:proc", NodeKind.QUERY, Map.of("sql.type", "CALL", "text.sql", "{call P}")),
                  node("q:dyn", NodeKind.QUERY, Map.of("sql.type", "SELECT", "sql.dynamic", "2")),
                  node("table:TR", NodeKind.TABLE, Map.of())),
              List.of(
                  edge("screen:tr", EdgeKind.ROUTES_TO, "svc#tr", "high"),
                  edge("svc#tr", EdgeKind.EXECUTES, "q:seq", "high"),
                  edge("svc#tr", EdgeKind.EXECUTES, "q:ins", "high"),
                  edge("q:ins", EdgeKind.WRITES, "table:TR", "high"),
                  edge("svc#tr", EdgeKind.CALLS, "util#call", "low"),
                  edge("util#call", EdgeKind.EXECUTES, "q:proc", "high"),
                  edge("svc#tr", EdgeKind.EXECUTES, "q:dyn", "high"))));

  @Test
  void 테이블_없는_SQL_을_까닭과_함께_싣고_경로_끝점은_그대로다() {
    TraceResult r = Q.traceFrom("screen:tr", QueryOptions.DEFAULT);
    assertThat(r.endpoints()).extracting(TraceResult.Endpoint::table).containsExactly("table:TR");
    assertThat(r.sqlWithoutTables())
        .extracting(s -> s.sql() + "|" + s.reason() + "|" + s.via() + "|" + s.confidence().label())
        .containsExactly(
            "q:dyn|동적 SQL(테이블을 정하지 못함)|svc#tr|high",
            "q:seq|시퀀스 SEQ_TR|svc#tr|high",
            "q:proc|프로시저 호출|util#call|low");
    assertThat(ResultMaps.trace(r)).containsKey("sqlWithoutTables");
  }

  @Test
  void 신뢰도_하한을_따르고_없으면_응답_키가_없다() {
    TraceResult sure =
        Q.traceFrom("screen:tr", QueryOptions.DEFAULT.withMinConfidence(Confidence.MEDIUM));
    assertThat(sure.sqlWithoutTables())
        .extracting(TraceResult.LooseSql::sql)
        .doesNotContain("q:proc");
    TraceResult between = Q.pathsBetween("screen:tr", "table:TR", QueryOptions.DEFAULT);
    assertThat(between.sqlWithoutTables()).isEmpty();
    assertThat(ResultMaps.trace(between)).doesNotContainKey("sqlWithoutTables");
  }

  private static CodeNode node(String id, NodeKind kind, Map<String, String> attrs) {
    return new CodeNode(id, kind, "test", id, "src/" + id + ":1", attrs);
  }

  private static CodeEdge edge(String from, EdgeKind kind, String to, String confidence) {
    return new CodeEdge(
        from,
        to,
        kind,
        EdgeOrigin.STATIC,
        Map.of("location", "src/" + from + ":2", "confidence", confidence));
  }
}
