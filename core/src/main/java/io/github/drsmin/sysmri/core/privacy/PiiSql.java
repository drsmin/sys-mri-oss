package io.github.drsmin.sysmri.core.privacy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 본문({@code text.sql}, 매개변수는 {@code ?})에서 개인정보 컬럼이 어디에 쓰였는지 본다(D-120): 바깥 SELECT 목록의 항목,
 * INSERT·UPDATE· MERGE 의 값 자리, 검색 조건의 평문 비교. 파서 없이 괄호 깊이·따옴표만 세는 가벼운 해석이다.
 */
final class PiiSql {

  /** SQL 안 마스킹 모양(함수·별표 잇기·정규식 바꾸기). */
  static final Pattern MASK =
      Pattern.compile(
          "(?i)\\b\\w*MASK\\w*\\s*\\(|\\bREGEXP_REPLACE\\s*\\(|\\|\\|\\s*'\\*|'\\*+'\\s*\\|\\||\\bRPAD\\s*\\(|\\bLPAD\\s*\\(|\\bOVERLAY\\s*\\("
              + "|\\bINSERT\\s*\\(|\\bCONCAT\\s*\\([^)]*'\\*|\\bTRANSLATE\\s*\\(|\\bREPLACE\\s*\\([^)]*'\\*");

  /** SQL 안 암호화·복호화·해시 함수(DB 암호화 제품 API·DB 내장). */
  static final Pattern CRYPTO =
      Pattern.compile(
          "(?i)(?:\\b(?:DAMO|XX1|SCP|KSIGN|PETRA|DGUARD|CUBEONE|SAFEDB)\\w*\\s*\\.\\s*\\w+|\\b(?!DECODE\\b|DECIMAL\\b|DECLARE\\b)\\w*(?:ENC|DEC)\\w*"
              + "|\\b\\w*(?:CRYPT|CIPHER|HASH)\\w*|\\bSHA\\d*|\\bMD5|\\bDIGEST)\\s*\\(");

  /** 복호화만(조회 때 원래 값으로 되돌림). */
  static final Pattern DECRYPT =
      Pattern.compile(
          "(?i)\\b(?!DECODE\\b|DECIMAL\\b|DECLARE\\b)\\w*DEC(?:RYPT)?\\w*\\s*\\(|\\.\\s*DEC\\w*\\s*\\(");

  private static final Pattern INSERT =
      Pattern.compile("(?i)\\bINSERT\\s+INTO\\s+[\\w.$#\"]+\\s*(?:[A-Za-z_]\\w*\\s*)?\\(");
  private static final Pattern MERGE_INSERT = Pattern.compile("(?i)\\bTHEN\\s+INSERT\\s*\\(");
  private static final Pattern VALUES = Pattern.compile("(?i)^\\s*VALUES\\s*\\(");
  private static final Pattern SET = Pattern.compile("(?i)\\bSET\\b");
  private static final Pattern STOP =
      Pattern.compile("(?i)^\\s*(?:WHERE|WHEN|RETURNING|FROM|ORDER|LOG\\s+ERRORS)\\b");

  private final String sql;
  private final String upper;
  private final List<String> select;
  private final Map<String, String> writes;
  private final boolean star;

  private PiiSql(String sql) {
    this.sql = sql == null ? "" : sql;
    this.upper = this.sql.toUpperCase(Locale.ROOT);
    this.select = selectList();
    this.writes = writes();
    this.star = select.stream().anyMatch(i -> i.trim().matches("(?:[\\w$\"]+\\s*\\.\\s*)?\\*"));
  }

  static PiiSql of(String sql) {
    return new PiiSql(sql);
  }

  /** 바깥 SELECT 목록에 {@code *} 가 있는가. */
  boolean star() {
    return star;
  }

  /** 바깥 SELECT 목록에서 이 컬럼을 담은 항목(없으면 null). */
  String selected(String column) {
    Pattern p = column(column);
    for (String item : select) {
      if (p.matcher(item).find()) {
        return item.trim();
      }
    }
    return null;
  }

  /** INSERT·UPDATE·MERGE 에서 이 컬럼에 넣는 값 식. 값 자리를 하나도 못 읽은 문장에 컬럼이 있으면 빈 문자열, 쓰지 않으면 null. */
  String written(String column) {
    String v = writes.get(column.toUpperCase(Locale.ROOT));
    if (v != null) {
      return v;
    }
    return writes.isEmpty() && column(column).matcher(sql).find() ? "" : null; // 값 자리를 하나도 못 읽은 문장만
  }

  /** 검색 조건에서 이 컬럼을 평문 값({@code ?}·리터럴)과 그대로 견주는 조각(없으면 null). */
  String plainCompare(String column) {
    int where = upper.indexOf("WHERE");
    if (where < 0) {
      return null;
    }
    Matcher m =
        Pattern.compile(
                "(?i)(?<![\\w.$(])(?:[\\w$]+\\.)?"
                    + Pattern.quote(column)
                    + "\\s*(?:=|LIKE|IN)\\s*(?:\\?|'[^']*'|\\(\\s*\\?)")
            .matcher(sql);
    while (m.find()) {
      if (m.start() > where) {
        return m.group();
      }
    }
    return null;
  }

