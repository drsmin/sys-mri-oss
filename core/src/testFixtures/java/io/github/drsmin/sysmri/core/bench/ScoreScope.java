package io.github.drsmin.sysmri.core.bench;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 채점 범위: 분석기가 지금 만드는 것만 정밀도·재현율을 매기고, 나머지는 "미구현" 으로 따로 센다.
 *
 * @param nodeKinds 채점하는 노드 종류
 * @param edgeKinds 채점하는 엣지 종류
 * @param idPrefix 채점하는 노드·엣지 끝점의 id 접두(예 {@code java:}). 다른 접두는 미구현으로 본다
 * @param uncounted 정답셋 규칙상 세지 않는 대상 노드(단순 접근자·생성자 등) — 이 노드로 가는 엣지는 오탐으로도 세지 않는다
 * @param pending 아직 안 만드는 엣지 종류별 설명(보고서에 그대로 나온다)
 */
public record ScoreScope(
    Set<NodeKind> nodeKinds,
    Set<EdgeKind> edgeKinds,
    String idPrefix,
    Predicate<CodeNode> uncounted,
    Map<EdgeKind, String> pending) {

  public ScoreScope {
    nodeKinds = Set.copyOf(nodeKinds);
    edgeKinds = Set.copyOf(edgeKinds);
    pending = Map.copyOf(pending);
  }

  boolean covers(EdgeKind kind, String from, String to) {
    return edgeKinds.contains(kind) && from.startsWith(idPrefix) && to.startsWith(idPrefix);
  }

  boolean covers(NodeKind kind, String id) {
    return nodeKinds.contains(kind) && id.startsWith(idPrefix);
  }
}
