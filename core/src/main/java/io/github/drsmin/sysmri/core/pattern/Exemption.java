package io.github.drsmin.sysmri.core.pattern;

/**
 * 예외 표시(FR-84 ③): 의도된 비정형이라 검토 대기열에 다시 올리지 않는다. 분류 결과는 그대로 보인다.
 *
 * @param entry 진입점 id
 * @param provenance 누가·언제·왜
 */
public record Exemption(String entry, Provenance provenance) {

  public Exemption {
    provenance = provenance == null ? Provenance.NONE : provenance;
  }
}
