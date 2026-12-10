package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 텍스트 다루기: 매퍼 원문의 바인드 변수, 스크립트 문장 나누기, INSERT 에 든 컬럼 값. 특성 케이스 입력(D-026)을 시드 데이터에서 고르는 데 쓴다.
 * 파서가 아니라 줄 단위 관행(작은따옴표 문자열·{@code --} 주석·{@code ;} 끝)만 안다.
 */
public final class SqlTexts {

  private static final Pattern PARAM =
      Pattern.compile("#\\{\\s*([A-Za-z_][\\w.]*)|#([A-Za-z_][\\w.]*)(?::\\w+)*#");
  private static final String COMPARE = "(?:=|<>|!=|&lt;&gt;|&lt;=|&gt;=|&lt;|&gt;|<=|>=|<|>|LIKE)";
  private static final Pattern INSERT =
      Pattern.compile(
          "^INSERT\\s+INTO\\s+([\\w$.\"]+)\\s*\\(([^)]*)\\)\\s*VALUES\\s*\\((.*)\\)\\s*$",
          Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

  private static final Pattern WRITE =
      Pattern.compile(
          "(?is)^\\s*(?:<\\s*(?:insert|update|delete)\\b|(?:INSERT|UPDATE|DELETE|MERGE)\\b).*");

  private SqlTexts() {}

  /** 테이블을 바꾸는 문장인가(SQL 첫 낱말 또는 매퍼 태그 이름). */
  public static boolean isWrite(String sqlOrMapper) {
    return WRITE.matcher(sqlOrMapper).matches();
  }

  /** 매퍼 원문의 바인드 변수(처음 나온 순서, 중복 없음)와 그 변수를 비교하는 컬럼. */
  public static List<SqlParam> params(String source) {
    Set<String> names = new LinkedHashSet<>();
    Matcher m = PARAM.matcher(source);
    while (m.find()) {
      names.add(m.group(1) != null ? m.group(1) : m.group(2));
    }
    List<SqlParam> out = new ArrayList<>();
    for (String n : names) {
      out.add(new SqlParam(n, column(source, n)));
    }
    return out;
  }

  private static String column(String source, String name) {
    Pattern p =
        Pattern.compile(
            "([A-Za-z_][\\w$]*(?:\\.[A-Za-z_][\\w$]*)?)\\s*"
                + COMPARE
                + "\\s*#\\{?\\s*"
                + Pattern.quote(name)
                + "(?![\\w.])",
            Pattern.CASE_INSENSITIVE);
    Matcher m = p.matcher(source);
    if (!m.find()) {
      return null;
    }
    String c = m.group(1);
    return c.substring(c.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
  }

  /**
   * 스크립트를 문장으로 나눈다(주석 지움, 문자열 안의 {@code ;}·{@code --} 는 그대로). H2 {@code CREATE ALIAS … AS $$ … $$}
   * 의 Java 원문 안도 그대로 둔다 — 검증 DB 에 없는 MySQL·사용자 함수를 별칭으로 채울 때 쓴다(D-095).
   */
  public static List<String> statements(String script) {
    List<String> out = new ArrayList<>();
    StringBuilder cur = new StringBuilder();
    boolean quoted = false;
    for (int i = 0; i < script.length(); i++) {
      char c = script.charAt(i);
      if (!quoted) {
        int to = verbatim(script, i, cur);
        if (to >= 0) {
          i = to;
          continue;
        }
      }
      if (c == '\'') {
        quoted = !quoted;
      }
      if (!quoted && c == ';') {
        add(out, cur);
        continue;
      }
      cur.append(c);
    }
    add(out, cur);
    return out;
  }

  /** {@code i} 에서 {@code $$ … $$} 블록(그대로 붙임)이나 {@code --} 주석(줄바꿈으로 바꿈)이 시작하면 그 끝 위치, 아니면 -1. */
  private static int verbatim(String script, int i, StringBuilder cur) {
    if (script.startsWith("$$", i)) {
      int end = script.indexOf("$$", i + 2);
      int to = end < 0 ? script.length() : end + 2;
      cur.append(script, i, to);
      return to - 1;
    }
    if (script.startsWith("--", i)) {
      int nl = script.indexOf('\n', i);
      cur.append('\n');
      return nl < 0 ? script.length() : nl;
    }
    return -1;
  }

  private static void add(List<String> out, StringBuilder cur) {
    String s = cur.toString().strip();
    if (!s.isEmpty()) {
      out.add(s);
    }
    cur.setLength(0);
  }

  /**
   * INSERT 문에 나온 컬럼별 값(컬럼 대문자, 나온 순서, NULL 은 뺌). 같은 이름 컬럼은 테이블을 가리지 않고 모은다 — 바인드 변수는 컬럼 이름만 알기
   * 때문이다.
   */
  public static Map<String, List<String>> insertedValues(List<String> statements) {
    Map<String, Set<String>> by = new LinkedHashMap<>();
    for (String st : statements) {
      Matcher m = INSERT.matcher(st);
      if (!m.matches()) {
        continue;
      }
      List<String> cols = split(m.group(2));
      List<String> vals = split(m.group(3));
      for (int i = 0; i < Math.min(cols.size(), vals.size()); i++) {
        String v = literal(vals.get(i));
        if (v != null) {
          String col = cols.get(i).replace("\"", "").toUpperCase(Locale.ROOT);
          by.computeIfAbsent(col, k -> new LinkedHashSet<>()).add(v);
        }
      }
    }
    Map<String, List<String>> out = new LinkedHashMap<>();
    by.forEach((k, v) -> out.put(k, List.copyOf(v)));
    return out;
  }

  /** 쉼표로 나눈다(작은따옴표·괄호 안은 그대로). */
  static List<String> split(String s) {
    List<String> out = new ArrayList<>();
    StringBuilder cur = new StringBuilder();
    boolean quoted = false;
    int depth = 0;
    for (char c : s.toCharArray()) {
      if (c == '\'') {
        quoted = !quoted;
      } else if (!quoted && c == '(') {
        depth++;
      } else if (!quoted && c == ')') {
        depth--;
      } else if (!quoted && depth == 0 && c == ',') {
        out.add(cur.toString().strip());
        cur.setLength(0);
        continue;
      }
      cur.append(c);
    }
    out.add(cur.toString().strip());
    return out;
  }

  /** 'x' → x, 숫자 → 그대로, NULL·함수 호출 → null(값을 모른다). */
  static String literal(String v) {
    if (v.length() >= 2 && v.startsWith("'") && v.endsWith("'")) {
      return v.substring(1, v.length() - 1).replace("''", "'");
    }
    if (v.matches("-?\\d+(\\.\\d+)?")) {
      return v;
    }
    return null;
  }
}
