package io.github.drsmin.sysmri.core.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.GraphDiff;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.Limited;
import io.github.drsmin.sysmri.core.store.NodeQuery;
import io.github.drsmin.sysmri.core.store.SearchHit;
import io.github.drsmin.sysmri.core.store.SnapshotInfo;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 두 스냅샷 그래프 차이(diff_snapshots, D-087): 짝짓기·줄 번호 무시·신뢰도 변화·base 고르기. */
class SnapshotDiffsTest {

  private static CodeNode node(String id, NodeKind k, String name, String loc) {
    return new CodeNode(id, k, "java", name, loc, Map.of());
  }

  private static CodeEdge edge(String from, String to, EdgeKind k, String confidence) {
    return new CodeEdge(
        from,
        to,
        k,
        EdgeOrigin.STATIC,
        confidence == null ? Map.of() : Map.of("confidence", confidence));
  }

  private static final CodeGraph BASE =
      new CodeGraph(
          List.of(
              node("jsp:/a.jsp", NodeKind.ENTRYPOINT, "a.jsp", "web/a.jsp:1"),
              node("java:A#run", NodeKind.FUNCTION, "run", "src/A.java:10"),
              node("java:A#old", NodeKind.FUNCTION, "old", "src/A.java:30"),
              node("table:T", NodeKind.TABLE, "T", "db/t.sql:1")),
          List.of(
              edge("jsp:/a.jsp", "java:A#run", EdgeKind.CALLS, "low"),
              edge("java:A#run", "java:A#old", EdgeKind.CALLS, null)));

  private static final CodeGraph HEAD =
      new CodeGraph(
          List.of(
              node("jsp:/a.jsp", NodeKind.ENTRYPOINT, "a.jsp", "web/a.jsp:1"),
              // 줄만 옮김 → 바뀜 아님
              node("java:A#run", NodeKind.FUNCTION, "run", "src/A.java:14"),
              node("table:T", NodeKind.TABLE, "T2", "db/t.sql:1"),
              node("sql:x", NodeKind.QUERY, "x", "m.xml:3")),
          List.of(
              edge("jsp:/a.jsp", "java:A#run", EdgeKind.CALLS, "high"),
              edge("java:A#run", "sql:x", EdgeKind.EXECUTES, null),
              edge("sql:x", "table:T", EdgeKind.WRITES, null)));

  @Test
  void 노드는_id_엣지는_키로_짝짓고_줄만_옮긴_것은_변화가_아니다() {
    GraphDiff d = GraphDiff.of(BASE, HEAD);
    assertThat(d.addedNodes()).extracting(CodeNode::id).containsExactly("sql:x");
    assertThat(d.removedNodes()).extracting(CodeNode::id).containsExactly("java:A#old");
    assertThat(d.changedNodes()).hasSize(1);
    assertThat(d.changedNodes().get(0).after().id()).isEqualTo("table:T");
    assertThat(d.changedNodes().get(0).what()).containsExactly("name");
    assertThat(d.addedEdges()).extracting(CodeEdge::to).containsExactly("sql:x", "table:T");
    assertThat(d.removedEdges()).extracting(CodeEdge::to).containsExactly("java:A#old");
    assertThat(d.changedEdges()).hasSize(1);
    assertThat(GraphDiff.of(BASE, BASE).isEmpty()).isTrue();
  }

  @Test
  void base_를_비우면_head_바로_앞_스냅샷과_견주고_없으면_이유를_말한다() {
    FakeStore store = new FakeStore();
    SnapshotRef v1 = new SnapshotRef("bank", "v1");
    SnapshotRef v2 = new SnapshotRef("bank", "v2");
    store.put(v1, BASE, 1);
    store.put(v2, HEAD, 2);
    SnapshotContext ctx = new SnapshotContext(store, v2, HEAD, null);
    Map<String, Object> m = SnapshotDiffs.answer(ctx, "", "", List.of(), 50);
    assertThat(m).containsEntry("available", true).containsEntry("base", "v1");
    assertThat(m.get("nodes")).isEqualTo(Map.of("added", 1, "removed", 1, "changed", 1));
    assertThat(m.get("edges")).isEqualTo(Map.of("added", 2, "removed", 1, "changed", 1));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> changed = (List<Map<String, Object>>) m.get("changedEdges");
    assertThat(changed.get(0)).containsEntry("confidence", "high");
    assertThat(changed.get(0)).containsKey("beforeConfidence");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> nodes = (List<Map<String, Object>>) m.get("changedNodes");
    assertThat(nodes.get(0)).containsEntry("before", "T");

    // 종류 거르개는 목록만 줄이고 수는 그대로
    Map<String, Object> only = SnapshotDiffs.answer(ctx, "v1", "v2", List.of("writes"), 50);
    assertThat((List<?>) only.get("addedEdges")).hasSize(1);
    assertThat((List<?>) only.get("addedNodes")).isEmpty();
    assertThat(only.get("edges")).isEqualTo(m.get("edges"));
    // 뒤집으면 추가·삭제가 바뀐다
    Map<String, Object> back = SnapshotDiffs.answer(ctx, "v2", "v1", List.of(), 1);
    assertThat(back.get("nodes")).isEqualTo(Map.of("added", 1, "removed", 1, "changed", 1));
    assertThat(back).containsEntry("truncated", true);

    assertThatThrownBy(() -> SnapshotDiffs.answer(ctx, "v9", "", List.of(), 50))
        .hasMessageContaining("v9")
        .hasMessageContaining("v1");
    assertThatThrownBy(() -> SnapshotDiffs.answer(ctx, "v1", "", List.of("NOPE"), 50))
        .hasMessageContaining("NOPE");

    SnapshotContext first = new SnapshotContext(store, v1, BASE, null);
    Map<String, Object> none = SnapshotDiffs.answer(first, "", "", List.of(), 50);
    assertThat(none).containsEntry("available", false).containsKey("hint");
    assertThat(none.get("snapshots")).isEqualTo(List.of("v1", "v2"));
  }

  /** 저장 시각을 정해 넣는 저장소(검색은 쓰지 않는다). */
  private static final class FakeStore implements GraphStore {
    private final Map<SnapshotRef, CodeGraph> graphs = new LinkedHashMap<>();
    private final Map<SnapshotRef, SnapshotInfo> infos = new LinkedHashMap<>();

    void put(SnapshotRef ref, CodeGraph g, long second) {
      graphs.put(ref, g);
      infos.put(
          ref,
          new SnapshotInfo(ref, Instant.ofEpochSecond(second), g.nodes().size(), g.edges().size()));
    }

    @Override
    public SnapshotInfo save(SnapshotRef ref, CodeGraph graph) {
      put(ref, graph, infos.size() + 1);
      return infos.get(ref);
    }

    @Override
    public Optional<CodeGraph> load(SnapshotRef ref) {
      return Optional.ofNullable(graphs.get(ref));
    }

    @Override
    public List<SnapshotInfo> snapshots(String systemId) {
      return infos.values().stream().filter(i -> i.ref().systemId().equals(systemId)).toList();
    }

    @Override
    public boolean delete(SnapshotRef ref) {
      return graphs.remove(ref) != null;
    }

    @Override
    public Limited<SearchHit> search(SnapshotRef ref, String text, int limit) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Limited<CodeNode> findNodes(SnapshotRef ref, NodeQuery query) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void close() {}
  }
}
