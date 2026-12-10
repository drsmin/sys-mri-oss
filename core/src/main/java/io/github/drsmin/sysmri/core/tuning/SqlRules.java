package io.github.drsmin.sysmri.core.tuning;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 본문 하나에 정적 규칙을 건다(D-102). 언어 플러그인이 QUERY 노드에 넣은 값만 본다: {@code text.sql}(동적 태그를 모두 풀어 낸 본문, 바인드
 * {@code ?}·치환 {@code __DYN__}), {@code sql.always}(조건 태그를 뺀 늘 실행되는 부분), {@code sql.subst}(치환 이름),
 * {@code sql.type}.
 */
final class SqlRules {

  /** 규칙 하나가 낸 것. {@code variant} 는 중요도 갈래(기준 파일 {@code sql.<id>.level.<variant>}), 없으면 null. */
  record Hit(SqlRule rule, String variant, Certainty certainty, String evidence) {}

  private static final String ID = "[A-Z_][A-Z0-9_$#]*";
  private static final String COL = "(?:" + ID + "\\.)?" + ID;

  private static final Pattern SELECT_STAR =
      Pattern.compile(
          "\\bSELECT\\s+(?:DISTINCT\\s+|ALL\\s+)?(?:" + ID + "\\.)?\\*\\s*(,|FROM\\s+(\\S))");
  private static final Pattern ALIAS_STAR = Pattern.compile(",\\s*" + ID + "\\.\\*");
  private static final Pattern LIKE_LEADING =
      Pattern.compile("\\bLIKE\\s+(?:CONCAT\\s*\\(\\s*)?'%S'");
  private static final Pattern FUNC = Pattern.compile("\\b(" + ID + ")\\s*\\(");
  private static final Pattern COMPARE =
      Pattern.compile(
          "^\\s*(?:=|<>|!=|<=|>=|<|>|LIKE\\b|NOT\\s+LIKE\\b|BETWEEN\\b|IN\\s*\\(|NOT\\s+IN\\b)");
  private static final Pattern CONCAT_COLS =
      Pattern.compile("\\b(" + COL + ")\\s*\\|\\|\\s*(" + COL + ")\\s*(?:=|LIKE\\b|IN\\s*\\()");
  private static final Pattern ARITH =
      Pattern.compile(
          "\\b(" + ID + "\\." + ID + ")\\s*[-+*/]\\s*[A-Z0-9_.?]+\\s*(?:=|<>|!=|<=|>=|<|>)");
  private static final Pattern CODE_NUMBER =
      Pattern.compile(
          "\\b((?:"
              + ID
              + "\\.)?"
              + ID
              + "_(?:CD|YN|DT|DTM|YMD|ID))\\s*(?:=|<>|!=)\\s*(\\d+)\\b(?!\\s*\\.)");
  private static final Pattern OR = Pattern.compile("\\bOR\\b");
  private static final Pattern NOT_IN_SUB = Pattern.compile("\\bNOT\\s+IN\\s*\\(\\s*SELECT\\b");
  private static final Pattern NEGATION =
      Pattern.compile("<>|!=|\\bNOT\\s+IN\\s*\\((?!\\s*SELECT)|\\bNOT\\s+LIKE\\b");
  private static final Pattern SUBQUERY = Pattern.compile("\\(\\s*SELECT\\b");
  private static final Pattern UNION = Pattern.compile("\\bUNION\\b(?!\\s+ALL\\b)");
  private static final Pattern DISTINCT = Pattern.compile("^\\s*SELECT\\s+DISTINCT\\b");
  private static final Pattern JOIN = Pattern.compile("\\bJOIN\\b");
  private static final Pattern MAX_ONLY =
      Pattern.compile("^(?!.*\\bCOUNT\\b).*\\b(?:MAX|MIN)\\s*\\(");
  private static final Pattern CROSS = Pattern.compile("\\bCROSS\\s+JOIN\\b");
  private static final Pattern WHERE = Pattern.compile("\\bWHERE\\b");
  private static final Pattern LIMITS =
      Pattern.compile(
          "\\b(?:LIMIT|ROWNUM|FETCH\\s+(?:FIRST|NEXT)|TOP\\s*\\(?\\s*[0-9?]|ROW_NUMBER|OFFSET)\\b");
  private static final Pattern FROM_LIST =
      Pattern.compile(
          "\\bFROM\\s+(.+?)(?=\\bWHERE\\b|\\bGROUP\\s+BY\\b|\\bORDER\\s+BY\\b|\\bHAVING\\b|\\bUNION\\b|\\bLIMIT\\b|$)");
  private static final Pattern EQ_JOIN =
      Pattern.compile(
          "\\b("
              + ID
              + ")\\."
              + ID
              + "\\s*(?:\\(\\+\\))?\\s*=\\s*(?:\\(\\+\\))?\\s*("
              + ID
              + ")\\."
              + ID);
  private static final Pattern TRIVIAL_WHERE =
      Pattern.compile("\\bWHERE\\s+(?:1\\s*=\\s*1|'S'\\s*=\\s*'S')\\s*");
  private static final Pattern DYN_PAGING =
      Pattern.compile(
          "\\b(?:LIMIT|OFFSET|ROWNUM\\s*<=?|TOP|FETCH\\s+(?:FIRST|NEXT))\\s*(?:\\(\\s*)?__DYN__|,\\s*__DYN__\\b");

