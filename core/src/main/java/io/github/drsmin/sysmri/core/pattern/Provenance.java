package io.github.drsmin.sysmri.core.pattern;

/**
 * 사람 검토 기록(FR-84): 누가·언제·왜. 기본 묶음처럼 사람이 쓴 결정이 아니면 셋 다 빈 문자열.
 *
 * @param by 검토자
 * @param at 시각(ISO-8601)
 * @param why 사유
 */
public record Provenance(String by, String at, String why) {

  /** 기록 없음. */
  public static final Provenance NONE = new Provenance("", "", "");

  public Provenance {
    by = by == null ? "" : by;
    at = at == null ? "" : at;
    why = why == null ? "" : why;
  }
}
