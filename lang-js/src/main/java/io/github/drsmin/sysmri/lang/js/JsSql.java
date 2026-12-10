package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Orm;
import io.github.drsmin.sysmri.lang.js.JsModel.Sql;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * SQL·ORM(D-111). 실행 지점마다 QUERY({@code sql:<모듈>#<함수>@<줄>}) 와 읽고 쓰는 TABLE. 태그 템플릿 {@code
 * sql`…`}(postgres.js· {@code @vercel/postgres}·Prisma {@code $queryRaw}) 은 바인드라 동적이 아니고, 문자열을 조립해
 * {@code query()} 에 넘기면 {@code sql.dynamic}. Prisma 는 {@code schema.prisma} 의 모델을 TABLE 로, {@code
 * prisma.<모델>.<조작>()} 을 본문 없는 QUERY({@code sql.type=ORM}) 로 낸다.
 */
final class JsSql {

  private final JsLinker out;
  private final Map<String, JsConfig.Model> byAccessor = new HashMap<>();
  private JsOrmModels orms;

  JsSql(JsLinker out) {
    this.out = out;
  }

  /** Prisma 모델 → TABLE. */
  void models(List<JsConfig.Model> models) {
    for (JsConfig.Model m : models) {
      byAccessor.putIfAbsent(Character.toLowerCase(m.name().charAt(0)) + m.name().substring(1), m);
      Map<String, String> a = new TreeMap<>();
      a.put("table.kind", "orm");
      a.put("table.declared", "false");
      a.put("js.prisma.model", m.name());
      String t = bare(m.table());
      out.node(new CodeNode("table:" + t, NodeKind.TABLE, JsLinker.LANGUAGE, t, m.location(), a));
    }
  }

  void uses(JsFile f, Func fn) {
    String from = JsLinker.funcId(f, fn);
    for (Sql s : fn.body().sqls()) {
      String id = "sql:" + f.module() + "#" + fn.qual() + "@" + s.line();
      String where = f.path() + ":" + s.line();
      SqlTables.Analysis an = SqlTables.analyze(s.text());
      Map<String, String> a = new TreeMap<>();
      a.put("sql.type", an.type());
      a.put("sql.parser", an.parser());
      a.put("text.sql", s.text());
      a.put("js.via", s.via());
      if (s.dynamic()) {
        a.put("sql.dynamic", "1");
      }
      if (out.node(
          new CodeNode(
              id, NodeKind.QUERY, JsLinker.LANGUAGE, fn.qual() + "@" + s.line(), where, a))) {
        an.reads().forEach(t -> table(id, where, t, an, false));
        an.writes().forEach(t -> table(id, where, t, an, true));
      }
      exec(from, id, where, s.loop());
    }
    for (Orm o : fn.body().orms()) {
      orm(f, fn, from, o);
    }
  }

  /** 테이블·컬렉션으로 풀린 ORM 조작 하나 → QUERY(본문 없음, {@code sql.type=ORM}). */
  private void orm(JsFile f, Func fn, String from, Orm o) {
    JsConfig.Model pm = o.recv().contains(".") ? byAccessor.get(o.model()) : null;
    String name;
    String table;
    String lib;
    String crud;
    if (pm != null) {
      name = pm.name();
      table = pm.table();
      lib = "prisma";
      crud = crud(o.op());
    } else {
      JsOrmModels.Found m = orms == null ? null : orms.resolve(f, fn, o.recv());
      if (m == null) {
        return;
      }
      name = m.def().name();
      table = m.def().table();
      lib = m.def().lib();
      crud = JsOrmUse.crud(o.op());
    }
    String where = f.path() + ":" + o.line();
    String id = "orm:" + f.module() + "#" + fn.qual() + "@" + o.line() + ":" + name;
    Map<String, String> a = new TreeMap<>();
    a.put("sql.type", "ORM");
    a.put("js.orm", lib + "." + o.op());
    a.put(lib.equals("prisma") ? "js.prisma.model" : "js.orm.model", name);
    if (out.node(
        new CodeNode(id, NodeKind.QUERY, JsLinker.LANGUAGE, name + "(" + o.op() + ")", where, a))) {
      String t = "table:" + bare(table);
      boolean read = crud.equals("R");
      out.edge(
          id, t, read ? EdgeKind.READS : EdgeKind.WRITES, Map.of("location", where, "crud", crud));
    }
    exec(from, id, where, o.loop());
  }

  /** TypeORM·Mongoose·Drizzle·Sequelize 모델 → TABLE(D-113). */
  void ormModels(JsOrmModels models) {
    this.orms = models;
    for (JsOrmModels.Found x : models.all()) {
      Map<String, String> a = new TreeMap<>();
      a.put("table.kind", "orm");
      a.put("table.declared", "false");
      a.put("js.orm.lib", x.def().lib());
      a.put("js.orm.model", x.def().name());
      if (x.def().lib().equals("mongoose")) {
        a.put("table.store", "mongodb");
      }
      String t = bare(x.def().table());
      out.node(
          new CodeNode(
              "table:" + t,
              NodeKind.TABLE,
              JsLinker.LANGUAGE,
              t,
              x.file().path() + ":" + x.def().line(),
              a));
    }
  }

  private void exec(String from, String id, String where, String loop) {
    Map<String, String> e = new TreeMap<>();
    e.put("location", where);
    if (loop != null) {
      e.put("loop", loop);
    }
    out.edge(from, id, EdgeKind.EXECUTES, e);
  }

  static String crud(String op) {
    if (op.startsWith("find")
        || op.equals("count")
        || op.equals("aggregate")
        || op.equals("groupBy")) {
      return "R";
    }
    if (op.startsWith("create")) {
      return "C";
    }
    if (op.equals("upsert")) {
      return "CU";
    }
    return op.startsWith("update") ? "U" : "D";
  }

  private void table(String qid, String where, String name, SqlTables.Analysis an, boolean write) {
    String t = bare(name);
    Map<String, String> ta = new TreeMap<>();
    ta.put("table.kind", "unknown");
    ta.put("table.declared", "false");
    out.node(new CodeNode("table:" + t, NodeKind.TABLE, JsLinker.LANGUAGE, t, where, ta));
    Map<String, String> a = new TreeMap<>();
    a.put("location", where);
    a.put("crud", SqlTables.crud(an.type(), write));
    String cols = an.columnsOf(name);
    if (cols != null) {
      a.put("sql.columns", cols);
    }
    out.edge(qid, "table:" + t, write ? EdgeKind.WRITES : EdgeKind.READS, a);
  }

  private static String bare(String table) {
    return table.substring(table.lastIndexOf('.') + 1).replace("\"", "").toUpperCase(Locale.ROOT);
  }
}
