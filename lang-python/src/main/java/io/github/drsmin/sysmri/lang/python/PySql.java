package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Cls;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModel.SqlUse;
import io.github.drsmin.sysmri.lang.python.PyModules.ClassSym;
import io.github.drsmin.sysmri.lang.python.PyModules.Sym;
import io.github.drsmin.sysmri.lang.python.PyModules.VarSym;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * SQL 실행 지점 → QUERY 노드·EXECUTES·READS·WRITES(D-107). 문자열 리터럴이면 실행 지점마다 노드 하나({@code
 * sql:<모듈>#<함수>@<줄>}), 모듈 상수를 넘기면 상수마다 노드 하나({@code sql:<모듈>.<이름>}, 여러 함수가 함께 쓴다). ORM 모델의 {@code
 * __tablename__}·{@code db_table} 은 TABLE 노드로만 낸다(ORM 질의를 SQL 로 바꾸지는 않는다).
 */
final class PySql {

  private final PyModules mods;
  private final PyLinker out;

  PySql(PyModules mods, PyLinker out) {
    this.mods = mods;
    this.out = out;
  }

  /** 함수 하나의 SQL 실행 지점. */
  void uses(String m, Func fn) {
    String path = mods.files().get(m).path();
    for (SqlUse u : fn.sqls()) {
      if (u.via().startsWith("orm:")) {
        orm(m, fn, u);
        continue;
      }
      Resolved r = resolve(m, fn, u);
      if (r == null || !PyStrings.looksLikeSql(r.text())) {
        continue;
      }
      if (out.node(queryNode(r, u))) {
        tables(r);
      }
      Map<String, String> a = new TreeMap<>();
      a.put("location", path + ":" + u.line());
      if (u.loop() != null) {
        a.put("loop", u.loop());
      }
      out.edge(PyLinker.funcId(m, fn), r.id(), EdgeKind.EXECUTES, a);
    }
  }

  /** ORM 조작 하나 → QUERY(본문 없음, {@code sql.type=ORM}) 와 모델 테이블 READS·WRITES. 모델·테이블을 못 풀면 버린다. */
  private void orm(String m, Func fn, SqlUse u) {
    ClassSym model = mods.typeOf(m, u.ref());
    String table = model == null ? null : tableOf(model);
    if (table == null) {
      return;
    }
    String path = mods.files().get(m).path();
    String where = path + ":" + u.line();
    String op = u.via().substring(4);
    String simple = model.cls().qual().substring(model.cls().qual().lastIndexOf('.') + 1);
    String id = "orm:" + m + "#" + fn.qual() + "@" + u.line() + ":" + simple;
    Map<String, String> a = new TreeMap<>();
    a.put("sql.type", "ORM");
    a.put("py.orm", op);
    a.put("py.model", PyLinker.typeId(model.module(), model.cls().qual()));
    if (out.node(
        new CodeNode(id, NodeKind.QUERY, PyLinker.LANGUAGE, simple + "(" + op + ")", where, a))) {
      String t = bare(table);
      ormTable(t, model);
      String writes = op.replace("R", "");
      if (op.contains("R")) {
        out.edge(id, "table:" + t, EdgeKind.READS, Map.of("location", where, "crud", "R"));
      }
      if (!writes.isEmpty()) {
        out.edge(id, "table:" + t, EdgeKind.WRITES, Map.of("location", where, "crud", writes));
      }
    }
    Map<String, String> e = new TreeMap<>();
    e.put("location", where);
    if (u.loop() != null) {
      e.put("loop", u.loop());
    }
    out.edge(PyLinker.funcId(m, fn), id, EdgeKind.EXECUTES, e);
  }

  /**
   * 모델의 테이블: {@code __tablename__}·{@code Meta.db_table}, SQLModel {@code table=True} 는 클래스 이름 소문자,
   * Django 모델({@code <앱>.models} 의 {@code models.Model} 하위)은 {@code <앱>_<클래스 소문자>}.
   */
  private String tableOf(ClassSym c) {
    if (c.cls().table() != null) {
      return c.cls().table();
    }
    String m = c.module();
    boolean django =
        (m.endsWith(".models") || m.equals("models"))
            && c.cls().bases().stream().anyMatch(b -> b.endsWith("Model"));
    if (!django) {
      return null;
    }
    String app = m.equals("models") ? "" : m.substring(0, m.length() - ".models".length());
    app = app.substring(app.lastIndexOf('.') + 1);
    String simple = c.cls().qual().substring(c.cls().qual().lastIndexOf('.') + 1);
    return (app.isEmpty() ? "" : app + "_") + simple.toLowerCase(Locale.ROOT);
  }

  private void ormTable(String t, ClassSym model) {
    Map<String, String> a = new TreeMap<>();
    a.put("table.kind", "orm");
    a.put("table.declared", "false");
    a.put("py.model", PyLinker.typeId(model.module(), model.cls().qual()));
    String loc = mods.files().get(model.module()).path() + ":" + model.cls().line();
    out.node(new CodeNode("table:" + t, NodeKind.TABLE, PyLinker.LANGUAGE, t, loc, a));
  }

  /** ORM 모델 테이블 선언. */
  void models() {
    mods.files()
        .forEach(
            (m, f) -> {
              for (Cls c : f.classes()) {
                if (c.table() != null) {
                  Map<String, String> a = new TreeMap<>();
                  a.put("table.kind", "orm");
                  a.put("table.declared", "false");
                  a.put("py.model", PyLinker.typeId(m, c.qual()));
                  String t = bare(c.table());
                  out.node(
                      new CodeNode(
                          "table:" + t,
                          NodeKind.TABLE,
                          PyLinker.LANGUAGE,
                          t,
                          f.path() + ":" + c.line(),
                          a));
                }
              }
            });
  }

  private record Resolved(String id, String name, String text, String location, boolean dynamic) {}

  private Resolved resolve(String m, Func fn, SqlUse u) {
    String path = mods.files().get(m).path();
    if (u.sql() != null) {
      String name = u.ref() != null ? fn.qual() + "." + u.ref() : fn.qual() + "@" + u.line();
      String id = "sql:" + m + "#" + fn.qual() + "@" + u.line();
      return new Resolved(id, name, u.sql(), path + ":" + u.line(), u.dynamic());
    }
    Sym s = mods.dotted(m, u.ref());
    if (!(s instanceof VarSym v) || v.assign().str() == null) {
      return null;
    }
    Assign a = v.assign();
    String where = mods.files().get(v.module()).path() + ":" + a.line();
    return new Resolved(
        "sql:" + v.module() + "." + a.name(), a.name(), a.str(), where, a.dynamic());
  }

  private static CodeNode queryNode(Resolved r, SqlUse u) {
    SqlTables.Analysis an = SqlTables.analyze(PyStrings.normalize(r.text()));
    Map<String, String> a = new TreeMap<>();
    a.put("sql.type", an.type());
    a.put("sql.parser", an.parser());
    a.put("text.sql", r.text().strip());
    a.put("py.via", u.via());
    if (r.dynamic()) {
      a.put("sql.dynamic", "1");
    }
    return new CodeNode(r.id(), NodeKind.QUERY, PyLinker.LANGUAGE, r.name(), r.location(), a);
  }

  private void tables(Resolved r) {
    SqlTables.Analysis an = SqlTables.analyze(PyStrings.normalize(r.text()));
    for (String t : an.reads()) {
      table(r, t, an, false);
    }
    for (String t : an.writes()) {
      table(r, t, an, true);
    }
  }

  private void table(Resolved r, String name, SqlTables.Analysis an, boolean write) {
    String t = bare(name);
    Map<String, String> ta = new TreeMap<>();
    ta.put("table.kind", "unknown");
    ta.put("table.declared", "false");
    out.node(new CodeNode("table:" + t, NodeKind.TABLE, PyLinker.LANGUAGE, t, r.location(), ta));
    Map<String, String> a = new TreeMap<>();
    a.put("location", r.location());
    a.put("crud", SqlTables.crud(an.type(), write));
    String cols = an.columnsOf(name);
    if (cols != null) {
      a.put("sql.columns", cols);
    }
    out.edge(r.id(), "table:" + t, write ? EdgeKind.WRITES : EdgeKind.READS, a);
  }

  private static String bare(String table) {
    return table.substring(table.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
  }
}
