package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.List;

/**
 * 영향도 결과(FR-20·21). 신뢰도 높은 순 → 가까운 순.
 *
 * @param target 질의 대상(노드 id 또는 {@code table:X.COL})
 * @param hits 영향받는 노드
 * @param total 상한 전 개수
 * @param truncated 상한에 걸려 잘렸나
 */
public record ImpactResult(String target, List<Impacted> hits, int total, boolean truncated) {

  public ImpactResult {
    hits = List.copyOf(hits);
  }

  /**
   * 영향받는 노드 하나.
   *
   * @param id 노드 id
   * @param kind 노드 종류
   * @param name 이름
   * @param location 선언 위치
   * @param confidence 대상까지 가장 믿을 만한 경로의 신뢰도. {@link Confidence#LOW} = 후보
   * @param path 그 경로(이 노드 → … → 대상). 근거 위치는 각 홉에 있다
   */
  public record Impacted(
      String id,
      NodeKind kind,
      String name,
      String location,
      Confidence confidence,
      FlowPath path) {

    public int depth() {
      return path.length();
    }

    public boolean candidate() {
      return confidence == Confidence.LOW;
    }
  }

  /** 결과 id 목록. */
  public List<String> ids() {
    return hits.stream().map(Impacted::id).toList();
  }

  /** {@code floor} 이상 신뢰도만. */
  public List<Impacted> atLeast(Confidence floor) {
    return hits.stream().filter(h -> h.confidence().atLeast(floor)).toList();
  }
}
