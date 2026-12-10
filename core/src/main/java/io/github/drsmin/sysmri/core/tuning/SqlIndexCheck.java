package io.github.drsmin.sysmri.core.tuning;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * DDL 의 인덱스로 조건 컬럼 확인(D-103). SQL 모양({@link SqlShape})에서 FROM·JOIN·UPDATE 대상 테이블과 별칭,
 * 조건절(WHERE·ON·HAVING)의 인덱스를 쓸 수 있는 비교(=·범위·LIKE·BETWEEN·IN)에 든 컬럼을 모아, 테이블마다 그 컬럼 중 하나로 시작하는 인덱스가
 * 있는지 본다.
 *
 * <ul>
 *   <li>하나도 없으면 {@link SqlRule#INDEX_MISSING}: CREATE TABLE 을 읽은 테이블이면 확정(문장), 인덱스 문장으로만 안 테이블이면 추정
 *   <li>풀어 낸 전체 SQL 로는 있는데 늘 실행되는 부분(동적 태그 밖)에는 없으면 갈래 {@code optional}, 추정
 *   <li>UPDATE·DELETE·MERGE 면 갈래 {@code write}(넓게 잠근다)
 * </ul>
 *
 * 컬럼이 어느 테이블 것인지는 별칭으로, 별칭이 없으면 테이블이 하나일 때 그 테이블, 여럿이면 DDL 컬럼 정의에 그 이름이 하나뿐일 때만 정한다(모르면 셈하지 않는다 —
 * 부풀리지 않는다).
 */
final class SqlIndexCheck {

  private static final String ID = "[A-Z_][A-Z0-9_$#]*";
  private static final String REF = "(?:(" + ID + ")\\.)?(" + ID + ")";
  private static final String SARGABLE =
      "(?:=(?!=)|<=|>=|<(?!>)|>|\\bLIKE\\b|\\bBETWEEN\\b|\\bIN\\s*\\()";
  private static final Pattern LEFT =
      Pattern.compile("(?<![A-Z0-9_$#.'])" + REF + "\\s*(?:\\(\\+\\)\\s*)?" + SARGABLE);
  private static final Pattern RIGHT =
      Pattern.compile(
          "(?:<=|>=|(?<![<>!])=|<(?![>=])|(?<![<\\-])>(?!=))\\s*(?:\\(\\+\\)\\s*)?"
              + REF
              + "(?![A-Z0-9_$#.(])");

  /** {@code ? BETWEEN 컬럼1 AND 컬럼2} — 값이 두 컬럼 사이(컬럼1 <= ?, 컬럼2 >= ?). */
  private static final Pattern BETWEEN_COLS =
      Pattern.compile("\\bBETWEEN\\s+" + REF + "\\s+AND\\s+" + REF + "(?![A-Z0-9_$#.(])");

  private static final Pattern ALIAS = Pattern.compile("\\s+(?:AS\\s+)?(" + ID + ")");
  private static final Pattern COMMA = Pattern.compile("\\s*,\\s*");
  private static final Pattern TABLE_START =
      Pattern.compile("\\b(FROM|JOIN|UPDATE|INTO|USING)\\s+");
  private static final Pattern NAME = Pattern.compile("(" + ID + "(?:\\." + ID + ")*|\"[^\"]+\")");
  private static final Pattern REF_ONLY =
      Pattern.compile("(?<![A-Z0-9_$#.'])" + REF + "(?![A-Z0-9_$#(])");

  /** 별칭이 될 수 없는 낱말(테이블 이름 뒤에 오면 절이 이어진다). */
  private static final Set<String> KEYWORDS =
      Set.of(
          "WHERE",
          "JOIN",
          "INNER",
          "LEFT",
          "RIGHT",
          "FULL",
          "CROSS",
          "NATURAL",
          "OUTER",
          "ON",
          "GROUP",
          "ORDER",
          "HAVING",
          "UNION",
          "LIMIT",
          "OFFSET",
          "FETCH",
          "FOR",
          "CONNECT",
          "START",
          "WITH",
          "SET",
          "USING",
          "MINUS",
          "EXCEPT",
          "INTERSECT",
          "WINDOW",
          "PARTITION",
          "STRAIGHT_JOIN",
          "USE",
          "FORCE",
          "IGNORE",
          "VALUES",
          "RETURNING",
          "WHEN",
          "LATERAL",
          "SELECT",
          "AND",
          "OR",
          "AS",
          "TABLESAMPLE",
          "SAMPLE",
          "DUAL");

  /** 컬럼이 아닌 것. */
  private static final Set<String> NOT_COLUMN =
      Set.of(
          "S",
          "NULL",
          "AND",
          "OR",
          "NOT",
          "ROWNUM",
          "ROWID",
          "LEVEL",
          "SYSDATE",
          "SYSTIMESTAMP",
          "CURRENT_DATE",
          "CURRENT_TIMESTAMP",
          "TRUE",
          "FALSE",
          "__DYN__",
          "IN",
          "LIKE",
          "BETWEEN",
          "EXISTS",
          "SELECT",
          "CASE",
          "WHEN",
          "THEN",
          "ELSE",
          "END",
          "IS",
          "ANY",
          "ALL",
          "PRIOR",
          "DATE",
          "INTERVAL",
          "ESCAPE");

  private static final Set<String> WRITES = Set.of("UPDATE", "DELETE", "MERGE");

  private SqlIndexCheck() {}

  /** SQL 하나의 테이블·별칭. */
  record Tables(List<String> tables, Map<String, String> alias) {}

  static List<SqlRules.Hit> check(Map<String, String> attrs, SqlSchema schema) {
    if (schema.isEmpty()) {
      return List.of();
    }
    SqlShape full = SqlShape.of(attrs.getOrDefault("text.sql", ""));
    Map<String, Set<String>> cols = conditions(full, tables(full.text), schema);
    String write = WRITES.contains(attrs.getOrDefault("sql.type", "")) ? "write" : null;
    SqlRules.Hit hit = missing(cols, schema, write);
    if (hit == null && attrs.containsKey("sql.dynamic") && attrs.get("sql.always") != null) {
      SqlShape a = SqlShape.of(attrs.get("sql.always"));
      hit = optional(conditions(a, tables(a.text), schema), cols, schema, write);
    }
    return hit == null ? List.of() : List.of(hit);
  }

  /** 풀어 낸 전체 SQL: 조건 컬럼 중 어느 것으로도 시작하는 인덱스가 없는 테이블. 없으면 null. */
  private static SqlRules.Hit missing(
      Map<String, Set<String>> cols, SqlSchema schema, String write) {
    List<String> missing = new ArrayList<>();
    boolean sure = true;
    for (Map.Entry<String, Set<String>> e : cols.entrySet()) {
      SqlSchema.Table t = schema.table(e.getKey());
      if (t != null && !e.getValue().isEmpty() && leads(t, e.getValue()) == null) {
        missing.add(describe(t, e.getValue()));
        sure &= t.defined();
      }
    }
    return missing.isEmpty()
        ? null
        : new SqlRules.Hit(
            SqlRule.INDEX_MISSING,
            write,
            sure ? Certainty.STATEMENT : Certainty.INFERRED,
            String.join(" · ", missing));
  }

  /** 늘 실행되는 부분: 선두 컬럼 조건이 동적 태그 안에만 있는 테이블(추정). 없으면 null. */
  private static SqlRules.Hit optional(
      Map<String, Set<String>> fixed,
      Map<String, Set<String>> cols,
      SqlSchema schema,
      String write) {
    List<String> optional = new ArrayList<>();
    for (Map.Entry<String, Set<String>> e : fixed.entrySet()) {
      SqlSchema.Table t = schema.table(e.getKey());
      SqlSchema.Index used = t == null ? null : leads(t, cols.getOrDefault(e.getKey(), Set.of()));
      if (used != null && !e.getValue().isEmpty() && leads(t, e.getValue()) == null) {
        optional.add(
            t.name()
                + ": 늘 붙는 조건 "
                + String.join("·", e.getValue())
                + " 로 시작하는 인덱스가 없고, "
                + used.label()
                + " 의 선두 컬럼 조건은 동적 태그 안에만 있다");
      }
    }
    return optional.isEmpty()
        ? null
        : new SqlRules.Hit(
            SqlRule.INDEX_MISSING,
            write != null ? write : "optional",
            Certainty.INFERRED,
            String.join(" · ", optional));
  }

  /** {@code cols} 중 하나로 시작하는 인덱스(처음 것). 없으면 null. */
  static SqlSchema.Index leads(SqlSchema.Table t, Set<String> cols) {
    for (SqlSchema.Index ix : t.indexes()) {
      if (cols.contains(ix.columns().get(0))) {
        return ix;
      }
    }
    return null;
  }

  /** "T: 조건 컬럼 A·B 로 시작하는 인덱스가 없다(B 는 IX(A, B) 의 2번째) · 있는 인덱스 PK(ID)". */
  private static String describe(SqlSchema.Table t, Set<String> cols) {
    StringBuilder sb =
        new StringBuilder(t.name()).append(": 조건 컬럼 ").append(String.join("·", cols));
    sb.append(" 로 시작하는 인덱스가 없다");
    List<String> later = new ArrayList<>();
    for (String c : cols) {
      for (SqlSchema.Index ix : t.indexes()) {
        int p = ix.position(c);
        if (p > 1) {
          later.add(c + " 는 " + ix.label() + " 의 " + p + "번째");
          break;
        }
      }
    }
    if (!later.isEmpty()) {
      sb.append("(").append(String.join(", ", later)).append(")");
    }
    sb.append(
        t.indexes().isEmpty()
            ? " · 이 테이블은 인덱스가 하나도 없다"
            : " · 있는 인덱스 "
                + t.indexes().stream()
                    .limit(3)
                    .map(SqlSchema.Index::label)
                    .collect(Collectors.joining(", "))
                + (t.indexes().size() > 3 ? " 외 " + (t.indexes().size() - 3) : ""));
    return sb.toString();
  }

  /** 다른 인덱스 계열 소견의 근거에 DDL 확인을 붙인다: "· DDL: T.COL → IX(COL) 1번째" 또는 "인덱스 없음". 붙일 게 없으면 그대로. */
  static String annotate(String evidence, Map<String, String> attrs, SqlSchema schema) {
    if (schema.isEmpty()) {
      return evidence;
    }
    SqlShape s = SqlShape.of(attrs.getOrDefault("text.sql", ""));
    Tables tables = tables(s.text);
    Set<String> seen = new LinkedHashSet<>();
    Matcher m = REF_ONLY.matcher(evidence);
    while (m.find() && seen.size() < 3) {
      String[] tc = resolve(m.group(1), m.group(2), tables, schema);
      if (tc != null) {
        SqlSchema.Table t = schema.table(tc[0]);
        if (t != null && (t.columns().contains(tc[1]) || !t.defined())) {
          seen.add(note(t, tc[1]));
        }
      }
    }
    return seen.isEmpty() ? evidence : evidence + " · DDL: " + String.join(", ", seen);
  }

  private static String note(SqlSchema.Table t, String col) {
    for (SqlSchema.Index ix : t.indexes()) {
      int p = ix.position(col);
      if (p > 0) {
        return t.name() + "." + col + " → " + ix.label() + " " + p + "번째";
      }
    }
    return t.name() + "." + col + " 인덱스 없음";
  }

  /** 테이블 → 조건 컬럼(테이블 순서·컬럼 순서 유지). */
  static Map<String, Set<String>> conditions(SqlShape s, Tables tables, SqlSchema schema) {
    Map<String, Set<String>> out = new LinkedHashMap<>();
    tables.tables().forEach(t -> out.put(t, new LinkedHashSet<>()));
    for (String p : s.predicates()) {
      for (Pattern pat : List.of(LEFT, RIGHT)) {
        Matcher m = pat.matcher(p);
        while (m.find()) {
          String[] tc = resolve(m.group(1), m.group(2), tables, schema);
          if (tc != null && out.containsKey(tc[0])) {
            out.get(tc[0]).add(tc[1]);
          }
        }
      }
      Matcher b = BETWEEN_COLS.matcher(p);
      while (b.find()) {
        for (int g = 1; g <= 3; g += 2) {
          String[] tc = resolve(b.group(g), b.group(g + 1), tables, schema);
          if (tc != null && out.containsKey(tc[0])) {
            out.get(tc[0]).add(tc[1]);
          }
        }
      }
    }
    return out;
  }

  /** 별칭·컬럼 → [테이블, 컬럼]. 못 정하면 null. */
  private static String[] resolve(String q, String col, Tables tables, SqlSchema schema) {
    if (NOT_COLUMN.contains(col) || col.startsWith("__")) {
      return null;
    }
    if (q != null) {
      String t = tables.alias().get(q);
      return t == null ? null : new String[] {t, col};
    }
    String t =
        tables.tables().size() == 1
            ? single(tables.tables().get(0), col, schema)
            : only(col, tables, schema);
    return t == null ? null : new String[] {t, col};
  }

  /** 테이블 하나: 그 테이블(DDL 에 정의가 있는데 그 컬럼이 없으면 바깥 SELECT 별칭 등이라 null). */
  private static String single(String t, String col, SqlSchema schema) {
    SqlSchema.Table d = schema.table(t);
    return d != null && d.defined() && !d.columns().contains(col) ? null : t;
  }

  /** 여럿: DDL 컬럼 정의에 그 이름이 한 테이블에만 있을 때 그 테이블. */
  private static String only(String col, Tables tables, SqlSchema schema) {
    List<String> hit =
        tables.tables().stream()
            .filter(t -> schema.table(t) != null && schema.table(t).columns().contains(col))
            .toList();
    return hit.size() == 1 ? hit.get(0) : null;
  }

  /** FROM·JOIN·UPDATE·INTO·USING 다음 테이블과 별칭(서브쿼리 항목은 건너뛴다). */
  static Tables tables(String text) {
    List<String> list = new ArrayList<>();
    Map<String, String> alias = new LinkedHashMap<>();
    Matcher m = TABLE_START.matcher(text);
    int from = 0;
    while (m.find(from)) {
      boolean many = m.group(1).equals("FROM");
      from = m.end();
      int i = m.end();
      while (i >= 0) {
        i = item(text, i, list, alias);
        i = many ? comma(text, i) : -1;
      }
    }
    return new Tables(list, alias);
  }

  /** 항목 하나(테이블 [AS] 별칭 또는 (서브쿼리) 별칭). 다음 위치, 테이블이 아니면 -1. */
  private static int item(String text, int i, List<String> list, Map<String, String> alias) {
    if (i >= text.length()) {
      return -1;
    }
    if (text.charAt(i) == '(') {
      return skipAlias(text, SqlShape.close(text, i) + 1);
    }
    Matcher n = NAME.matcher(text).region(i, text.length());
    if (!n.lookingAt()) {
      return -1;
    }
    String raw = n.group(1);
    String t = SqlSchema.bare(raw);
    if (KEYWORDS.contains(t) || t.equals("TABLE")) {
      return -1;
    }
    if (!list.contains(t)) {
      list.add(t);
    }
    alias.put(t, t);
    alias.put(raw.replace("\"", ""), t);
    Matcher a = ALIAS.matcher(text).region(n.end(), text.length());
    if (a.lookingAt() && !KEYWORDS.contains(a.group(1))) {
      alias.put(a.group(1), t);
      return a.end();
    }
    return n.end();
  }

  /** {@code i} 뒤 빈칸·쉼표·빈칸을 건너 다음 항목 위치. 쉼표가 없으면 -1. */
  private static int comma(String text, int i) {
    if (i < 0) {
      return -1;
    }
    Matcher c = COMMA.matcher(text).region(i, text.length());
    return c.lookingAt() ? c.end() : -1;
  }

  private static int skipAlias(String text, int i) {
    Matcher a =
        Pattern.compile("\\s*(?:AS\\s+)?(" + ID + ")").matcher(text).region(i, text.length());
    if (a.lookingAt() && !KEYWORDS.contains(a.group(1))) {
      return a.end();
    }
    return i;
  }
}