  /** 컬럼을 감싸도 문제 삼지 않는 것(값 쪽 함수·키워드). */
  private static final Set<String> NOT_COLUMN =
      Set.of(
          "SYSDATE",
          "SYSTIMESTAMP",
          "CURRENT_DATE",
          "CURRENT_TIMESTAMP",
          "NULL",
          "S",
          "AS",
          "AND",
          "OR",
          "NOT",
          "IN",
          "IS",
          "DATE",
          "INTERVAL",
          "DAY",
          "MONTH",
          "YEAR",
          "HOUR",
          "MINUTE",
          "SECOND",
          "USING",
          "CHAR",
          "VARCHAR",
          "VARCHAR2",
          "NUMBER",
          "INTEGER",
          "INT",
          "SIGNED",
          "UNSIGNED",
          "DECIMAL",
          "FROM",
          "BOTH",
          "LEADING",
          "TRAILING",
          "__DYN__",
          "DUAL",
          "TRUE",
          "FALSE");

  /** 컬럼에 씌우면 인덱스를 못 쓰게 되는 내장 함수(그 밖의 이름도 사용자 함수로 본다 — 괄호 다음에 비교가 오면). */
  private static final Set<String> SKIP_FUNC =
      Set.of(
          "EXISTS", "IN", "AND", "OR", "NOT", "VALUES", "OVER", "SELECT", "COUNT", "SUM", "AVG",
          "MIN", "MAX", "WHERE", "ON", "HAVING", "CASE", "WHEN", "THEN", "ELSE", "ANY", "ALL",
          "SOME");

  /** SELECT 목록에서 행마다 불리면 문제 되는 사용자 함수 이름 모양. */
  private static final Pattern USER_FUNC =
      Pattern.compile(
          "\\b((?:FN|F|UF|FC|FNC|SF|UDF|GET)_" + "[A-Z0-9_$#]*|" + ID + "\\." + ID + ")\\s*\\(");

  private SqlRules() {}

