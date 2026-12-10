package io.github.drsmin.sysmri.core.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CodeGraphTest {

  private static CodeNode node(String id, NodeKind kind) {
    return new CodeNode(id, kind, "test", id, "test:1", Map.of());
  }

  @Test
  void 테이블을_바꾸면_화면까지_거꾸로_영향을_찾는다() {
    CodeGraph graph =
        new CodeGraph(
            List.of(
                node("screen", NodeKind.ENTRYPOINT),
                node("service", NodeKind.FUNCTION),
                node("sql", NodeKind.QUERY),
                node("table", NodeKind.TABLE),
                node("other", NodeKind.FUNCTION)),
            List.of(
                new CodeEdge("screen", "service", EdgeKind.CALLS),
                new CodeEdge("service", "sql", EdgeKind.EXECUTES),
                new CodeEdge("sql", "table", EdgeKind.WRITES)));

    assertThat(graph.impactOf("table")).containsExactly("sql", "service", "screen");
  }

  @Test
  void 없는_노드를_가리키는_엣지는_거부한다() {
    assertThatThrownBy(
            () ->
                new CodeGraph(
                    List.of(node("a", NodeKind.FUNCTION)),
                    List.of(new CodeEdge("a", "missing", EdgeKind.CALLS))))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
