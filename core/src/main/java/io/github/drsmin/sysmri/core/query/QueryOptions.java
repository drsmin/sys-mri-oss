package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.Objects;
import java.util.Set;

/**
 * 질의 공통 제한(FR-20·22, NFR-13).
 *
 * @param maxDepth 따라갈 최대 홉 수
 * @param minConfidence 이보다 약한 엣지는 따라가지 않는다. 기본 {@link Confidence#LOW} = 후보까지(재현율 우선, D-018)
 * @param limit 결과 상한. 넘으면 결과에 "더 있음"이 선다
 * @param kinds 결과에 남길 노드 종류. 비면 전부
 */
public record QueryOptions(int maxDepth, Confidence minConfidence, int limit, Set<NodeKind> kinds) {

  /** 기본: 깊이 10, 후보 포함, 50개. */
  public static final QueryOptions DEFAULT = new QueryOptions(10, Confidence.LOW, 50, Set.of());

  public QueryOptions {
    Objects.requireNonNull(minConfidence, "minConfidence");
    if (maxDepth < 1 || limit < 1) {
      throw new IllegalArgumentException("maxDepth·limit 는 1 이상: " + maxDepth + ", " + limit);
    }
    kinds = Set.copyOf(kinds);
  }

  public QueryOptions withMinConfidence(Confidence c) {
    return new QueryOptions(maxDepth, c, limit, kinds);
  }

  public QueryOptions withLimit(int n) {
    return new QueryOptions(maxDepth, minConfidence, n, kinds);
  }

  public QueryOptions withMaxDepth(int d) {
    return new QueryOptions(d, minConfidence, limit, kinds);
  }

  public QueryOptions onlyKinds(Set<NodeKind> k) {
    return new QueryOptions(maxDepth, minConfidence, limit, k);
  }

  boolean keeps(NodeKind kind) {
    return kinds.isEmpty() || kinds.contains(kind);
  }
}