  static List<Hit> check(Map<String, String> attrs) {
    String type = attrs.getOrDefault("sql.type", "OTHER");
    SqlShape s = SqlShape.of(attrs.getOrDefault("text.sql", ""));
    List<Hit> out = new ArrayList<>();
    subst(attrs, s, out);
    String flat = s.flat();
    boolean select = flat.startsWith("SELECT") || flat.startsWith("WITH") || type.equals("SELECT");
    boolean write = flat.startsWith("UPDATE") || flat.startsWith("DELETE");
    if (write && !WHERE.matcher(flat).find()) {
      out.add(new Hit(SqlRule.WRITE_NO_WHERE, null, Certainty.STATEMENT, cut(s.text, 0, 60)));
    }
    String always = attrs.get("sql.always");
    if (always != null) {
      optional(s, SqlShape.of(always), write, select, out);
    }
    if (select) {
      selectNoWhere(s, flat, out);
      selectStar(s, out);
      selectList(s, out);
      joins(s, flat, out);
      first(UNION, s.text, SqlRule.UNION, Certainty.STATEMENT, out);
    }
    List<String> preds = s.predicates();
    String all = String.join(" | ", preds);
    first(LIKE_LEADING, all, SqlRule.LIKE_LEADING, Certainty.STATEMENT, out);
    columnFunction(preds, out);
    first(CODE_NUMBER, all, SqlRule.IMPLICIT_CONVERSION, Certainty.INFERRED, out);
    first(OR, all, SqlRule.OR_CONDITION, Certainty.STATEMENT, out);
    first(NOT_IN_SUB, s.text, SqlRule.NOT_IN_SUBQUERY, Certainty.STATEMENT, out);
    first(NEGATION, all, SqlRule.NEGATION, Certainty.STATEMENT, out);
    return out;
  }

  /** ${} 치환: 페이징 자리(LIMIT·OFFSET·ROWNUM)에만 있으면 갈래 paging(숫자형이면 주입 위험은 낮다). */
  private static void subst(Map<String, String> attrs, SqlShape s, List<Hit> out) {
    String names = attrs.get("sql.subst");
    if (names == null || names.isBlank()) {
      return;
    }
    int all = count(Pattern.compile("__DYN__"), s.text);
    int paging = count(DYN_PAGING, s.text);
    boolean onlyPaging = all > 0 && paging >= all;
    String ev = "${" + names.replace(",", "}, ${") + "}";
    out.add(new Hit(SqlRule.SUBST, onlyPaging ? "paging" : null, Certainty.STATEMENT, ev));
  }

  private static void optional(
      SqlShape full, SqlShape always, boolean write, boolean select, List<Hit> out) {
    String f = full.flat();
    String a = TRIVIAL_WHERE.matcher(always.flat()).replaceAll("WHERE ");
    boolean fullWhere =
        WHERE.matcher(TRIVIAL_WHERE.matcher(f).replaceAll("WHERE ")).find()
            && !predicateLess(TRIVIAL_WHERE.matcher(f).replaceAll("WHERE "));
    boolean alwaysWhere = WHERE.matcher(a).find() && !predicateLess(a);
    if ((select || write) && fullWhere && !alwaysWhere) {
      out.add(
          new Hit(
              SqlRule.WHERE_OPTIONAL,
              write ? "write" : null,
              Certainty.STATEMENT,
              "늘 실행되는 부분: " + cut(always.text, 0, 90)));
    }
    if (select && LIMITS.matcher(f).find() && !LIMITS.matcher(always.flat()).find()) {
      Matcher m = LIMITS.matcher(full.text);
      String ev = m.find() ? SqlShape.snippet(full.text, m.start(), m.end()) : "";
      out.add(new Hit(SqlRule.PAGING_OPTIONAL, null, Certainty.STATEMENT, ev));
    }
  }

  /** WHERE 바로 뒤가 절 끝(ORDER BY 등)이나 끝이면 조건이 없다. */
  private static boolean predicateLess(String flat) {
    Matcher m = WHERE.matcher(flat);
    while (m.find()) {
      String rest = flat.substring(m.end()).trim();
      if (!(rest.isEmpty()
          || rest.matches("^(?:GROUP\\s+BY|ORDER\\s+BY|HAVING|LIMIT|UNION|FOR\\s+UPDATE)\\b.*"))) {
        return false;
      }
    }
    return true;
  }

  private static void selectNoWhere(SqlShape s, String flat, List<Hit> out) {
    Matcher from = Pattern.compile("\\bFROM\\s+(" + ID + "(?:\\." + ID + ")?|\\()").matcher(flat);
    if (!from.find() || from.group(1).equals("DUAL") || from.group(1).equals("(")) {
      return;
    }
    if (WHERE.matcher(flat).find()
        || LIMITS.matcher(flat).find()
        || MAX_ONLY.matcher(s.selectList()).find()) {
      return; // MAX·MIN 한 줄 조회(채번 등)는 인덱스 끝만 읽는다
    }
    out.add(new Hit(SqlRule.SELECT_NO_WHERE, null, Certainty.STATEMENT, cut(s.text, 0, 90)));
  }

