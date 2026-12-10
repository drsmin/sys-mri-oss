package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.php.PhpModel.Arg;
import io.github.drsmin.sysmri.lang.php.PhpModel.Chain;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import io.github.drsmin.sysmri.lang.php.PhpModel.RootKind;
import io.github.drsmin.sysmri.lang.php.PhpModel.Seg;
import io.github.drsmin.sysmri.lang.php.PhpModel.Str;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * SQL 문자열을 실행하는 곳 → QUERY·EXECUTES·READS·WRITES(D-142). PDO·mysqli·Doctrine DBAL·Laravel {@code
 * DB::select}· WordPress {@code $wpdb} 의 메서드와 {@code mysqli_query}·{@code pg_query} 같은 함수의 SQL 인자를
 * 본다. 변수에 담아 넘기면 같은 함수 안의 대입({@code $sql = "..."; $sql .= "..."})을 따라간다. 문자열이 SQL 처럼 보일 때만 낸다.
 */
final class PhpSql {

  /** SQL 을 첫 인자로 받는 메서드. */
  private static final Set<String> METHODS =
      Set.of(
          "query",
          "prepare",
          "exec",
          "execute",
          "select",
          "selectone",
          "insert",
          "update",
          "delete",
          "statement",
          "unprepared",
          "affectingstatement",
          "executequery",
          "executestatement",
          "executeupdate",
          "fetchall",
          "fetchallassociative",
          "fetchassociative",
          "fetchone",
          "fetchcolumn",
          "fetchassoc",
          "fetchfirstcolumn",
          "fetchnumeric",
          "createnativequery",
          "get_results",
          "get_row",
          "get_var",
          "get_col",
          "cursor",
          "selectraw",
          "sql",
          "rawquery");

  /** SQL 인자 위치(0부터) — 함수. */
  private static final Map<String, Integer> FUNCS =
      Map.ofEntries(
          Map.entry("mysql_query", 0),
          Map.entry("mysqli_query", 1),
          Map.entry("mysqli_prepare", 1),
          Map.entry("mysqli_real_query", 1),
          Map.entry("mysqli_multi_query", 1),
          Map.entry("pg_query", 1),
          Map.entry("pg_query_params", 1),
          Map.entry("pg_prepare", 2),
          Map.entry("sqlsrv_query", 1),
          Map.entry("sqlsrv_prepare", 1),
          Map.entry("oci_parse", 1),
          Map.entry("odbc_exec", 1),
          Map.entry("db2_exec", 1),
          Map.entry("sqlite_query", 1));

  private final PhpLinker out;

  PhpSql(PhpLinker out) {
    this.out = out;
  }

  void chain(PhpFile f, Func fn, Chain c) {
    if (c.root() == RootKind.FUNC) {
      Integer at = FUNCS.get(c.text().toLowerCase(Locale.ROOT).replaceFirst("^\\\\", ""));
      if (at != null) {
        List<Arg> args = c.rootArgs();
        int k = c.text().equalsIgnoreCase("pg_query") && args.size() == 1 ? 0 : at;
        use(f, fn, c, k < args.size() ? args.get(k) : null, c.text(), c.line());
      }
    }
    for (Seg s : c.segs()) {
      if (s.call() && METHODS.contains(s.name().toLowerCase(Locale.ROOT)) && !s.args().isEmpty()) {
        use(f, fn, c, s.args().get(0), s.name(), s.line());
      }
    }
  }

  private void use(PhpFile f, Func fn, Chain c, Arg a, String via, int line) {
    if (a == null) {
      return;
    }
    Str v = PhpToks.value(a.toks(), fn.strs());
    if (v == null) {
      return;
    }
    String sql = PhpToks.normalize(v.text());
    if (!PhpToks.looksLikeSql(sql)) {
      return;
    }
    String from = PhpLinker.funcId(f, fn);
    String id = "sql:" + from.substring(PhpLinker.LANGUAGE.length() + 1) + "@" + line;
    String where = f.path() + ":" + line;
    if (out.node(queryNode(id, fn.name() + "@" + line, where, v, sql, via))) {
      tables(id, where, sql);
    }
    Map<String, String> e = new TreeMap<>();
    e.put("location", where);
    if (c.loop() != null) {
      e.put("loop", c.loop());
    }
    out.edge(from, id, EdgeKind.EXECUTES, e);
  }

  private static CodeNode queryNode(
      String id, String name, String where, Str v, String sql, String via) {
    SqlTables.Analysis an = SqlTables.analyze(sql);
    Map<String, String> a = new TreeMap<>();
    a.put("sql.type", an.type());
    a.put("sql.parser", an.parser());
    a.put("text.sql", v.text().strip());
    a.put("php.via", via);
    if (v.dynamic()) {
      a.put("sql.dynamic", "1");
    }
    return new CodeNode(id, NodeKind.QUERY, PhpLinker.LANGUAGE, name, where, a);
  }

  private void tables(String id, String where, String sql) {
    SqlTables.Analysis an = SqlTables.analyze(sql);
    for (String t : an.reads()) {
      table(id, where, t, an, false);
    }
    for (String t : an.writes()) {
      table(id, where, t, an, true);
    }
  }

  private void table(String id, String where, String name, SqlTables.Analysis an, boolean write) {
    String t = bare(name);
    out.node(tableNode(t, where, "unknown", null));
    Map<String, String> a = new TreeMap<>();
    a.put("location", where);
    a.put("crud", SqlTables.crud(an.type(), write));
    String cols = an.columnsOf(name);
    if (cols != null) {
      a.put("sql.columns", cols);
    }
    out.edge(id, "table:" + t, write ? EdgeKind.WRITES : EdgeKind.READS, a);
  }

  static CodeNode tableNode(String t, String where, String kind, String model) {
    Map<String, String> ta = new TreeMap<>();
    ta.put("table.kind", kind);
    ta.put("table.declared", "false");
    if (model != null) {
      ta.put("php.model", model);
    }
    return new CodeNode("table:" + t, NodeKind.TABLE, PhpLinker.LANGUAGE, t, where, ta);
  }

  static String bare(String table) {
    String t = table.replace("`", "").replace("\"", "").replace("{", "").replace("}", "");
    t = t.replaceFirst("^:p", "");
    return t.substring(t.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
  }
}
