package io.github.drsmin.sysmri.core.tuning;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실행 계획 출력(EXPLAIN) 모음 → 실측 행(D-103). 한 파일에 계획 여럿을 붙여 넣는다. 계획이 어느 SQL 것인지는
 *
 * <ul>
 *   <li>표시 줄 {@code -- sql: <문장 id>}(매퍼 {@code ns.id}, 가장 확실 — 동적 SQL 도 확정으로 맞는다) 또는
 *   <li>계획 앞의 {@code EXPLAIN [ANALYZE|PLAN FOR|FORMAT=…] <SQL>;} 문장, Oracle {@code
 *       DBMS_XPLAN.DISPLAY_CURSOR} 의 {@code SQL_ID … child number} 아래 원문
 * </ul>
 *
 * 로 정한다. 읽는 계획: Oracle DBMS_XPLAN 표({@code | Id | Operation | Name |}), MySQL EXPLAIN 표·{@code
 * \G}·JSON·TREE·ANALYZE, PostgreSQL EXPLAIN(ANALYZE). 계획 칸에는 접근 경로만 추린다(예 {@code TABLE ACCESS FULL
 * TB_X}·{@code type=ALL TB_X}·{@code Seq Scan on tb_x}). ANALYZE 결과면 실제 시간·행도 싣는다(한 번 실행 값이라 실행 횟수는
 * 1).
 */
final class ExplainPlans {

  private static final Pattern MARK =
      Pattern.compile("(?i)^\\s*(?:--|#|//|/\\*)\\s*sql\\s*[:=]\\s*([\\w.$#-]+)");
  private static final Pattern EXPLAIN =
      Pattern.compile(
          "(?is)^\\s*EXPLAIN\\s+(?:PLAN\\s+(?:SET\\s+STATEMENT_ID\\s*=\\s*'[^']*'\\s+)?(?:INTO\\s+\\S+\\s+)?FOR\\s+|\\([^)]*\\)\\s*|(?:ANALYZE|EXTENDED|VERBOSE|PARTITIONS)\\s+|FORMAT\\s*=\\s*\\w+\\s+)*");
  private static final Pattern CURSOR =
      Pattern.compile("(?i)^\\s*SQL_ID\\s+(\\w+),\\s*child\\s+number");
  private static final Pattern ORACLE_ROW =
      Pattern.compile("^\\|\\*?\\s*(\\d+)\\s*\\|(\\s*)([^|]+?)\\s*\\|\\s*([^|]*?)\\s*\\|");
  private static final Pattern PG_NODE =
      Pattern.compile(
          "(?i)(Parallel\\s+)?(Seq Scan|Index Only Scan|Index Scan|Bitmap Heap Scan|Bitmap Index Scan|Tid Scan)(?:\\s+Backward)?(?:\\s+using\\s+(\\S+))?(?:\\s+on\\s+(\\S+))?");
  private static final Pattern MYSQL_TREE =
      Pattern.compile(
          "(?i)->\\s*((?:Table scan|Index scan|Index range scan|Index lookup|Single-row index lookup|Covering index scan|Covering index lookup|Full-text index search|Index range scan \\(Multi-Range Read\\)) on \\S+(?: using \\S+)?)");
  private static final Pattern ACTUAL =
      Pattern.compile("(?i)\\(actual time=([0-9.]+)\\.\\.([0-9.]+) rows=([0-9.]+) loops=(\\d+)\\)");
  private static final Pattern PG_EXEC =
      Pattern.compile("(?i)^\\s*Execution Time:\\s*([0-9.]+)\\s*ms");
  private static final Pattern JSON_PAIR =
      Pattern.compile(
          "\"(table_name|access_type|key|Node Type|Relation Name|Index Name)\"\\s*:\\s*\"([^\"]*)\"");

  private static final Pattern VERTICAL = Pattern.compile("^(table|type|key):\\s*(\\S*)$");

  private ExplainPlans() {}