  private static void selectStar(SqlShape s, List<Hit> out) {
    Matcher m = SELECT_STAR.matcher(s.text);
    while (m.find()) {
      // SELECT * FROM ( … ) 는 페이징 감싸기라 안쪽 목록을 본다
      if (m.group(2) == null || !m.group(2).equals("(")) {
        out.add(
            new Hit(
                SqlRule.SELECT_STAR,
                null,
                Certainty.STATEMENT,
                SqlShape.snippet(s.text, m.start(), m.end())));
        return;
      }
    }
    Matcher a = ALIAS_STAR.matcher(s.selectList());
    if (a.find()) {
      out.add(
          new Hit(SqlRule.SELECT_STAR, null, Certainty.STATEMENT, a.group().substring(1).trim()));
    }
  }

  /** SELECT 목록의 스칼라 서브쿼리·사용자 함수(행마다 실행). */
  private static void selectList(SqlShape s, List<Hit> out) {
    String list = s.selectList();
    Matcher sub = SUBQUERY.matcher(list);
    if (sub.find()) {
      int n = count(SUBQUERY, list);
      out.add(
          new Hit(
              SqlRule.SCALAR_SUBQUERY,
              null,
              Certainty.STATEMENT,
              n + "개 · " + SqlShape.snippet(list, sub.start(), sub.end() + 30)));
    }
    Set<String> fns = new LinkedHashSet<>();
    Matcher f = USER_FUNC.matcher(list);
    while (f.find()) {
      fns.add(f.group(1));
    }
    if (!fns.isEmpty()) {
      out.add(
          new Hit(
              SqlRule.SELECT_FUNCTION,
              null,
              Certainty.INFERRED,
              fns.size() + "개 · " + String.join(", ", fns.stream().limit(5).toList())));
    }
  }

  /** 쉼표 조인의 연결 누락(카티전)·CROSS JOIN·조인 + DISTINCT. */
  private static void joins(SqlShape s, String flat, List<Hit> out) {
    List<String> aliases = commaAliases(flat);
    boolean joined = JOIN.matcher(flat).find() || aliases.size() >= 2;
    int groups = aliases.size() >= 2 ? groups(aliases, s.text) : 1;
    if (groups > 1) {
      boolean where = WHERE.matcher(flat).find();
      out.add(
          new Hit(
              SqlRule.CARTESIAN,
              where ? null : "nowhere",
              where ? Certainty.INFERRED : Certainty.STATEMENT,
              "FROM " + String.join(", ", aliases) + " — 서로 이어지지 않은 묶음 " + groups + "개"));
    }
    if (CROSS.matcher(s.text).find()) {
      out.add(new Hit(SqlRule.CARTESIAN, "cross", Certainty.STATEMENT, "CROSS JOIN"));
    }
    if (joined && DISTINCT.matcher(s.text).find()) {
      out.add(new Hit(SqlRule.DISTINCT, null, Certainty.INFERRED, cut(s.text, 0, 60)));
    }
  }

  /** 바깥 FROM 의 쉼표로 늘어놓은 테이블 별칭(별칭 없으면 테이블 이름). */
  private static List<String> commaAliases(String flat) {
    List<String> aliases = new ArrayList<>();
    Matcher fl = FROM_LIST.matcher(flat);
    if (!fl.find()) {
      return aliases;
    }
    for (String part : fl.group(1).split(",")) {
      String[] w = part.trim().split("\\s+");
      String last = w[w.length - 1];
      if (w[0].isEmpty() || w[0].startsWith("(")) {
        aliases.add(w.length > 1 ? last : "");
      } else {
        String table = w[0].substring(w[0].lastIndexOf('.') + 1);
        aliases.add(w.length > 1 && !last.equals("AS") ? last : table);
      }
    }
    return aliases;
  }

