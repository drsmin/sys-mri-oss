package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpLexer.Kind;
import io.github.drsmin.sysmri.lang.php.PhpLexer.Tok;
import io.github.drsmin.sysmri.lang.php.PhpModel.Str;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 토큰 도우미: 괄호 짝·이름 풀기·문자열 값·SQL 모양(D-142). */
final class PhpToks {

  /** 클래스가 아닌 타입 낱말. */
  private static final Set<String> SCALAR =
      Set.of(
          "int",
          "integer",
          "string",
          "array",
          "bool",
          "boolean",
          "float",
          "double",
          "mixed",
          "void",
          "callable",
          "iterable",
          "object",
          "null",
          "false",
          "true",
          "never",
          "resource",
          "?",
          "static",
          "self",
          "\\closure",
          "closure");

  private static final Pattern SQL =
      Pattern.compile(
          "^\\s*\\(?\\s*(select|insert|update|delete|merge|with|create|alter|drop|replace|upsert"
              + "|truncate|call)\\b[\\s\\S]*",
          Pattern.CASE_INSENSITIVE);

  private static final Pattern SQL_BODY =
      Pattern.compile(
          "\\b(from|into|set|table|values|where|join|index|view|as)\\b", Pattern.CASE_INSENSITIVE);

  private PhpToks() {}

  /**
   * 파일의 이름 풀기 문맥.
   *
   * @param ns namespace(없으면 빈 값)
   * @param uses 별칭 → FQN({@code use A\B as C})
   */
  record Names(String ns, Map<String, String> uses) {

    /**
     * 클래스 이름 → FQN. 스칼라 타입이면 null. {@code self}·{@code static} 은 {@code self}, {@code parent} 는
     * 그대로.
     */
    String resolve(String raw) {
      if (raw == null || raw.isEmpty()) {
        return null;
      }
      String n = raw.startsWith("?") ? raw.substring(1) : raw;
      String lower = n.toLowerCase(Locale.ROOT);
      String special = special(lower);
      if (special != null || SCALAR.contains(lower)) {
        return special;
      }
      if (n.startsWith("\\")) {
        return n.substring(1);
      }
      if (lower.startsWith("namespace\\")) {
        return join(ns, n.substring("namespace\\".length()));
      }
      int sep = n.indexOf('\\');
      String head = sep < 0 ? n : n.substring(0, sep);
      String used = uses.get(head.toLowerCase(Locale.ROOT));
      if (used != null) {
        return sep < 0 ? used : used + n.substring(sep);
      }
      return join(ns, n);
    }

    private static String special(String lower) {
      return switch (lower) {
        case "self", "static", "$this" -> "self";
        case "parent" -> "parent";
        default -> null;
      };
    }

    private static String join(String ns, String n) {
      return ns.isEmpty() ? n : ns + "\\" + n;
    }
  }

  /** {@code (}·{@code [}·{@code {}·{@code #[} 의 짝 위치(없으면 마지막). */
  static int close(List<Tok> t, int open) {
    int depth = 0;
    for (int k = open; k < t.size(); k++) {
      Tok x = t.get(k);
      if (x.kind() != Kind.OP) {
        continue;
      }
      String s = x.text();
      if (s.equals("(") || s.equals("[") || s.equals("{") || s.equals("#[")) {
        depth++;
      } else if ((s.equals(")") || s.equals("]") || s.equals("}")) && --depth == 0) {
        return k;
      }
    }
    return t.size() - 1;
  }

  /** {@code from} 부터 깊이 0 의 {@code ;}(없으면 {@code to}). 닫는 괄호가 먼저 나오면 거기. */
  static int stmtEnd(List<Tok> t, int from, int to) {
    int depth = 0;
    for (int k = from; k < to; k++) {
      Tok x = t.get(k);
      if (x.kind() != Kind.OP) {
        continue;
      }
      int d = nesting(x);
      depth += d;
      if (depth < 0 || d == 0 && depth == 0 && x.is(";")) {
        return k;
      }
    }
    return to;
  }

