package io.github.drsmin.sysmri.core.query;

import java.util.ArrayList;
import java.util.List;

/**
 * 노드에서 노드로 가는 경로 하나와 그 신뢰도(가장 약한 홉).
 *
 * @param hops 순서대로의 홉. 비어 있으면 출발점이 곧 도착점
 * @param confidence 경로 신뢰도
 */
public record FlowPath(List<Hop> hops, Confidence confidence) {

  public FlowPath {
    hops = List.copyOf(hops);
  }

  static FlowPath of(List<Hop> hops) {
    Confidence c = Confidence.HIGH;
    for (Hop h : hops) {
      c = c.min(h.confidence());
    }
    return new FlowPath(hops, c);
  }

  /** 지나는 노드 id(출발점 포함). */
  public List<String> nodes() {
    List<String> out = new ArrayList<>();
    if (!hops.isEmpty()) {
      out.add(hops.get(0).from());
    }
    hops.forEach(h -> out.add(h.to()));
    return out;
  }

  /** 홉 수. */
  public int length() {
    return hops.size();
  }

  /** 후보 경로인가(낮음 신뢰도 홉이 끼었다). */
  public boolean candidate() {
    return confidence == Confidence.LOW;
  }
}