  /** 별칭들을 a.x = b.y 조건으로 이은 묶음 수(1 이면 모두 이어졌다). */
  private static int groups(List<String> aliases, String text) {
    Map<String, String> parent = new HashMap<>();
    aliases.forEach(a -> parent.put(a, a));
    Matcher eq = EQ_JOIN.matcher(text);
    while (eq.find()) {
      if (parent.containsKey(eq.group(1)) && parent.containsKey(eq.group(2))) {
        parent.put(root(parent, eq.group(1)), root(parent, eq.group(2)));
      }
    }
    Set<String> roots = new LinkedHashSet<>();
    aliases.forEach(a -> roots.add(root(parent, a)));
    return roots.size();
  }

  private static String root(Map<String, String> parent, String a) {
    String r = a;
    while (!parent.get(r).equals(r)) {
      r = parent.get(r);
    }
    return r;
  }

  /** 조건절에서 함수로 감싼 컬럼이 비교의 왼쪽에 오는 것, 컬럼 연결(||)·컬럼 연산. */
  private static void columnFunction(List<String> preds, List<Hit> out) {
    for (String p : preds) {
      String ev = wrapped(p);
      if (ev == null) {
        ev = expression(p);
      }
      if (ev != null) {
        out.add(new Hit(SqlRule.COLUMN_FUNCTION, null, Certainty.INFERRED, ev));
        return;
      }
    }
  }

  /** 컬럼을 함수로 감싸 비교의 왼쪽에 둔 첫 조각. 없으면 null. */
  private static String wrapped(String p) {
    Matcher f = FUNC.matcher(p);
    while (f.find()) {
      if (SKIP_FUNC.contains(f.group(1))) {
        continue;
      }
      int open = p.indexOf('(', f.end() - 1);
      int close = SqlShape.close(p, open);
      if (close < p.length()
          && hasColumn(p.substring(open + 1, close))
          && COMPARE.matcher(p.substring(close + 1)).find()
          && !leftIsCompare(p, f.start())) {
        return p.substring(f.start(), Math.min(p.length(), close + 4)).trim();
      }
    }
    return null;
  }

  /** 컬럼 연결(||)·컬럼 연산을 비교하는 첫 조각. 없으면 null. */
  private static String expression(String p) {
    for (Pattern x : List.of(CONCAT_COLS, ARITH)) {
      Matcher m = x.matcher(p);
      if (m.find()) {
        return m.group().trim();
      }
    }
    return null;
  }

  /** 함수 바로 앞이 비교 연산자면 값 쪽 함수다(col = TO_DATE(?) 등). */
  private static boolean leftIsCompare(String p, int at) {
    return p.substring(0, at).trim().matches("(?s).*(?:=|<|>|\\bLIKE|\\bBETWEEN)$");
  }

  /** 인자에 컬럼 이름이 있나(바인드·리터럴·키워드·함수 이름만이면 아니다). */
  static boolean hasColumn(String args) {
    Matcher m = Pattern.compile("(" + ID + "(?:\\." + ID + ")?)(\\s*\\()?").matcher(args);
    while (m.find()) {
      String w = m.group(1);
      if (m.group(2) != null || NOT_COLUMN.contains(w) || w.matches("[0-9].*")) {
        continue;
      }
      if (m.start() > 0 && args.charAt(m.start() - 1) == '\'') {
        continue;
      }
      return true;
    }
    return false;
  }

  private static void first(Pattern p, String text, SqlRule rule, Certainty c, List<Hit> out) {
    Matcher m = p.matcher(text);
    if (m.find()) {
      out.add(new Hit(rule, null, c, SqlShape.snippet(text, m.start(), m.end())));
    }
  }

  private static int count(Pattern p, String s) {
    int n = 0;
    Matcher m = p.matcher(s);
    while (m.find()) {
      n++;
    }
    return n;
  }

  static String cut(String s, int from, int max) {
    String t = s.substring(Math.min(from, s.length()));
    return t.length() > max ? t.substring(0, max) + "…" : t;
  }
}
