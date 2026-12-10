package io.github.drsmin.sysmri.core.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 분석이 끊긴 곳(list_unresolved, D-085): 후보·모호·테이블 없는 SQL·막힌 화면·전문 길이 어긋남. */
class UnresolvedTest {

  static final GraphQuery Q =
      new GraphQuery(
          new CodeGraph(
              List.of(
                  node("screen:ok", NodeKind.ENTRYPOINT, Map.of()),
                  node("screen:dead", NodeKind.ENTRYPOINT, Map.of()),
                  node("svc#a", NodeKind.FUNCTION, Map.of()),
                  node("impl1#run", NodeKind.FUNCTION, Map.of()),
                  node("impl2#run", NodeKind.FUNCTION, Map.of()),
                  node("u#over", NodeKind.FUNCTION, Map.of()),
                  node("u#over2", NodeKind.FUNCTION, Map.of()),
                  node(
                      "q:seq",
                      NodeKind.QUERY,
                      Map.of("sql.type", "SELECT", "text.sql", "SELECT SEQ_A.NEXTVAL FROM DUAL")),
                  node("q:ins", NodeKind.QUERY, Map.of("sql.type", "INSERT")),
                  node("layout:L", NodeKind.TYPE, Map.of()),
                  node("table:A", NodeKind.TABLE, Map.of())),
              List.of(
                  edge("screen:ok", EdgeKind.ROUTES_TO, "svc#a", Map.of()),
                  edge(
                      "svc#a",
                      EdgeKind.CALLS,
                      "impl2#run",
                      Map.of(
                          "confidence",
                          "low",
                          "java.dispatch",
                          "candidate",
                          "java.via",
                          "Api#run",
                          "java.bean.ref",
                          "apiBean")),
                  edge(
                      "svc#a",
                      EdgeKind.CALLS,
                      "impl1#run",
                      Map.of(
                          "confidence",
                          "low",
                          "java.dispatch",
                          "candidate",
                          "java.via",
                          "Api#run",
                          "java.bean.ref",
                          "apiBean")),
                  edge("svc#a", EdgeKind.CALLS, "u#over", Map.of("java.resolution", "ambiguous")),
                  edge("svc#a", EdgeKind.CALLS, "u#over2", Map.of("java.resolution", "ambiguous")),
                  edge("svc#a", EdgeKind.EXECUTES, "q:seq", Map.of()),
                  edge("svc#a", EdgeKind.EXECUTES, "q:ins", Map.of()),
                  edge("q:ins", EdgeKind.WRITES, "table:A", Map.of()),
                  edge(
                      "svc#a",
                      EdgeKind.DEPENDS_ON,
                      "layout:L",
                      Map.of("telegram.mismatch", "필드 2: 코드 10 · 레이아웃 8")))));

  @Test
  void 다섯_갈래를_결정적_순서로_모은다() {
    assertThat(Unresolved.of(Q))
        .extracting(i -> i.kind() + "|" + i.node() + "|" + i.targets())
        .containsExactly(
            "candidate|svc#a|[impl1#run, impl2#run]",
            "ambiguous|svc#a|[u#over, u#over2]",
            "sql|q:seq|[]",
            "entry|screen:dead|[]",
            "telegram|svc#a|[layout:L]");
    List<Unresolved.Item> items = Unresolved.of(Q);
    assertThat(items.get(0).reason())
        .isEqualTo("주입 설정 ref 'apiBean' 를 소스에서 못 찾아 구현 2개를 후보로 이음 (Api#run)");
    assertThat(items.get(1).reason()).isEqualTo("같은 이름 메서드(오버로드) 2개 중 하나로 정하지 못함");
    assertThat(items.get(2).reason()).isEqualTo("시퀀스 SEQ_A");
    assertThat(items.get(4).reason()).contains("필드 2: 코드 10 · 레이아웃 8");
    assertThat(items).allSatisfy(i -> assertThat(i.location()).contains(":"));
  }

  @Test
  void 갈래로_고르고_상한으로_자르며_counts_는_전체다() {
    Map<String, Object> m = Unresolved.map(Q, Set.of("sql", "entry"), 1);
    assertThat(m.get("total")).isEqualTo(2);
    assertThat(m.get("truncated")).isEqualTo(true);
    assertThat((List<?>) m.get("items")).hasSize(1);
    assertThat(m.get("counts"))
        .isEqualTo(Map.of("candidate", 1, "ambiguous", 1, "sql", 1, "entry", 1, "telegram", 1));
    assertThat(Unresolved.kind(" SQL ")).isEqualTo("sql");
    assertThatThrownBy(() -> Unresolved.kind("nope")).hasMessageContaining("candidate");
  }

  private static CodeNode node(String id, NodeKind kind, Map<String, String> attrs) {
    return new CodeNode(id, kind, "test", id, "src/" + id + ":1", attrs);
  }

  private static CodeEdge edge(String from, EdgeKind kind, String to, Map<String, String> attrs) {
    Map<String, String> a = new java.util.HashMap<>(attrs);
    a.put("location", "src/" + from + ":2");
    return new CodeEdge(from, to, kind, EdgeOrigin.STATIC, a);
  }
}
