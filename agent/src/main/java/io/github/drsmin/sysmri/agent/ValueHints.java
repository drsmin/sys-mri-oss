package io.github.drsmin.sysmri.agent;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 바인드 변수가 SQL 에서 어떻게 비교되나(D-098): {@code LIKE}(부분 일치)·범위({@code < > <= >= BETWEEN}). 시드 전체 값만 넣는 자동
 * 케이스는 {@code LIKE} 를 {@code =} 로 바꾼 코드도 똑같이 통과시킨다 — 값 일부·와일드카드 글자를 넣어야 갈린다. 범위 비교도 시드 값 그대로는
 * {@code <} 와 {@code <=} 가 안 갈려, 시드 끝값과 그 바로 바깥(숫자 ±1, {@code yyyyMMdd} 날짜 ±1일)을 넣는다.
 *
 * <p>파서가 아니라 매퍼 원문에서 변수 바로 앞(같은 조건 안: {@code AND·OR·WHERE·SET}·태그 경계 뒤)을 본다.
 */
public record ValueHints(Set<String> like, Set<String> range) {

  public static final ValueHints NONE = new ValueHints(Set.of(), Set.of());

  private static final Pattern PARAM =
      Pattern.compile("#\\{\\s*([A-Za-z_][\\w.]*)[^}]*}|#([A-Za-z_][\\w.]*)(?::\\w+)*#");
  private static final Pattern CUT =
      Pattern.compile(
          "(?is).*(?:\\b(?:AND|OR|WHERE|SET|HAVING|ON|VALUES|WHEN|THEN)\\b|<[A-Za-z/][^<>]*>|<!\\[CDATA\\[|\\]\\]>)");
  private static final Pattern BETWEEN_AND =
      Pattern.compile(
          "(?is).*\\bBETWEEN\\s+(?:#\\{[^}]*}|#[\\w.:]+#|[\\w.'$]+)\\s*AND\\s*[^\\w]*$");
  private static final Pattern RANGE = Pattern.compile("(?i)\\bBETWEEN\\b|&lt;|&gt;|<|>");
  private static final Pattern LIKE = Pattern.compile("(?i)\\bLIKE\\b");
  private static final int WINDOW = 160;
  private static final DateTimeFormatter YMD = DateTimeFormatter.BASIC_ISO_DATE;

  public ValueHints {
    like = Set.copyOf(like);
    range = Set.copyOf(range);
  }

  /** 매퍼 원문들에서 모은다. 이름은 바인드 변수 전체와 마지막 마디({@code vo.roleNm} → {@code roleNm}) 둘 다. */
  public static ValueHints of(Collection<String> sources) {
    Set<String> like = new TreeSet<>();
    Set<String> range = new TreeSet<>();
    for (String src : sources) {
      if (src == null) {
        continue;
      }
      Matcher m = PARAM.matcher(src);
      while (m.find()) {
        String name = m.group(1) != null ? m.group(1) : m.group(2);
        String before = src.substring(Math.max(0, m.start() - WINDOW), m.start());
        Kind k = kind(before);
        if (k != null) {
          Set<String> into = k == Kind.LIKE ? like : range;
          into.add(name);
          into.add(name.substring(name.lastIndexOf('.') + 1));
        }
      }
    }
    return new ValueHints(like, range);
  }

  public static ValueHints ofQueries(List<SliceQuery> queries) {
    List<String> src = new ArrayList<>();
    queries.forEach(q -> src.add(q.source()));
    return of(src);
  }

  private enum Kind {
    LIKE,
    RANGE
  }

  /** 변수 앞 글자에서 그 조건의 비교 종류: LIKE·범위, 아니면 null. */
  private static Kind kind(String before) {
    if (BETWEEN_AND.matcher(before).matches()) {
      return Kind.RANGE;
    }
    Matcher cut = CUT.matcher(before);
    String cond = cut.lookingAt() ? before.substring(cut.end()) : before;
    if (LIKE.matcher(cond).find()) {
      return Kind.LIKE;
    }
    return RANGE.matcher(cond).find() ? Kind.RANGE : null;
  }

  public boolean any() {
    return !like.isEmpty() || !range.isEmpty();
  }

  /**
   * 부분 일치 값: 앞부분(반), 가운데 일부(앞뒤 한 글자 뺀 것), 와일드카드 {@code %}. 이름표 → 값.
   *
   * @param v 기준 값(시드에 있는 전체 값)
   */
  static Map<String, String> likeValues(String key, String v) {
    Map<String, String> out = new LinkedHashMap<>();
    if (v == null || v.isEmpty()) {
      return out;
    }
    if (v.length() >= 2) {
      out.put(key + " 앞부분(부분 일치)", v.substring(0, Math.max(1, v.length() / 2)));
    }
    if (v.length() >= 3) {
      out.put(key + " 가운데 일부(부분 일치)", v.substring(1, v.length() - 1));
    }
    out.put(key + " 와일드카드 %", "%");
    return out;
  }

  /**
   * 범위 경계 값: 시드 값 중 가장 작은·큰 값과 그 바로 바깥(숫자 ±1, {@code yyyyMMdd} 날짜 ±1일). 숫자·날짜가 아니면 비운다.
   *
   * @param seen 그 컬럼의 시드 값
   */
  static Map<String, String> rangeValues(String key, List<String> seen) {
    Map<String, String> out = new LinkedHashMap<>();
    List<String> dates = new ArrayList<>();
    List<BigDecimal> nums = new ArrayList<>();
    for (String s : new LinkedHashSet<>(seen)) {
      if (s.matches("\\d{8}") && date(s) != null) {
        dates.add(s);
      } else if (s.matches("-?\\d+(\\.\\d+)?")) {
        nums.add(new BigDecimal(s));
      }
    }
    if (!dates.isEmpty() && dates.size() >= nums.size()) {
      dates.sort(null);
      String lo = dates.get(0);
      String hi = dates.get(dates.size() - 1);
      out.put(key + " 경계 최솟값 " + lo, lo);
      out.put(key + " 최솟값 하루 전", date(lo).minusDays(1).format(YMD));
      out.put(key + " 경계 최댓값 " + hi, hi);
      out.put(key + " 최댓값 하루 뒤", date(hi).plusDays(1).format(YMD));
    } else if (!nums.isEmpty()) {
      nums.sort(null);
      BigDecimal lo = nums.get(0);
      BigDecimal hi = nums.get(nums.size() - 1);
      out.put(key + " 경계 최솟값 " + lo.toPlainString(), lo.toPlainString());
      out.put(key + " 최솟값 - 1", lo.subtract(BigDecimal.ONE).toPlainString());
      out.put(key + " 경계 최댓값 " + hi.toPlainString(), hi.toPlainString());
      out.put(key + " 최댓값 + 1", hi.add(BigDecimal.ONE).toPlainString());
    }
    return out;
  }

  private static LocalDate date(String s) {
    try {
      return LocalDate.parse(s, YMD);
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  /** 대소문자를 가리지 않고 이름이 맞나. */
  boolean isLike(String key) {
    return contains(like, key);
  }

  boolean isRange(String key) {
    return contains(range, key);
  }

  private static boolean contains(Set<String> names, String key) {
    for (String n : names) {
      if (n.toLowerCase(Locale.ROOT).equals(key.toLowerCase(Locale.ROOT))) {
        return true;
      }
    }
    return false;
  }
}
