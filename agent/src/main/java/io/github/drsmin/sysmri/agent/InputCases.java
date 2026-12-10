package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 특성 케이스 입력 고르기(D-026·D-028). 키 = 거래 입력 키({@link InputKey}), 값 후보 = 그 키의 시드 컬럼 값(없으면 숫자 키는 {@link
 * #NUMBERS}, 아니면 {@code X}). 기준 케이스(모든 키 = 첫 값)에서 키 하나씩만 바꾼다: 다른 시드 값, 앞뒤 공백, 빈 문자열, 공백만, 보내지 않음,
 * 없는 값. 뒤에 사람이 쓴 업무 케이스(잔액 경계·롤백 등)를 붙인다. 같은 입력은 한 번만 둔다. 케이스 파일의 {@code @base} 줄은 기준 값을 바꾼다(날짜
 * 범위처럼 시드에서 못 고르는 값, D-029).
 */
public final class InputCases {

  /** 키 하나에서 쓰는 시드 값 수 상한. */
  public static final int VALUES_PER_KEY = 4;

  static final String NOT_FOUND = "ZZ_NOT_FOUND";

  private InputCases() {}

  /** 시드 컬럼을 못 찾은 숫자 키의 값 후보(첫 값이 기준). */
  static final List<String> NUMBERS = List.of("10000", "1", "0", "-1");

  public static List<CharacterizationCase> derive(
      List<InputKey> keys, Map<String, List<String>> seedValues) {
    return derive(keys, seedValues, List.of());
  }

  /**
   * @param extra 사람이 더한 업무 케이스(케이스 파일, {@link CaseFile}). 자동 케이스 뒤에 붙고 같은 입력은 한 번만 둔다
   */
  public static List<CharacterizationCase> derive(
      List<InputKey> keys, Map<String, List<String>> seedValues, List<CaseFile.Row> extra) {
    return derive(keys, seedValues, extra, ValueHints.NONE);
  }

  /**
   * @param hints SQL 이 LIKE·범위로 비교하는 키(D-098) — 부분 일치 값(앞부분·가운데·와일드카드)과 범위 끝값·바로 바깥 값을 더 넣는다
   */
  public static List<CharacterizationCase> derive(
      List<InputKey> keys,
      Map<String, List<String>> seedValues,
      List<CaseFile.Row> extra,
      ValueHints hints) {
    Map<String, List<String>> values = new LinkedHashMap<>();
    Map<String, Integer> sameColumn = new LinkedHashMap<>();
    for (InputKey k : keys) {
      String col = column(k, seedValues);
      List<String> seen = col == null ? List.of() : seedValues.get(col);
      if (seen.isEmpty()) {
        values.put(k.name(), k.numeric() ? NUMBERS : List.of("X"));
        continue;
      }
      // 같은 컬럼을 보는 키(출금·입금 계좌)는 기준 값이 겹치지 않게 한 칸씩 민다
      int shift = sameColumn.merge(col, 1, Integer::sum) - 1;
      List<String> rotated = new ArrayList<>(seen.subList(shift % seen.size(), seen.size()));
      rotated.addAll(seen.subList(0, shift % seen.size()));
      values.put(k.name(), rotated.subList(0, Math.min(VALUES_PER_KEY, rotated.size())));
    }
    Map<String, String> base = new LinkedHashMap<>();
    values.forEach((k, v) -> base.put(k, v.get(0)));
    applyBase(extra, base, values);
    Set<Map<String, String>> seen = new LinkedHashSet<>();
    List<CharacterizationCase> out = new ArrayList<>();
    add(out, seen, "기준(모든 키 = 첫 값)", base);
    for (Map.Entry<String, List<String>> e : values.entrySet()) {
      String k = e.getKey();
      List<String> v = e.getValue();
      for (String other : v.subList(1, v.size())) {
        add(out, seen, k + " = " + other, with(base, k, other));
      }
      add(out, seen, k + " 앞뒤 공백", with(base, k, " " + v.get(0) + " "));
      add(out, seen, k + " 빈 문자열", with(base, k, ""));
      add(out, seen, k + " 공백만", with(base, k, "   "));
      add(out, seen, k + " 보내지 않음", with(base, k, null));
      add(out, seen, k + " 없는 값", with(base, k, NOT_FOUND));
      String col =
          keys.stream()
              .filter(x -> x.name().equals(k))
              .findFirst()
              .map(x -> column(x, seedValues))
              .orElse(null);
      probe(out, seen, base, k, hints, col == null ? List.of() : seedValues.get(col));
    }
    for (CaseFile.Row r : extra) {
      if (!r.base()) {
        Map<String, String> in = new LinkedHashMap<>(base);
        apply(in, r.input());
        add(out, seen, r.label(), in);
      }
    }
    return out;
  }

  /** LIKE·범위로 비교되는 키면 부분 일치·경계 값 케이스(D-098). */
  private static void probe(
      List<CharacterizationCase> out,
      Set<Map<String, String>> seen,
      Map<String, String> base,
      String k,
      ValueHints hints,
      List<String> seedOfKey) {
    if (hints.isLike(k)) {
      ValueHints.likeValues(k, base.get(k))
          .forEach((label, v) -> add(out, seen, label, with(base, k, v)));
    }
    if (hints.isRange(k)) {
      ValueHints.rangeValues(k, seedOfKey)
          .forEach((label, v) -> add(out, seen, label, with(base, k, v)));
    }
  }

  /** 케이스 파일의 {@code @base} 줄: 사람이 정한 기준 값(날짜 범위처럼 시드에서 못 고르는 값) — 자동 변형도 이 값에서 출발한다. */
  private static void applyBase(
      List<CaseFile.Row> extra, Map<String, String> base, Map<String, List<String>> values) {
    for (CaseFile.Row r : extra) {
      if (!r.base()) {
        continue;
      }
      apply(base, r.input());
      r.input()
          .forEach(
              (k, v) -> {
                if (v != null && values.containsKey(k)) {
                  List<String> vs = new ArrayList<>(values.get(k));
                  vs.remove(v);
                  vs.add(0, v);
                  values.put(k, vs.subList(0, Math.min(VALUES_PER_KEY, vs.size())));
                }
              });
    }
  }

  /** 바꿀 키를 덮어쓴다(값 null = 보내지 않음). */
  private static void apply(Map<String, String> target, Map<String, String> change) {
    change.forEach(
        (k, v) -> {
          if (v == null) {
            target.remove(k);
          } else {
            target.put(k, v);
          }
        });
  }

  /** 키의 시드 컬럼: 바인드 변수가 비교하는 컬럼, 없으면 낙타 표기 이름이 키와 같거나 키 끝과 같은 가장 긴 컬럼(fromAcctNo → ACCT_NO). */
  static String column(InputKey k, Map<String, List<String>> seedValues) {
    if (k.column() != null && !seedValues.getOrDefault(k.column(), List.of()).isEmpty()) {
      return k.column();
    }
    String best = null;
    for (String col : seedValues.keySet()) {
      String camel = camel(col);
      boolean hit =
          k.name().equals(camel)
              || (k.name().length() > camel.length()
                  && k.name()
                      .endsWith(Character.toUpperCase(camel.charAt(0)) + camel.substring(1)));
      if (hit && (best == null || col.length() > best.length())) {
        best = col;
      }
    }
    return best;
  }

  private static String camel(String column) {
    StringBuilder sb = new StringBuilder();
    boolean up = false;
    for (char c : column.toLowerCase(Locale.ROOT).toCharArray()) {
      if (c == '_') {
        up = true;
      } else {
        sb.append(up ? Character.toUpperCase(c) : c);
        up = false;
      }
    }
    return sb.toString();
  }

  private static Map<String, String> with(Map<String, String> base, String key, String value) {
    Map<String, String> m = new LinkedHashMap<>(base);
    if (value == null) {
      m.remove(key);
    } else {
      m.put(key, value);
    }
    return m;
  }

  private static void add(
      List<CharacterizationCase> out,
      Set<Map<String, String>> seen,
      String label,
      Map<String, String> input) {
    if (seen.add(input)) {
      out.add(
          new CharacterizationCase(
              String.format(Locale.ROOT, "c%02d", out.size() + 1), label, input));
    }
  }
}
