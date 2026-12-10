package io.github.drsmin.sysmri.agent;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 문자열 속 실행 시각 가림(D-032). 응답 본문·전문 필드·{@code TO_CHAR(SYSDATE)} 처럼 문자열로 찍힌 시각도 거래가 도는 동안의 순간이면 {@code
 * <실행 시각 형식>} 으로 바꾼다 — 형식은 남긴다(원본 {@code yyyyMMddHHmmss} 를 새 코드가 ISO 로 내면 채널이 못 읽으니 다르게 본다).
 *
 * <p>찾는 모양: 숫자만 {@code yyyyMMdd}·{@code yyyyMMddHHmmss}·{@code yyyyMMddHHmmssSSS}(앞뒤가 숫자가 아닐 때),
 * 구분자 날짜 {@code yyyy-MM-dd}·{@code yyyy/MM/dd}·{@code yyyy.MM.dd}(+ 공백 시각 {@code HH:mm[:ss][.f]}),
 * ISO({@code T} 시각, 초·소수·오프셋은 있든 없든 한 형식 — {@code LocalDateTime.toString} 은 0 인 초를 뺀다), {@code
 * Date.toString}. 시간대 없는 값은 시스템 시간대. 값이 가진 정밀도(일·분·초)로 내린 창에 들면 가린다. 날짜만 있는 값은 거래일이면 가린다 — 그날 날짜와
 * 같은 8자리 숫자도 가려지는 대가.
 */
final class TimeText {

  private static final Pattern DIGITS = Pattern.compile("(?<!\\d)(\\d{17}|\\d{14}|\\d{8})(?!\\d)");
  private static final Pattern SEPARATED =
      Pattern.compile(
          "(?<!\\d)(\\d{4})([-/.])(\\d{2})\\2(\\d{2})"
              + "(?:([ T])(\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,9}))?)?(Z|[+-]\\d{2}:\\d{2})?)?(?!\\d)");
  private static final Pattern DATE_TO_STRING =
      Pattern.compile(
          "[A-Z][a-z]{2} [A-Z][a-z]{2} \\d{2} \\d{2}:\\d{2}:\\d{2} [A-Za-z+\\-0-9:]{1,9} \\d{4}");

  /** 값 전체가 시각만({@code HHmmss}·{@code HH:mm:ss}) — 감사 컬럼 {@code REG_TM} 처럼 날짜와 따로 찍는 시각(D-097). */
  private static final Pattern TIME_ONLY = Pattern.compile("(\\d{2}):?(\\d{2}):?(\\d{2})");

  private TimeText() {}

  /**
   * 시각만 든 값: 거래가 도는 동안(초 단위 창, 그날 또는 다음날)의 시각이면 가린다. 값 전체가 그 모양일 때만 본다 — 숫자 여섯 자리가 우연히 실행 시각과 같을
   * 확률은 창 몇 초 만큼이다.
   */
  private static String timeOnly(String s, Instant since, Instant to) {
    java.util.regex.Matcher m = TIME_ONLY.matcher(s);
    if (!m.matches()
        || (s.length() != 6 && s.length() != 8)
        || (s.length() == 8 && s.charAt(2) != ':')) {
      return s;
    }
    try {
      java.time.LocalTime t =
          java.time.LocalTime.of(
              Integer.parseInt(m.group(1)),
              Integer.parseInt(m.group(2)),
              Integer.parseInt(m.group(3)));
      ZoneId z = ZoneId.systemDefault();
      for (LocalDate d :
          new java.util.LinkedHashSet<LocalDate>(
              java.util.Arrays.asList(day(since, z), day(to, z)))) {
        if (holds(local(d.atTime(t)), ChronoUnit.SECONDS, since, to)) {
          return mark(s.length() == 6 ? "HHmmss" : "HH:mm:ss");
        }
      }
      return s;
    } catch (DateTimeException e) {
      return s;
    }
  }

  /** 창 안의 시각을 가린 문자열. 하나도 없으면 같은 문자열. */
  static String mask(String s, Instant since, Instant to) {
    if (s != null && TIME_ONLY.matcher(s).matches()) {
      return timeOnly(s, since, to);
    }
    if (s == null || s.length() < 8) {
      return s;
    }
    String out = replace(s, DATE_TO_STRING, m -> dateToString(m, since, to));
    out = replace(out, SEPARATED, m -> separated(m, since, to));
    return replace(out, DIGITS, m -> digits(m, since, to));
  }

  private interface Rule {
    /** 가린 표지, 시각이 아니거나 창 밖이면 null. */
    String apply(Matcher m);
  }