  static boolean looks(String text) {
    return Pattern.compile(
            "(?im)^\\s*EXPLAIN\\b|Plan hash value|^\\|\\s*Id\\s*\\|\\s*Operation|select_type|\"access_type\"|Seq Scan on|->\\s*Table scan on|^\\s*(?:--|#)\\s*sql\\s*[:=]")
        .matcher(text)
        .find();
  }

  /** 계획 하나 모으는 중. */
  private static final class Block {
    String key;
    StringBuilder sql = new StringBuilder();
    boolean sqlOpen;
    boolean cursorText;
    final List<String> plan = new ArrayList<>();
    int line;

    boolean fresh() {
      return sql.length() == 0 && plan.isEmpty();
    }

    /** 블록을 여는 줄이 아닌 줄: 열린 EXPLAIN 문장·커서 원문·계획 중 하나에. */
    void feed(String l) {
      if (sqlOpen) {
        statement(l);
      } else if (cursorText) {
        cursor(l.trim());
      } else {
        plan.add(l);
      }
    }

    private void statement(String l) {
      if (l.isBlank() && sql.length() > 0) {
        sqlOpen = false;
        return;
      }
      int semi = l.indexOf(';');
      sql.append(semi < 0 ? l : l.substring(0, semi)).append(' ');
      sqlOpen = semi < 0;
    }

    private void cursor(String t) {
      if (t.startsWith("Plan hash value")) {
        cursorText = false;
      } else if (!t.matches("-+") && !t.isEmpty()) {
        sql.append(t).append(' ');
      }
    }

    SqlStats.Row row(String name) {
      String text = sql.toString().trim();
      Summary s = summary(plan);
      return new SqlStats.Row(
          key,
          text.isEmpty() ? null : text,
          s.ms >= 0 ? 1 : 0,
          s.ms,
          s.ms,
          s.rows,
          -1,
          s.plan,
          name + ":" + (line + 1));
    }
  }