  static Pattern column(String column) {
    return Pattern.compile(
        "(?i)(?<![\\w$])(?:[\\w$\"]+\\s*\\.\\s*)?\"?" + Pattern.quote(column) + "\"?(?![\\w$])");
  }

  // ── 해석 ──

  private List<String> selectList() {
    int s = keyword("SELECT", 0);
    if (s < 0) {
      return List.of();
    }
    int from = keyword("FROM", s + 6);
    String list = sql.substring(s + 6, from < 0 ? sql.length() : from);
    return split(list);
  }

  private Map<String, String> writes() {
    Map<String, String> out = new LinkedHashMap<>();
    for (Pattern p : List.of(INSERT, MERGE_INSERT)) {
      Matcher m = p.matcher(sql);
      while (m.find()) {
        int open = m.end() - 1;
        int close = close(open);
        if (close < 0) {
          continue;
        }
        List<String> cols = split(sql.substring(open + 1, close));
        Matcher v = VALUES.matcher(sql.substring(close + 1));
        if (!v.find()) {
          continue;
        }
        int vOpen = close + 1 + v.end() - 1;
        int vClose = close(vOpen);
        if (vClose < 0) {
          continue;
        }
        List<String> vals = split(sql.substring(vOpen + 1, vClose));
        if (vals.size() != cols.size()) {
          continue;
        }
        for (int i = 0; i < cols.size(); i++) {
          out.putIfAbsent(bare(cols.get(i)), vals.get(i).trim());
        }
      }
    }
    Matcher set = SET.matcher(sql);
    while (set.find()) {
      int end = setEnd(set.end());
      for (String a : split(sql.substring(set.end(), end))) {
        int eq = a.indexOf('=');
        if (eq > 0) {
          out.putIfAbsent(bare(a.substring(0, eq)), a.substring(eq + 1).trim());
        }
      }
    }
    return out;
  }

  private static String bare(String col) {
    String c = col.trim().replace("\"", "");
    return c.substring(c.lastIndexOf('.') + 1).trim().toUpperCase(Locale.ROOT);
  }

  /** SET 목록 끝: 깊이 0 의 WHERE·WHEN 등. */
  private int setEnd(int from) {
    int depth = 0;
    for (int i = from; i < sql.length(); i++) {
      char c = sql.charAt(i);
      if (c == '\'') {
        i = quoteEnd(i);
      } else if (c == '(') {
        depth++;
      } else if (c == ')') {
        if (depth == 0) {
          return i;
        }
        depth--;
      } else if (depth == 0 && wordStart(i) && STOP.matcher(sql.substring(i)).find()) {
        return i;
      }
    }
    return sql.length();
  }

  /** 깊이 0 에서 낱말 위치(없으면 -1). */
  private int keyword(String word, int from) {
    int depth = 0;
    for (int i = from; i < sql.length(); i++) {
      char c = sql.charAt(i);
      if (c == '\'') {
        i = quoteEnd(i);
      } else if (c == '(') {
        depth++;
      } else if (c == ')') {
        depth = Math.max(0, depth - 1);
      } else if (depth == 0
          && upper.startsWith(word, i)
          && wordStart(i)
          && (i + word.length() >= sql.length()
              || !Character.isLetterOrDigit(sql.charAt(i + word.length())))) {
        return i;
      }
    }
    return -1;
  }

  private boolean wordStart(int i) {
    return i == 0 || !(Character.isLetterOrDigit(sql.charAt(i - 1)) || sql.charAt(i - 1) == '_');
  }

  private int quoteEnd(int i) {
    int e = sql.indexOf('\'', i + 1);
    return e < 0 ? sql.length() : e;
  }

  /** 여는 괄호에 맞는 닫는 괄호(없으면 -1). */
  private int close(int open) {
    int depth = 0;
    for (int i = open; i < sql.length(); i++) {
      char c = sql.charAt(i);
      if (c == '\'') {
        i = quoteEnd(i);
      } else if (c == '(') {
        depth++;
      } else if (c == ')' && --depth == 0) {
        return i;
      }
    }
    return -1;
  }

  /** 깊이 0 의 쉼표로 가른다. */
  static List<String> split(String s) {
    List<String> out = new ArrayList<>();
    int depth = 0;
    int start = 0;
    boolean quote = false;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\'') {
        quote = !quote;
      } else if (!quote && c == '(') {
        depth++;
      } else if (!quote && c == ')') {
        depth--;
      } else if (!quote && depth == 0 && c == ',') {
        out.add(s.substring(start, i));
        start = i + 1;
      }
    }
    if (start < s.length() && !s.substring(start).isBlank()) {
      out.add(s.substring(start));
    }
    return out;
  }
}
