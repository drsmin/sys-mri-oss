package io.github.drsmin.sysmri.core.batch;

import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실행 시각 하나(D-121): cron 식(유닉스 5칸·Spring 6칸·Quartz 6·7칸·{@code @daily} 같은 줄임) 또는 고정 간격. 하루 1440분 중
 * 도는 분과 요일(일=0 … 토=6)을 낸다. 날짜 칸(일·월·L·W·#)은 "어느 날엔가 돈다" 로 보고 시각표는 하루 단위로 그린다.
 *
 * @param text 원래 식(간격이면 사람 말)
 * @param minutes 하루 중 도는 분(0~1439)
 * @param perMinute 한 분 안에 도는 횟수(초 칸, 보통 1)
 * @param days 도는 요일(일=0 … 토=6). 날짜 칸으로만 정한 식이면 7요일 모두
 * @param dates 날짜·달 칸 사람 말(매일이면 빈 문자열)
 * @param every 고정 간격 초(cron 이면 0)
 * @param error 해석하지 못한 까닭(되면 빈 문자열)
 */
public record Cron(
    String text,
    BitSet minutes,
    int perMinute,
    BitSet days,
    String dates,
    long every,
    String error) {

  public static final int DAY = 1440;

  private static final Map<String, String> MACROS =
      Map.of(
          "@yearly", "0 0 1 1 *",
          "@annually", "0 0 1 1 *",
          "@monthly", "0 0 1 * *",
          "@weekly", "0 0 * * 0",
          "@daily", "0 0 * * *",
          "@midnight", "0 0 * * *",
          "@hourly", "0 * * * *");

  private static final List<String> MONTHS =
      List.of("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC");
  private static final List<String> DOWS = List.of("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT");
  private static final String[] DOW_KO = {"일", "월", "화", "수", "목", "금", "토"};
  private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{|#\\{");

  public Cron {
    minutes = (BitSet) minutes.clone();
    days = (BitSet) days.clone();
  }

  public boolean ok() {
    return error.isEmpty();
  }

  /** 하루 도는 횟수. */
  public long perDay() {
    return (long) minutes.cardinality() * Math.max(1, perMinute);
  }

  /** 가장 짧은 실행 간격(분). 하루 한 번이면 1440. */
  public int gapMinutes() {
    if (every > 0) {
      return (int) Math.max(1, every / 60);
    }
    int n = minutes.cardinality();
    if (n == 0) {
      return DAY;
    }
    if (perMinute > 1) {
      return 1;
    }
    int best = DAY;
    int first = minutes.nextSetBit(0);
    int prev = first;
    for (int m = minutes.nextSetBit(first + 1); m >= 0; m = minutes.nextSetBit(m + 1)) {
      best = Math.min(best, m - prev);
      prev = m;
    }
    return Math.min(best, DAY - prev + first);
  }

  /** 고정 간격(초). */
  public static Cron every(long seconds, String text) {
    BitSet m = new BitSet(DAY);
    long step = Math.max(1, seconds / 60);
    if (seconds <= 0) {
      return error(text, "간격이 0 이하다");
    }
    for (long i = 0; i < DAY; i += step) {
      m.set((int) i);
    }
    BitSet d = new BitSet(7);
    d.set(0, 7);
    int per = seconds < 60 ? (int) Math.max(1, 60 / seconds) : 1;
    return new Cron(text, m, per, d, "", seconds, "");
  }

  static Cron error(String text, String why) {
    return new Cron(text, new BitSet(DAY), 1, new BitSet(7), "", 0, why);
  }

  /** 자리 표시자({@code ${…}})가 남은 식인가. */
  public static boolean unresolved(String text) {
    return PLACEHOLDER.matcher(text).find();
  }

  /**
   * cron 식을 읽는다.
   *
   * @param quartz 요일 1=일(Quartz). false 면 0·7=일(유닉스·Spring)
   */
  public static Cron parse(String raw, boolean quartz) {
    String text = raw == null ? "" : raw.trim();
    if (text.isEmpty()) {
      return error(text, "빈 식");
    }
    if (unresolved(text)) {
      return error(text, "자리 표시자를 풀지 못했다");
    }
    String expr = MACROS.getOrDefault(text.toLowerCase(Locale.ROOT), text);
    if (expr.startsWith("@")) {
      return error(text, "모르는 줄임: " + expr);
    }
    String[] f = expr.split("\\s+");
    String[] c = six(f);
    if (c == null) {
      return error(text, "칸 수가 5·6·7 이 아니다(" + f.length + "칸)");
    }
    try {
      BitSet s = field(c[0], 0, 59, null, false);
      BitSet m = minutes(field(c[2], 0, 23, null, false), field(c[1], 0, 59, null, false));
      boolean noDay =
          dayField(c[3], 1, 31, null).isEmpty() || dayField(c[4], 1, 12, MONTHS).isEmpty();
      BitSet dw = dow(c[5], quartz);
      if (m.isEmpty() || s.isEmpty() || noDay || dw.isEmpty()) {
        return error(text, "도는 때가 없다");
      }
      return new Cron(text, m, s.cardinality(), dw, dates(c[3], c[4], dw, c[5]), 0, "");
    } catch (IllegalArgumentException e) {
      return error(text, e.getMessage());
    }
  }

  /** 칸을 초·분·시·날·달·요일 여섯으로 맞춘다. 5칸은 초 0, 7칸은 해를 버린다. 칸 수가 틀리면 null. */
  private static String[] six(String[] f) {
    if (f.length == 5) {
      return new String[] {"0", f[0], f[1], f[2], f[3], f[4]};
    }
    if (f.length == 6 || f.length == 7) {
      return java.util.Arrays.copyOf(f, 6);
    }
    return null;
  }

  private static BitSet minutes(BitSet h, BitSet mi) {
    BitSet m = new BitSet(DAY);
    for (int hh = h.nextSetBit(0); hh >= 0; hh = h.nextSetBit(hh + 1)) {
      for (int mm = mi.nextSetBit(0); mm >= 0; mm = mi.nextSetBit(mm + 1)) {
        m.set(hh * 60 + mm);
      }
    }
    return m;
  }

  private static boolean any(String s) {
    return s.equals("*") || s.equals("?");
  }

  private static BitSet dow(String s, boolean quartz) {
    BitSet out = new BitSet(7);
    if (any(s)) {
      out.set(0, 7);
      return out;
    }
    for (String part : s.split(",")) {
      String p = part.toUpperCase(Locale.ROOT);
      Matcher nth = Pattern.compile("^(\\w+)(?:#\\d|L)$").matcher(p);
      if (nth.matches()) {
        p = nth.group(1);
      }
      BitSet b = field(p, quartz ? 1 : 0, 7, DOWS, quartz);
      for (int i = b.nextSetBit(0); i >= 0; i = b.nextSetBit(i + 1)) {
        out.set(quartz ? (i - 1) % 7 : i % 7);
      }
    }
    return out;
  }

  /** 날짜·달 칸: L·W·LW·L-3·15W 는 "그 달 어느 날" 로 받는다. */
  private static BitSet dayField(String s, int lo, int hi, List<String> names) {
    if (s.equals("?") || s.matches("(?i)L(W|-\\d+)?|\\d+W|LW")) {
      BitSet b = new BitSet();
      b.set(lo, hi + 1);
      return b;
    }
    return field(s, lo, hi, names, false);
  }

  /**
   * 칸 하나: {@code *}·{@code a}·{@code a-b}·{@code a/b}·{@code a-b/c}·목록. 이름(JAN·MON)은 {@code names}
   * 순서 + 낮은 값.
   */
  private static BitSet field(String s, int lo, int hi, List<String> names, boolean dow1) {
    BitSet out = new BitSet();
    if (s.isEmpty()) {
      throw new IllegalArgumentException("빈 칸");
    }
    for (String part : s.split(",")) {
      String range = part;
      int step = 1;
      int slash = part.indexOf('/');
      if (slash >= 0) {
        range = part.substring(0, slash);
        step = Integer.parseInt(num(part.substring(slash + 1)));
        if (step <= 0) {
          throw new IllegalArgumentException("간격이 0: " + part);
        }
      }
      int[] ab = bounds(range, slash >= 0, lo, hi, names, dow1);
      int a = ab[0];
      int b = ab[1];
      if (a < lo || b > hi || a > b) {
        throw new IllegalArgumentException("범위 밖: " + part + " (" + lo + "~" + hi + ")");
      }
      for (int i = a; i <= b; i += step) {
        out.set(i);
      }
    }
    return out;
  }

  private static int[] bounds(
      String range, boolean stepped, int lo, int hi, List<String> names, boolean dow1) {
    if (range.equals("*") || range.equals("?")) {
      return new int[] {lo, hi};
    }
    if (range.contains("-")) {
      String[] ab = range.split("-", 2);
      return new int[] {value(ab[0], lo, names, dow1), value(ab[1], lo, names, dow1)};
    }
    int a = value(range, lo, names, dow1);
    return new int[] {a, stepped ? hi : a};
  }

  private static String num(String s) {
    if (!s.matches("\\d+")) {
      throw new IllegalArgumentException("숫자가 아니다: " + s);
    }
    return s;
  }

  private static int value(String s, int lo, List<String> names, boolean dow1) {
    String u = s.toUpperCase(Locale.ROOT);
    if (names != null) {
      int i = names.indexOf(u.length() > 3 ? u.substring(0, 3) : u);
      if (i >= 0) {
        return names == DOWS ? i + (dow1 ? 1 : 0) : i + lo;
      }
    }
    return Integer.parseInt(num(u));
  }

  private static String dates(String dom, String mon, BitSet dw, String dowRaw) {
    StringBuilder b = new StringBuilder();
    if (!any(mon)) {
      b.append(mon).append("월 ");
    }
    if (!any(dom)) {
      b.append(
          dom.equalsIgnoreCase("L") ? "말일" : dom.matches("(?i).*W") ? dom + "(평일)" : dom + "일");
    }
    if (!any(dowRaw)) {
      if (b.length() > 0) {
        b.append(' ');
      }
      b.append(daysText(dw));
    }
    String s = b.toString().trim();
    return !any(mon) && any(dom) && any(dowRaw) ? s + " 매일" : s;
  }

  /** 요일 사람 말: 평일·주말·월·수·금. */
  public static String daysText(BitSet dw) {
    if (dw.cardinality() == 7) {
      return "매일";
    }
    BitSet weekdays = new BitSet(7);
    weekdays.set(1, 6);
    if (dw.equals(weekdays)) {
      return "평일";
    }
    BitSet weekend = new BitSet(7);
    weekend.set(0);
    weekend.set(6);
    if (dw.equals(weekend)) {
      return "주말";
    }
    StringBuilder b = new StringBuilder();
    for (int i = dw.nextSetBit(0); i >= 0; i = dw.nextSetBit(i + 1)) {
      if (b.length() > 0) {
        b.append('·');
      }
      b.append(DOW_KO[i]);
    }
    return b + "요일";
  }

  /** 사람 말: "매일 02:00" · "평일 08~18시 10분마다" · "30초마다". */
  public String human() {
    if (!ok()) {
      return "";
    }
    String when = dates.isEmpty() ? daysText(days) : dates;
    if (every > 0) {
      return (every % 3600 == 0
              ? every / 3600 + "시간"
              : every % 60 == 0 ? every / 60 + "분" : every + "초")
          + "마다";
    }
    int n = minutes.cardinality();
    String sec = perMinute > 1 ? " (분마다 " + perMinute + "번)" : "";
    if (n <= 4) {
      StringBuilder b = new StringBuilder(when).append(' ');
      String sep = "";
      for (int m = minutes.nextSetBit(0); m >= 0; m = minutes.nextSetBit(m + 1)) {
        b.append(sep).append(clock(m));
        sep = ", ";
      }
      return b + sec;
    }
    int gap = gapMinutes();
    int first = minutes.nextSetBit(0);
    int last = minutes.previousSetBit(DAY - 1);
    String span = first == 0 && last >= DAY - gap ? "" : " " + clock(first) + "~" + clock(last);
    String every = gap % 60 == 0 ? gap / 60 + "시간" : gap + "분";
    return when + span + " " + every + "마다" + sec;
  }

  public static String clock(int minute) {
    return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
  }

  /** 24칸 막대: 그 시에 도는 때가 있으면 ■, 없으면 ·. */
  public String bar() {
    StringBuilder b = new StringBuilder(24);
    for (int h = 0; h < 24; h++) {
      int next = minutes.nextSetBit(h * 60);
      b.append(next >= 0 && next < (h + 1) * 60 ? '■' : '·');
    }
    return b.toString();
  }
}
