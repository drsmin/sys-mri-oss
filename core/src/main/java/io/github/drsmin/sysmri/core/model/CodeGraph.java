package io.github.drsmin.sysmri.core.model;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 불변 코드 그래프. 언어 플러그인이 만들고 소비자(mcp·web·agent)가 읽는다. */
public final class CodeGraph {

  private final Map<String, CodeNode> nodes;
  private final List<CodeEdge> edges;

  public CodeGraph(List<CodeNode> nodes, List<CodeEdge> edges) {
    Map<String, CodeNode> byId = new LinkedHashMap<>();
    for (CodeNode node : nodes) {
      if (byId.putIfAbsent(node.id(), node) != null) {
        throw new IllegalArgumentException("중복 노드 id: " + node.id());
      }
    }
    Set<CodeEdge.Key> keys = new HashSet<>();
    for (CodeEdge edge : edges) {
      if (!byId.containsKey(edge.from()) || !byId.containsKey(edge.to())) {
        throw new IllegalArgumentException("없는 노드를 가리키는 엣지: " + edge);
      }
      if (!keys.add(edge.key())) {
        throw new IllegalArgumentException("중복 엣지(from·kind·to): " + edge.key());
      }
    }
    this.nodes = Collections.unmodifiableMap(byId);
    this.edges = List.copyOf(edges);
  }

  public Map<String, CodeNode> nodes() {
    return nodes;
  }

  public List<CodeEdge> edges() {
    return edges;
  }

  /**
   * 영향도: {@code targetId} 를 바꾸면 영향받는 노드들(엣지를 거꾸로 따라간 모든 노드).
   *
   * <p>예: 테이블 → 그 테이블을 쓰는 SQL → 그 SQL 을 실행하는 메서드 → … → 화면.
   */
  public Set<String> impactOf(String targetId) {
    Set<String> seen = new LinkedHashSet<>();
    Deque<String> queue = new ArrayDeque<>();
    queue.add(targetId);
    while (!queue.isEmpty()) {
      String current = queue.poll();
      for (CodeEdge edge : edges) {
        if (edge.to().equals(current) && seen.add(edge.from())) {
          queue.add(edge.from());
        }
      }
    }
    return seen;
  }
}
