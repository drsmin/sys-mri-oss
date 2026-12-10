package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * 두 그래프(스냅샷)의 차이(요구사항 §6 {@code diff_snapshots}, FR-06, D-087): 노드는 id 로, 엣지는 (출발·종류·도착) 으로 짝짓는다.
 * 양쪽에 다 있는 노드는 종류·이름·언어·파일·속성이 다를 때만 "바뀜" — 같은 파일 안 줄 번호만 옮긴 것은 변화로 보지 않는다(결과서 "지난 분석 대비"와 같은 원칙).
 * 양쪽에 다 있는 엣지는 신뢰도가 다를 때만 "바뀜". 결정론: 목록은 id·키 순.
 *
 * @param addedNodes head 에만 있는 노드
 * @param removedNodes base 에만 있는 노드
 * @param changedNodes 양쪽에 있고 바뀐 노드
 * @param addedEdges head 에만 있는 엣지
 * @param removedEdges base 에만 있는 엣지
 * @param changedEdges 양쪽에 있고 신뢰도가 바뀐 엣지
 */
public record GraphDiff(
    List<CodeNode> addedNodes,
    List<CodeNode> removedNodes,
    List<NodeChange> changedNodes,
    List<CodeEdge> addedEdges,
    List<CodeEdge> removedEdges,
    List<EdgeChange> changedEdges) {

  /**
   * 양쪽에 있는 노드의 변화.
   *
   * @param before base 쪽
   * @param after head 쪽
   * @param what 바뀐 것(kind·name·language·file·속성 키) 순서대로
   */
  public record NodeChange(CodeNode before, CodeNode after, List<String> what) {}

  /** 양쪽에 있는 엣지의 신뢰도 변화. */
  public record EdgeChange(CodeEdge before, CodeEdge after) {}

  public GraphDiff {
    addedNodes = List.copyOf(addedNodes);
    removedNodes = List.copyOf(removedNodes);
    changedNodes = List.copyOf(changedNodes);
    addedEdges = List.copyOf(addedEdges);
    removedEdges = List.copyOf(removedEdges);
    changedEdges = List.copyOf(changedEdges);
  }

  private static final Comparator<CodeEdge> EDGE_ORDER =
      Comparator.comparing(CodeEdge::from)
          .thenComparing(e -> e.kind().name())
          .thenComparing(CodeEdge::to);

  /** base → head 차이. */
  public static GraphDiff of(CodeGraph base, CodeGraph head) {
    Map<String, CodeNode> b = new TreeMap<>(base.nodes());
    Map<String, CodeNode> h = new TreeMap<>(head.nodes());
    List<CodeNode> added = new ArrayList<>();
    List<CodeNode> removed = new ArrayList<>();
    List<NodeChange> changed = new ArrayList<>();
    h.forEach(
        (id, n) -> {
          CodeNode old = b.get(id);
          if (old == null) {
            added.add(n);
          } else {
            List<String> what = what(old, n);
            if (!what.isEmpty()) {
              changed.add(new NodeChange(old, n, what));
            }
          }
        });
    b.forEach(
        (id, n) -> {
          if (!h.containsKey(id)) {
            removed.add(n);
          }
        });
    Map<CodeEdge.Key, CodeEdge> be = edges(base);
    Map<CodeEdge.Key, CodeEdge> he = edges(head);
    List<CodeEdge> addedE = new ArrayList<>();
    List<CodeEdge> removedE = new ArrayList<>();
    List<EdgeChange> changedE = new ArrayList<>();
    he.forEach(
        (k, e) -> {
          CodeEdge old = be.get(k);
          if (old == null) {
            addedE.add(e);
          } else if (Confidence.of(old) != Confidence.of(e)) {
            changedE.add(new EdgeChange(old, e));
          }
        });
    be.forEach(
        (k, e) -> {
          if (!he.containsKey(k)) {
            removedE.add(e);
          }
        });
    addedE.sort(EDGE_ORDER);
    removedE.sort(EDGE_ORDER);
    changedE.sort(Comparator.comparing(EdgeChange::after, EDGE_ORDER));
    return new GraphDiff(added, removed, changed, addedE, removedE, changedE);
  }

  /** 같은 키 엣지가 여럿이면 첫 것(그래프가 이미 키로 합친다). */
  private static Map<CodeEdge.Key, CodeEdge> edges(CodeGraph g) {
    Map<CodeEdge.Key, CodeEdge> m = new LinkedHashMap<>();
    for (CodeEdge e : g.edges()) {
      m.putIfAbsent(e.key(), e);
    }
    return m;
  }

  private static List<String> what(CodeNode a, CodeNode b) {
    List<String> w = new ArrayList<>();
    if (a.kind() != b.kind()) {
      w.add("kind");
    }
    if (!a.name().equals(b.name())) {
      w.add("name");
    }
    if (!a.language().equals(b.language())) {
      w.add("language");
    }
    if (!file(a.location()).equals(file(b.location()))) {
      w.add("file");
    }
    Set<String> keys = new java.util.TreeSet<>(a.attributes().keySet());
    keys.addAll(b.attributes().keySet());
    for (String k : keys) {
      if (!LINE_ATTRS.contains(k)
          && !Objects.equals(a.attributes().get(k), b.attributes().get(k))) {
        w.add(k);
      }
    }
    return w;
  }

  /** 줄 번호를 담는 속성 — 줄만 옮긴 것은 변화로 보지 않는다. */
  private static final Set<String> LINE_ATTRS = Set.of("line", "end.line", "location");

  /** {@code 파일:줄} 의 파일. */
  static String file(String location) {
    int c = location.lastIndexOf(':');
    return c > 0 && location.substring(c + 1).chars().allMatch(Character::isDigit)
        ? location.substring(0, c)
        : location;
  }

  /** 종류별 수: 노드는 NodeKind, 엣지는 EdgeKind 이름 → [추가, 삭제, 바뀜]. 이름 순. */
  public Map<String, int[]> nodeCounts() {
    Map<String, int[]> m = new TreeMap<>();
    addedNodes.forEach(n -> m.computeIfAbsent(n.kind().name(), k -> new int[3])[0]++);
    removedNodes.forEach(n -> m.computeIfAbsent(n.kind().name(), k -> new int[3])[1]++);
    changedNodes.forEach(c -> m.computeIfAbsent(c.after().kind().name(), k -> new int[3])[2]++);
    return m;
  }

  /** 엣지 종류별 [추가, 삭제, 바뀜]. */
  public Map<String, int[]> edgeCounts() {
    Map<String, int[]> m = new TreeMap<>();
    addedEdges.forEach(e -> m.computeIfAbsent(e.kind().name(), k -> new int[3])[0]++);
    removedEdges.forEach(e -> m.computeIfAbsent(e.kind().name(), k -> new int[3])[1]++);
    changedEdges.forEach(c -> m.computeIfAbsent(c.after().kind().name(), k -> new int[3])[2]++);
    return m;
  }

  public boolean isEmpty() {
    return addedNodes.isEmpty()
        && removedNodes.isEmpty()
        && changedNodes.isEmpty()
        && addedEdges.isEmpty()
        && removedEdges.isEmpty()
        && changedEdges.isEmpty();
  }
}
