package io.github.drsmin.sysmri.core.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GraphDumpTest {

  @Test
  void 정렬하고_값의_탭과_줄바꿈을_이스케이프한다() {
    CodeGraph graph =
        new CodeGraph(
            List.of(
                new CodeNode(
                    "b", NodeKind.QUERY, "sql", "B", "x.xml:2", Map.of("text.sql", "SELECT\n\t1")),
                new CodeNode(
                    "a", NodeKind.FUNCTION, "java", "A", "A.java:1", Map.of("z", "1", "a", "2"))),
            List.of(new CodeEdge("a", "b", EdgeKind.EXECUTES)));

    assertThat(GraphDump.of(graph))
        .isEqualTo(
            "N\ta\tFUNCTION\tjava\tA\tA.java:1\ta=2\u001fz=1\n"
                + "N\tb\tQUERY\tsql\tB\tx.xml:2\ttext.sql=SELECT\\n\\t1\n"
                + "E\ta\tEXECUTES\tb\tSTATIC\t\n");
  }

  @Test
  void 같은_from_kind_to_엣지는_한_번만_받는다() {
    List<CodeNode> nodes =
        List.of(
            new CodeNode("a", NodeKind.FUNCTION, "java", "a", "A.java:1", Map.of()),
            new CodeNode("b", NodeKind.FUNCTION, "java", "b", "B.java:1", Map.of()));

    assertThatThrownBy(
            () ->
                new CodeGraph(
                    nodes,
                    List.of(
                        new CodeEdge("a", "b", EdgeKind.CALLS),
                        new CodeEdge("a", "b", EdgeKind.CALLS, EdgeOrigin.RUNTIME, Map.of()))))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
