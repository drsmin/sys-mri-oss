package io.github.drsmin.sysmri.core.pattern;

import java.util.List;

/**
 * 승인된 변형(FR-84 ①): 이 단계 순서는 {@code patternId} 의 허용 변형이다. 관측 단계 순서가 정확히 같을 때만 적용된다.
 *
 * @param patternId 원래 패턴 id
 * @param stages 승인한 단계 순서(관측 그대로)
 * @param entry 승인할 때 본 진입점(기록용 — 다른 진입점의 같은 순서에도 적용된다)
 * @param provenance 누가·언제·왜
 */
public record Variant(String patternId, List<String> stages, String entry, Provenance provenance) {

  public Variant {
    stages = List.copyOf(stages);
    entry = entry == null ? "" : entry;
    provenance = provenance == null ? Provenance.NONE : provenance;
  }
}