  static List<SqlStats.Row> rows(String text, String name) {
    String[] lines = text.split("\\R", -1);
    List<Block> blocks = new ArrayList<>();
    Block cur = null;
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i];
      Matcher m = MARK.matcher(l);
      if (m.find()) {
        cur = open(blocks, cur, i, true);
        cur.key = m.group(1);
        continue;
      }
      Matcher e = EXPLAIN.matcher(l);
      if (l.trim().toUpperCase(Locale.ROOT).startsWith("EXPLAIN") && e.lookingAt()) {
        cur = open(blocks, cur, i, false);
        cur.sqlOpen = true;
        l = l.substring(e.end());
      }
      if (CURSOR.matcher(l).find()) {
        cur = open(blocks, cur, i, false);
        cur.cursorText = true;
      } else if (cur != null) {
        cur.feed(l);
      }
    }
    return blocks.stream()
        .filter(b -> b.key != null || !b.sql.toString().isBlank())
        .map(b -> b.row(name))
        .toList();
  }

  /** 표시 줄은 막 연 빈 블록(EXPLAIN 앞)을 이어 쓴다 — {@code -- sql: x} 다음 {@code EXPLAIN …} 이 한 계획. */
  private static Block open(List<Block> blocks, Block cur, int line, boolean mark) {
    if (cur != null && cur.fresh() && !cur.cursorText && (cur.key == null || !mark)) {
      return cur;
    }
    Block b = new Block();
    b.line = line;
    blocks.add(b);
    return b;
  }

  /** 접근 경로 요약·실제 시간(ms)·실제 행. */
  record Summary(String plan, double ms, double rows) {}

  static Summary summary(List<String> lines) {
    Reader r = new Reader();
    lines.forEach(l -> r.line(l.trim()));
    List<String> list = new ArrayList<>(r.ops);
    String plan =
        String.join(", ", list.subList(0, Math.min(8, list.size())))
            + (list.size() > 8 ? " 외 " + (list.size() - 8) : "");
    return new Summary(plan, r.ms, r.rows);
  }

  /** 계획 줄 읽기: 형식마다 한 메서드. */
  private static final class Reader {
    final Set<String> ops = new LinkedHashSet<>();
    double ms = -1;
    double rows = -1;
    MysqlTable my;
    final java.util.Map<String, String> vertical = new java.util.HashMap<>();
    String jsonTable;

    void line(String t) {
      if (t.startsWith("|") && t.toLowerCase(Locale.ROOT).contains("select_type")) {
        my = new MysqlTable(t);
      } else if (my != null && t.startsWith("|")) {
        String row = my.row(t);
        if (row != null) {
          ops.add(row);
        }
      } else if (!oracle(t) && !vertical(t)) {
        json(t);
        tree(t);
        actual(t);
      }
    }

    private boolean oracle(String t) {
      Matcher o = ORACLE_ROW.matcher(t);
      if (!o.find()) {
        return false;
      }
      String op = o.group(3).trim().replaceAll("\\s+", " ");
      String obj = o.group(4).trim();
      if (op.matches("(?i).*(TABLE ACCESS|INDEX|SCAN|CARTESIAN).*")) {
        ops.add(op + (obj.isEmpty() ? "" : " " + obj));
      }
      return true;
    }

    /** MySQL {@code \\G}: table·type·key 세 줄이 모이면 한 접근. */
    private boolean vertical(String t) {
      Matcher v = VERTICAL.matcher(t);
      if (!v.find()) {
        return false;
      }
      vertical.put(v.group(1), v.group(2));
      if (vertical.size() == 3) {
        ops.add(MysqlTable.label(vertical.get("table"), vertical.get("type"), vertical.get("key")));
        vertical.clear();
      }
      return true;
    }

    private void json(String t) {
      Matcher j = JSON_PAIR.matcher(t);
      while (j.find()) {
        String k = j.group(1);
        String v = j.group(2);
        if (k.equals("table_name") || k.equals("Node Type") && v.contains("Scan")) {
          jsonTable = v;
        } else if (k.equals("access_type") && jsonTable != null) {
          ops.add("type=" + v + " " + jsonTable);
        } else if (k.equals("Relation Name") && jsonTable != null && jsonTable.contains("Scan")) {
          ops.add(jsonTable + " on " + v);
          jsonTable = null;
        }
      }
    }

    private void tree(String t) {
      Matcher tree = MYSQL_TREE.matcher(t);
      Matcher pg = PG_NODE.matcher(t);
      if (tree.find()) {
        ops.add(tree.group(1));
      } else if (pg.find() && (pg.group(4) != null || pg.group(3) != null)) {
        ops.add(pg.group(0).trim().replaceAll("\\s+", " "));
      }
    }

    private void actual(String t) {
      Matcher a = ACTUAL.matcher(t);
      if (a.find() && ms < 0) {
        ms = Double.parseDouble(a.group(2)); // 맨 위 노드 = 문장 전체
        rows = Double.parseDouble(a.group(3));
      }
      Matcher pe = PG_EXEC.matcher(t);
      if (pe.find()) {
        ms = Double.parseDouble(pe.group(1));
      }
    }
  }

  /** MySQL EXPLAIN 표(열 위치는 머리 행으로). */
  private static final class MysqlTable {
    final int table;
    final int type;
    final int key;

    MysqlTable(String header) {
      List<String> h = cells(header).stream().map(x -> x.toLowerCase(Locale.ROOT)).toList();
      table = h.indexOf("table");
      type = h.indexOf("type");
      key = h.indexOf("key");
    }

    String row(String line) {
      List<String> c = cells(line);
      if (table < 0
          || type < 0
          || c.size() <= Math.max(table, type)
          || c.get(type).equalsIgnoreCase("type")) {
        return null;
      }
      return label(c.get(table), c.get(type), key >= 0 && key < c.size() ? c.get(key) : "");
    }

    static String label(String table, String type, String key) {
      boolean none = key.isEmpty() || key.equalsIgnoreCase("NULL");
      return "type=" + type + " " + table + (none ? "" : " (key " + key + ")");
    }

    static List<String> cells(String line) {
      String s = line.trim();
      s = s.substring(1, s.endsWith("|") ? s.length() - 1 : s.length());
      List<String> out = new ArrayList<>();
      for (String p : s.split("\\|", -1)) {
        out.add(p.trim());
      }
      return out;
    }
  }
}