  /** 여는 괄호 +1, 닫는 괄호 -1, 그 밖 0. */
  static int nesting(Tok x) {
    if (x.kind() != Kind.OP) {
      return 0;
    }
    return switch (x.text()) {
      case "(", "[", "{", "#[" -> 1;
      case ")", "]", "}" -> -1;
      default -> 0;
    };
  }

  /** 깊이 0 의 쉼표로 가른 구간들(끝 제외 [시작, 끝)). */
  static List<int[]> split(List<Tok> t, int from, int to) {
    List<int[]> out = new ArrayList<>();
    int depth = 0;
    int start = from;
    for (int k = from; k < to; k++) {
      Tok x = t.get(k);
      depth += nesting(x);
      if (depth == 0 && x.is(",")) {
        out.add(new int[] {start, k});
        start = k + 1;
      }
    }
    if (start < to) {
      out.add(new int[] {start, to});
    }
    return out;
  }

  /**
   * 토큰들이 문자열 식(리터럴을 {@code .} 로 이음)이면 그 값. 리터럴이 아닌 조각은 {@code :p}, 변수면 {@code strs} 에 담긴 값으로 바꾼다.
   * 문자열 리터럴이 하나도 없으면 null.
   */
  static Str value(List<Tok> toks, Map<String, Str> strs) {
    List<Tok> t = unwrap(toks);
    if (t.stream().noneMatch(x -> x.kind() == Kind.STRING)
        && !(t.size() == 1 && t.get(0).kind() == Kind.VAR && strs.containsKey(t.get(0).text()))) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    boolean dynamic = false;
    int line = t.get(0).line();
    for (int[] part : parts(t)) {
      Str piece = piece(t.subList(part[0], part[1]), strs);
      sb.append(piece.text());
      dynamic |= piece.dynamic();
      line = Math.min(line, piece.line());
    }
    return new Str(sb.toString(), dynamic, line);
  }

  /** {@code .} 로 이은 조각 하나. 리터럴·알려진 변수가 아니면 {@code :p}. */
  private static Str piece(List<Tok> p, Map<String, Str> strs) {
    Tok first = p.get(0);
    if (p.size() == 1 && first.kind() == Kind.STRING) {
      return new Str(first.text(), first.interp(), first.line());
    }
    if (p.size() == 1 && first.kind() == Kind.VAR && strs.containsKey(first.text())) {
      return strs.get(first.text());
    }
    return new Str(":p", !constant(p), first.line());
  }

  /** 대문자 상수({@code self::TABLE}·{@code TABLE})는 조합으로 보지 않는다. */
  private static boolean constant(List<Tok> p) {
    Tok last = p.get(p.size() - 1);
    return last.kind() == Kind.NAME && last.text().matches("[A-Z][A-Z0-9_]*");
  }

  private static List<Tok> unwrap(List<Tok> toks) {
    if (toks.size() > 2 && toks.get(0).is("(") && close(toks, 0) == toks.size() - 1) {
      return toks.subList(1, toks.size() - 1);
    }
    return toks;
  }

  /** 깊이 0 의 {@code .} 로 가른 조각. */
  private static List<int[]> parts(List<Tok> t) {
    List<int[]> out = new ArrayList<>();
    int depth = 0;
    int start = 0;
    for (int k = 0; k < t.size(); k++) {
      Tok x = t.get(k);
      depth += nesting(x);
      if (depth == 0 && x.is(".") && k > start) {
        out.add(new int[] {start, k});
        start = k + 1;
      }
    }
    if (start < t.size()) {
      out.add(new int[] {start, t.size()});
    }
    return out;
  }

  /** SQL 문장처럼 보이나. */
  static boolean looksLikeSql(String s) {
    if (s == null || s.length() < 10 || !SQL.matcher(s).matches()) {
      return false;
    }
    return SQL_BODY.matcher(s.strip().toLowerCase(Locale.ROOT)).find();
  }

  /** 분석용 SQL: sprintf {@code %s} 를 {@code :p} 로, 테이블 접두 보간({@code {$wpdb->prefix}posts})은 뗀다. */
  static String normalize(String sql) {
    return sql.replaceAll(":p(?=[A-Za-z_])", "")
        .replaceAll("%[sdf]", ":p")
        .replace("%%", "%")
        .strip();
  }
}
