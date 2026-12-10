package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 문자열 값과 SQL 모양 판정(D-107). */
final class PyStrings {

  private static final Pattern SQL =
      Pattern.compile(
          "^\\s*\\(?\\s*(select|insert|update|delete|merge|with|create|alter|drop|replace|upsert"
              + "|truncate|call)\\b[\\s\\S]*",
          Pattern.CASE_INSENSITIVE);

  /** SQL 다운 두 번째 낱말(낱말 하나짜리 영어 문장을 거른다). */
  private static final Pattern SQL_BODY =
      Pattern.compile(
          "\\b(from|into|set|table|values|where|join|index|view|as)\\b", Pattern.CASE_INSENSITIVE);

  private static final Pattern FIELD = Pattern.compile("\\{[^{}]*\\}");

  /**
   * 문자열 값.
   *
   * @param text 내용(f-문자열 자리는 {@code :p})
   * @param dynamic 조립한 값인가
   */
  record Value(String text, boolean dynamic) {}

  private PyStrings() {}

  /** 토큰들이 문자열(이어 붙임·조립 포함)이면 그 값, 아니면 null. */
  static Value value(List<Tok> rhs) {
    List<Tok> t = rhs;
    if (!t.isEmpty() && t.get(0).is("(") && PyCalls.close(t, 0) == t.size() - 1) {
      t = t.subList(1, t.size() - 1);
    }
    if (t.isEmpty() || t.get(0).kind() != Kind.STRING) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    boolean dynamic = false;
    boolean inStrings = true;
    for (Tok k : t) {
      if (k.kind() == Kind.STRING && inStrings) {
        sb.append(k.fstring() ? FIELD.matcher(k.text()).replaceAll(":p") : k.text());
        dynamic |= k.fstring();
      } else {
        dynamic = true;
        inStrings = k.is("+");
      }
    }
    return new Value(sb.toString(), dynamic);
  }

  /** SQL 문장처럼 보이나. */
  static boolean looksLikeSql(String s) {
    if (s == null || s.length() < 10 || !SQL.matcher(s).matches()) {
      return false;
    }
    String lower = s.strip().toLowerCase(Locale.ROOT);
    return SQL_BODY.matcher(lower).find();
  }

  /** 분석용으로 자리표시자를 고친 SQL({@code %s}·{@code %(x)s}·{@code ?} → {@code :p}). */
  static String normalize(String sql) {
    return sql.replaceAll("%\\((\\w+)\\)s", ":$1")
        .replaceAll("%s", ":p")
        .replace("%%", "%")
        .strip();
  }
}
