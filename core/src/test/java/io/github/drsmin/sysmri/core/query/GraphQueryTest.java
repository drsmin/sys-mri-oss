package io.github.drsmin.sysmri.core.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 손으로 만든 작은 은행 그래프.
 *
 * <pre>
 * screen:list ─ROUTES_TO(tx.code=AC01)→ svc#list ─CALLS→ dao#select ─EXECUTES→ q:select ─READS(ACCT_NO,BAL)→ table:ACC
 * screen:pay  ─ROUTES_TO(tx.code=TR01)→ svc#pay  ─CALLS→ dao#update ─EXECUTES→ q:update ─WRITES(BAL,U)→ table:ACC
 *                                         svc#pay ─CALLS(high, 주입)→ fee#std ─EXECUTES→ q:fee ─READS→ table:FEE
 *                                         svc#pay ─CALLS(low, 후보)→ notice#sms ─EXECUTES→ q:log ─WRITES(C)→ table:LOG
 * screen:open ─ROUTES_TO→ ch#open ─ROUTES_TO(mci.id=M01)→ svc#open ─EXECUTES→ q:insert ─WRITES(ACCT_NO,C)→ table:ACC
 * ch#open, svc#open ─DEPENDS_ON(change.together)→ file:layout
 * </pre>
 */
class GraphQueryTest {

  static final List<CodeNode> NODES = new ArrayList<>();
  static final List<CodeEdge> EDGES = new ArrayList<>();

  static {
    node("screen:list", NodeKind.ENTRYPOINT);
    node("screen:pay", NodeKind.ENTRYPOINT);
    node("screen:open", NodeKind.ENTRYPOINT);
    for (String f : List.of("svc#list", "svc#pay", "dao#select", "dao#update", "fee#std")) {
      node(f, NodeKind.FUNCTION);
    }
    for (String f : List.of("notice#sms", "ch#open", "svc#open")) {
      node(f, NodeKind.FUNCTION);
    }
    for (String s : List.of("q:select", "q:update", "q:fee", "q:log", "q:insert")) {
      node(s, NodeKind.QUERY);
    }
    for (String t : List.of("table:ACC", "table:FEE", "table:LOG")) {
      node(t, NodeKind.TABLE);
    }
    node("file:layout", NodeKind.CONTAINER);
    edge("screen:list", EdgeKind.ROUTES_TO, "svc#list", "tx.code", "AC01");
    edge("svc#list", EdgeKind.CALLS, "dao#select");
    edge("dao#select", EdgeKind.EXECUTES, "q:select");
    edge("q:select", EdgeKind.READS, "table:ACC", "crud", "R", "sql.columns", "ACCT_NO,BAL");
    edge("screen:pay", EdgeKind.ROUTES_TO, "svc#pay", "tx.code", "TR01");
    edge("svc#pay", EdgeKind.CALLS, "dao#update");
    edge("dao#update", EdgeKind.EXECUTES, "q:update");
    edge("q:update", EdgeKind.WRITES, "table:ACC", "crud", "U", "sql.columns", "BAL");
    edge("svc#pay", EdgeKind.CALLS, "fee#std", "confidence", "high");
    edge("fee#std", EdgeKind.EXECUTES, "q:fee");
    edge("q:fee", EdgeKind.READS, "table:FEE", "crud", "R");
    edge("svc#pay", EdgeKind.CALLS, "notice#sms", "confidence", "low");
    edge("notice#sms", EdgeKind.EXECUTES, "q:log");
    edge("q:log", EdgeKind.WRITES, "table:LOG", "crud", "C", "sql.columns", "MSG");
    edge("screen:open", EdgeKind.ROUTES_TO, "ch#open");
    edge("ch#open", EdgeKind.ROUTES_TO, "svc#open", "mci.id", "M01");
    edge("svc#open", EdgeKind.EXECUTES, "q:insert");
    edge("q:insert", EdgeKind.WRITES, "table:ACC", "crud", "C", "sql.columns", "ACCT_NO");
    edge("ch#open", EdgeKind.DEPENDS_ON, "file:layout", "change.together", "true");
    edge("svc#open", EdgeKind.DEPENDS_ON, "file:layout", "change.together", "true");
  }

  static void node(String id, NodeKind kind) {
    NODES.add(new CodeNode(id, kind, "test", id, "src/" + id + ":1", Map.of()));
  }

  static void edge(String from, EdgeKind kind, String to, String... kv) {
    Map<String, String> attrs = new HashMap<>();
    attrs.put("location", "src/" + from + ":2");
    for (int i = 0; i + 1 < kv.length; i += 2) {
      attrs.put(kv[i], kv[i + 1]);
    }
    EDGES.add(new CodeEdge(from, to, kind, EdgeOrigin.STATIC, attrs));
  }

  static final GraphQuery Q = new GraphQuery(new CodeGraph(NODES, EDGES));

