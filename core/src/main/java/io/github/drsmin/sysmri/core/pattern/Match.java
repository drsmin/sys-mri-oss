package io.github.drsmin.sysmri.core.pattern;

import java.util.List;

/**
 * 관측 단계 순서 하나를 패턴 하나에 정렬한 결과(FR-82).
 *
 * @param pattern 패턴
 * @param variant 승인 변형으로 맞았으면 그 변형, 아니면 null
 * @param rate 일치율(0~100)
 * @param deviations 어긋난 단계(원래 패턴 기준 — 승인 변형이어도 무엇이 다른지 보인다)
 * @param skipped 생략한 선택 단계(감점 없음)
 */
public record Match(
    PatternDef pattern,
    Variant variant,
    int rate,
    List<Deviation> deviations,
    List<String> skipped) {

  public Match {
    deviations = List.copyOf(deviations);
    skipped = List.copyOf(skipped);
  }

  /** 필수 단계가 빠졌나(FR-83: 일치율과 상관없이 검토 대상). 승인 변형이면 아니다. */
  public boolean missingRequired() {
    return variant == null
        && deviations.stream()
            .anyMatch(d -> d.type() == Deviation.Type.MISSING || d.type() == Deviation.Type.ORDER);
  }

  /** 모든 단계가 일치(승인 변형 포함). */
  public boolean full() {
    return variant != null || (rate == 100 && deviations.isEmpty());
  }
}
