package io.github.drsmin.sysmri.core.mri;

import java.util.Locale;

/**
 * 결과서 분량(D-100). 큰 시스템은 거래·API 마다 한 줄씩 늘어놓으면 PDF 가 수십 쪽이 되어 읽히지 않는다 — 본문은 업무 묶음 집계와 상위 몇 건만 싣고, 거래별
 * 전체 목록은 xlsx·md 시트로 보낸다.
 *
 * <ul>
 *   <li>{@link #FULL}: 지금까지의 결과서 그대로(표마다 행 상한까지).
 *   <li>{@link #STANDARD}: 요약을 앞에, 거래별 표는 업무 묶음 집계 + 상위 {@link #TOP}건. 전체는 xlsx·md.
 *   <li>{@link #SUMMARY}: 개요·종합 소견·기술 스택 요약·부록만(임원 보고용 몇 쪽).
 * </ul>
 *
 * {@code auto} 는 거래가 {@link #AUTO_FULL_MAX} 건 이하면 FULL, 넘으면 STANDARD 다 — 작은 시스템 결과서는 바이트까지 그대로다.
 */
public enum MriDetail {
  SUMMARY,
  STANDARD,
  FULL;

  /** 간추린 표의 본문 행 수. */
  public static final int TOP = 10;

  /** auto 가 FULL 로 남는 거래 수 상한. */
  public static final int AUTO_FULL_MAX = 30;

  /** 거래별 표를 간추리나(STANDARD·SUMMARY). */
  public boolean brief() {
    return this != FULL;
  }

  /**
   * {@code auto}·{@code summary}·{@code standard}·{@code full}(대소문자 무시, 비면 auto). auto 는 거래 수로 정한다.
   *
   * @throws IllegalArgumentException 모르는 값
   */
  public static MriDetail resolve(String value, int transactions) {
    String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    return switch (v) {
      case "", "auto" -> transactions > AUTO_FULL_MAX ? STANDARD : FULL;
      case "summary" -> SUMMARY;
      case "standard" -> STANDARD;
      case "full" -> FULL;
      default ->
          throw new IllegalArgumentException("detail 은 auto·summary·standard·full 중 하나: " + value);
    };
  }

  /** xlsx·md 는 전체 표가 목적이라 SUMMARY 도 STANDARD 로 만든다(집계 시트 + 전체 시트). */
  public MriDetail forSheets() {
    return this == SUMMARY ? STANDARD : this;
  }
}