  @Test
  void 테이블_영향은_화면까지_거꾸로_가고_경로_근거를_준다() {
    ImpactResult r =
        Q.impactOf("table:ACC", QueryOptions.DEFAULT.onlyKinds(Set.of(NodeKind.ENTRYPOINT)));
    assertThat(r.ids()).containsExactly("screen:list", "screen:open", "screen:pay");
    ImpactResult.Impacted list = r.hits().get(0);
    assertThat(list.path().nodes())
        .containsExactly("screen:list", "svc#list", "dao#select", "q:select", "table:ACC");
    assertThat(list.path().hops().get(0).location()).isEqualTo("src/screen:list:2");
    assertThat(list.path().hops().get(0).transactionCode()).isEqualTo("AC01");
    assertThat(list.confidence()).isEqualTo(Confidence.HIGH);
  }

  @Test
  void 후보_엣지로만_닿는_영향은_낮음이고_신뢰도_하한으로_거른다() {
    ImpactResult all = Q.impactOf("table:LOG", QueryOptions.DEFAULT);
    assertThat(all.hits())
        .filteredOn(h -> h.id().equals("screen:pay"))
        .singleElement()
        .satisfies(h -> assertThat(h.candidate()).isTrue());
    ImpactResult sure =
        Q.impactOf("table:LOG", QueryOptions.DEFAULT.withMinConfidence(Confidence.MEDIUM));
    assertThat(sure.ids()).containsExactly("q:log", "notice#sms");
  }

  @Test
  void 높음_경로가_있으면_낮음_경로보다_먼저_고른다() {
    List<CodeEdge> edges = new ArrayList<>(EDGES);
    edges.add(new CodeEdge("screen:list", "q:log", EdgeKind.EXECUTES));
    GraphQuery q = new GraphQuery(new CodeGraph(NODES, edges));
    ImpactResult r = q.impactOf("table:LOG", QueryOptions.DEFAULT);
    assertThat(r.hits().get(0).confidence()).isEqualTo(Confidence.HIGH);
    assertThat(r.hits())
        .filteredOn(h -> h.id().equals("svc#pay"))
        .singleElement()
        .satisfies(h -> assertThat(h.confidence()).isEqualTo(Confidence.LOW));
  }

  @Test
  void 컬럼_영향은_그_컬럼을_쓰는_SQL_에서만_시작한다() {
    ImpactResult bal =
        Q.impactOfColumn(
            "table:ACC", "BAL", QueryOptions.DEFAULT.onlyKinds(Set.of(NodeKind.ENTRYPOINT)));
    assertThat(bal.ids()).containsExactlyInAnyOrder("screen:list", "screen:pay");
    ImpactResult acct =
        Q.impactOfColumn(
            "table:ACC", "ACCT_NO", QueryOptions.DEFAULT.onlyKinds(Set.of(NodeKind.ENTRYPOINT)));
    assertThat(acct.ids()).containsExactlyInAnyOrder("screen:list", "screen:open");
  }

  @Test
  void 깊이와_상한을_지킨다() {
    ImpactResult shallow = Q.impactOf("table:ACC", QueryOptions.DEFAULT.withMaxDepth(2));
    assertThat(shallow.ids()).doesNotContain("screen:list", "svc#list");
    ImpactResult limited = Q.impactOf("table:ACC", QueryOptions.DEFAULT.withLimit(2));
    assertThat(limited.hits()).hasSize(2);
    assertThat(limited.truncated()).isTrue();
    assertThat(limited.total()).isGreaterThan(2);
  }

  @Test
  void 화면에서_테이블까지_추적하고_끝점_CRUD_를_모은다() {
    TraceResult t = Q.traceFrom("screen:pay", QueryOptions.DEFAULT);
    assertThat(t.paths())
        .extracting(p -> p.nodes().get(p.nodes().size() - 1))
        .containsExactly("table:ACC", "table:FEE", "table:LOG");
    assertThat(t.endpoints())
        .extracting(e -> e.table() + ":" + e.crud() + ":" + e.confidence().label())
        .containsExactly("table:ACC:U:high", "table:FEE:R:high", "table:LOG:C:low");
    TraceResult sure =
        Q.traceFrom("screen:pay", QueryOptions.DEFAULT.withMinConfidence(Confidence.MEDIUM));
    assertThat(sure.endpoints())
        .extracting(TraceResult.Endpoint::table)
        .containsExactly("table:ACC", "table:FEE");
  }

  @Test
  void 두_노드_사이_경로() {
    TraceResult p = Q.pathsBetween("screen:open", "q:insert", QueryOptions.DEFAULT);
    assertThat(p.paths())
        .singleElement()
        .satisfies(
            f ->
                assertThat(f.nodes())
                    .containsExactly("screen:open", "ch#open", "svc#open", "q:insert"));
    assertThat(Q.pathsBetween("screen:list", "table:FEE", QueryOptions.DEFAULT).paths()).isEmpty();
  }

  @Test
  void 없는_노드는_무엇이_없는지_말한다() {
    assertThatThrownBy(() -> Q.impactOf("table:NOPE", QueryOptions.DEFAULT))
        .hasMessageContaining("table:NOPE");
  }
}