  private static String replace(String s, Pattern p, Rule rule) {
    Matcher m = p.matcher(s);
    StringBuilder out = new StringBuilder();
    int last = 0;
    while (m.find()) {
      String mark = rule.apply(m);
      if (mark != null) {
        out.append(s, last, m.start()).append(mark);
        last = m.end();
      }
    }
    return last == 0 ? s : out.append(s, last, s.length()).toString();
  }

  private static String mark(String format) {
    return DbState.NOW.substring(0, DbState.NOW.length() - 1) + " " + format + ">";
  }

  private static String digits(Matcher m, Instant since, Instant to) {
    String v = m.group(1);
    try {
      if (v.length() == 8) {
        LocalDate d = LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE);
        return onDay(d, since, to) ? mark("yyyyMMdd") : null;
      }
      String format = v.length() == 14 ? "yyyyMMddHHmmss" : "yyyyMMddHHmmssSSS";
      LocalDateTime t =
          LocalDateTime.parse(v, DateTimeFormatter.ofPattern(format.replace("yyyy", "uuuu")));
      return holds(local(t), v.length() == 14 ? ChronoUnit.SECONDS : ChronoUnit.MILLIS, since, to)
          ? mark(format)
          : null;
    } catch (DateTimeException e) {
      return null;
    }
  }

  private static String separated(Matcher m, Instant since, Instant to) {
    String sep = m.group(2);
    String date = "yyyy" + sep + "MM" + sep + "dd";
    try {
      LocalDate d =
          LocalDate.of(
              Integer.parseInt(m.group(1)),
              Integer.parseInt(m.group(3)),
              Integer.parseInt(m.group(4)));
      if (m.group(5) == null) {
        return onDay(d, since, to) ? mark(date) : null;
      }
      return timed(m, d, date, since, to);
    } catch (DateTimeException | NumberFormatException e) {
      return null;
    }
  }

  /** 구분자 날짜 뒤에 시각이 붙은 값. */
  private static String timed(Matcher m, LocalDate d, String date, Instant since, Instant to) {
    boolean iso = "T".equals(m.group(5));
    String offset = m.group(10);
    if (!iso && offset != null) {
      return null; // 공백 시각 뒤 오프셋은 흔한 출력이 아니다 — 가리지 않는다
    }
    boolean seconds = m.group(8) != null;
    int sec = seconds ? Integer.parseInt(m.group(8)) : 0;
    int nano = m.group(9) == null ? 0 : Integer.parseInt((m.group(9) + "00000000").substring(0, 9));
    LocalDateTime t =
        d.atTime(Integer.parseInt(m.group(6)), Integer.parseInt(m.group(7)), sec, nano);
    Instant at = offset == null ? local(t) : OffsetDateTime.parse(t + offset).toInstant();
    if (!holds(at, seconds ? ChronoUnit.SECONDS : ChronoUnit.MINUTES, since, to)) {
      return null;
    }
    if (iso) {
      return mark("ISO-8601");
    }
    return mark(date + " " + (!seconds ? "HH:mm" : m.group(9) == null ? "HH:mm:ss" : "HH:mm:ss.f"));
  }

  private static String dateToString(Matcher m, Instant since, Instant to) {
    SimpleDateFormat f = new SimpleDateFormat("EEE MMM dd HH:mm:ss zzz yyyy", Locale.US);
    f.setLenient(false);
    ParsePosition pos = new ParsePosition(0);
    Date d = f.parse(m.group(), pos);
    if (d == null || pos.getIndex() != m.group().length()) {
      return null;
    }
    return holds(d.toInstant(), ChronoUnit.SECONDS, since, to) ? mark("Date.toString") : null;
  }

  private static Instant local(LocalDateTime t) {
    return t.atZone(ZoneId.systemDefault()).toInstant();
  }

  /** {@code at} 은 {@code unit} 으로 내린 값이다 — 창의 시작도 같이 내려 비교한다. */
  private static boolean holds(Instant at, ChronoUnit unit, Instant since, Instant to) {
    Instant from =
        unit == ChronoUnit.MINUTES
            ? since.atZone(ZoneId.systemDefault()).truncatedTo(unit).toInstant()
            : since.truncatedTo(unit);
    return !at.isBefore(from) && !at.isAfter(to);
  }

  private static boolean onDay(LocalDate d, Instant since, Instant to) {
    ZoneId z = ZoneId.systemDefault();
    return !d.isBefore(day(since, z)) && !d.isAfter(day(to, z));
  }

  /** 그 순간의 날짜(Java 8 에 LocalDate.ofInstant 가 없다 — AS-IS 회귀 테스트에도 실린다, D-098). */
  private static LocalDate day(Instant at, ZoneId z) {
    return at.atZone(z).toLocalDate();
  }
}
