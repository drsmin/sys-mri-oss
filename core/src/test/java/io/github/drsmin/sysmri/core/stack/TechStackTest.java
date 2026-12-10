package io.github.drsmin.sysmri.core.stack;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TechStackTest {

  private static CodeNode node(String category, String name, String version, String location) {
    return new CodeNode(
        "x:stack:" + category + ":" + name + "@" + version + "@" + location,
        NodeKind.CONTAINER,
        "x",
        name,
        location,
        Map.of(
            TechStack.CATEGORY, category,
            TechStack.NAME, name,
            TechStack.VERSION, version,
            TechStack.SNIPPET, "줄",
            TechStack.BASIS, "pom"));
  }

  private static final CodeGraph GRAPH =
      new CodeGraph(
          List.of(
              node("LIBRARY", "jQuery", "1.8.3", "b.jsp:7"),
              node("LANGUAGE", "Java", "1.6", "pom.xml:11"),
              node("LANGUAGE", "Java", "1.6", "b/pom.xml:11"),
              node("DBMS", "Oracle", "-", "jdbc.properties:3"),
              node("FRAMEWORK", "Spring Framework", "4.3.30.RELEASE", "pom.xml:12"),
              node("FRAMEWORK", "Spring Framework", "3.2.18.RELEASE", "old/pom.xml:12"),
              new CodeNode("file:a", NodeKind.CONTAINER, "x", "a", "a:1", Map.of())),
          List.of());

  @Test
  void 분류_순서로_묶고_버전은_숫자_순이다() {
    TechStack s = TechStack.of(GRAPH, EolTable.empty());
    assertThat(s.items())
        .extracting(StackItem::label)
        .containsExactly(
            "Java 1.6",
            "Spring Framework 3.2.18.RELEASE, 4.3.30.RELEASE",
            "Oracle",
            "jQuery 1.8.3");
    assertThat(s.find("LANGUAGE", "java").orElseThrow().evidence())
        .extracting(StackEvidence::location)
        .containsExactly("b/pom.xml:11", "pom.xml:11");
  }

  @Test
  void EOL_은_버전마다_판정한다() {
    EolTable eol =
        EolTable.parse("Spring Framework\t<5.3\tEOL\t2020-12\t4.3 이하\nOracle\t*\tLEGACY\t-\t시험\n");
    TechStack s = TechStack.of(GRAPH, eol);
    assertThat(s.find("FRAMEWORK", "Spring Framework").orElseThrow().eol())
        .extracting(EolStatus::version)
        .containsExactly("3.2.18.RELEASE", "4.3.30.RELEASE");
    assertThat(s.find("DBMS", "Oracle").orElseThrow().eol()).hasSize(1);
    assertThat(s.flagged()).hasSize(2);
  }

  @Test
  void JSON_모양은_분류_요약과_근거_상한을_갖는다() {
    Map<String, Object> m = StackMaps.stack(TechStack.of(GRAPH, EolTable.empty()), "language", 1);
    assertThat(m).containsKeys("summary", "flagged", "eolAsOf", "items");
    @SuppressWarnings("unchecked")
    Map<String, Object> item = ((List<Map<String, Object>>) m.get("items")).get(0);
    assertThat((List<?>) item.get("evidence")).hasSize(1);
    assertThat(item).containsEntry("evidenceTotal", 2);
  }
}
