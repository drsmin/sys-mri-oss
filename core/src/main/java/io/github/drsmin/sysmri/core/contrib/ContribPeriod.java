package io.github.drsmin.sysmri.core.contrib;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

/**
 * 사람별 기여 요약(D-138)을 셀 기간. 양 끝 날짜를 포함하고(UTC 날짜), 한쪽이 null 이면 그쪽은 열려 있다. 둘 다 null 이면 이력 전체.
 *
 * @param from 시작 날짜(포함, null 이면 처음부터)
 * @param to 끝 날짜(포함, null 이면 기준 커밋까지)
 */
public record ContribPeriod(LocalDate from, LocalDate to) {

  public static final ContribPeriod ALL = new ContribPeriod(null, null);

  public ContribPeriod {
    if (from != null && to != null && to.isBefore(from)) {
      throw new IllegalArgumentException("기간의 끝(" + to + ")이 시작(" + from + ")보다 앞이다");
    }
  }

  /** 웹·MCP 인자: 비면 열린 끝. */
  public static ContribPeriod of(String from, String to) {
    return new ContribPeriod(date(from), date(to));
  }

  /**
   * CLI {@code --period 2026-01-01~2026-06-30}(한쪽 생략 가능: {@code 2026-01-01~}, {@code ~2026-06-30}).
   */
  public static ContribPeriod parse(String text) {
    if (text == null || text.isBlank()) {
      return ALL;
    }
    String t = text.strip();
    int i = t.indexOf('~');
    if (i < 0) {
      throw new IllegalArgumentException("기간은 '시작~끝' 꼴이다(예 2026-01-01~2026-06-30): " + text);
    }
    return of(t.substring(0, i), t.substring(i + 1));
  }

  private static LocalDate date(String s) {
    if (s == null || s.isBlank()) {
      return null;
    }
    try {
      return LocalDate.parse(s.strip());
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException("날짜는 yyyy-MM-dd 꼴이다: " + s);
    }
  }

  public boolean all() {
    return from == null && to == null;
  }

  /** 커밋 시각(초)이 기간 안인가. */
  public boolean contains(long epoch) {
    if (from != null && epoch < from.atStartOfDay().toEpochSecond(ZoneOffset.UTC)) {
      return false;
    }
    return to == null || epoch < to.plusDays(1).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
  }

  /** 표시: "2026-01-01 ~ 2026-06-30", 열린 끝은 실제 이력 날짜로 채운다. */
  public String label(String first, String last) {
    return (from == null ? first : from.toString()) + " ~ " + (to == null ? last : to.toString());
  }
}
