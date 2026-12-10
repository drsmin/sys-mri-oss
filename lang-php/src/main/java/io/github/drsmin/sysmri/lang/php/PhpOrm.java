package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.php.PhpModel.Arg;
import io.github.drsmin.sysmri.lang.php.PhpModel.Chain;
import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import io.github.drsmin.sysmri.lang.php.PhpModel.RootKind;
import io.github.drsmin.sysmri.lang.php.PhpModel.Seg;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * ORM 조작 → QUERY(본문 없음, {@code sql.type=ORM})·모델 테이블 READS·WRITES(D-142). Eloquent 모델 정적 호출({@code
 * User::where(...)->get()})·인스턴스 조작({@code $user->save()})·관계({@code $user->articles()->create()}),
 * Laravel {@code DB::table('t')} 질의 빌더, Doctrine 리포지토리({@code find*}·{@code
 * createQueryBuilder})·{@code persist}·{@code remove} 를 센다. 모델·테이블을 못 풀면 버린다.
 */
final class PhpOrm {

  private static final Set<String> RELATIONS =
      Set.of(
          "hasmany",
          "hasone",
          "belongsto",
          "belongstomany",
          "morphmany",
          "morphone",
          "morphtomany",
          "hasmanythrough",
          "hasonethrough",
          "morphedbymany");

  private static final Set<String> INSTANCE =
      Set.of(
          "save",
          "update",
          "delete",
          "forcedelete",
          "increment",
          "decrement",
          "push",
          "restore",
          "touch",
          "refresh",
          "fresh",
          "load",
          "loadmissing");

  private static final Set<String> DOCTRINE_READ =
      Set.of("createquerybuilder", "find", "findby", "findoneby", "findall", "count", "matching");

  /**
   * 모델 하나.
   *
   * @param fqn 클래스
   * @param table 테이블(대문자)
   * @param kind eloquent·doctrine
   * @param relations 관계 메서드(소문자) → 상대 모델 FQN
   */
  record Model(String fqn, String table, String kind, Map<String, String> relations) {}

  private final PhpIndex idx;
  private final PhpLinker out;
  private final Map<String, Model> models = new HashMap<>();
  private final Map<String, String> repos = new HashMap<>();
  private final Map<String, String> repoVars = new HashMap<>();

  private final PhpCalls calls;

  PhpOrm(PhpIndex idx, PhpLinker out, PhpCalls calls) {
    this.idx = idx;
    this.out = out;
    this.calls = calls;
  }

  /** 모델·엔티티·리포지토리를 모으고 테이블 노드를 낸다. */
  void models() {
    for (Cls c : idx.classes()) {
      if (!c.kind().equals("class")) {
        continue;
      }
      if (idx.extendsAny(
          c, "Eloquent\\Model", "Eloquent", "Foundation\\Auth\\User", "Relations\\Pivot")) {
        String t = idx.strProp(c, "table");
        put(
            new Model(
                c.fqn(),
                PhpSql.bare(t != null ? t : PhpNames.plural(PhpNames.snake(c.simple()))),
                "eloquent",
                relations(c)));
      } else if (c.attr("Entity") != null) {
        entity(c);
      }
      if (idx.extendsAny(c, "ServiceEntityRepository", "EntityRepository")) {
        String e = repoEntity(c);
        if (e != null) {
          repos.putIfAbsent(PhpIndex.key(c.fqn()), e);
        }
      }
    }
    for (Model m : models.values()) {
      Cls c = idx.cls(m.fqn());
      String where = idx.fileOf(c).path() + ":" + c.line();
      out.node(PhpSql.tableNode(m.table(), where, "orm", PhpLinker.typeId(m.fqn())));
    }
  }

  private void put(Model m) {
    models.put(PhpIndex.key(m.fqn()), m);
  }

  private void entity(Cls c) {
    PhpModel.Attr table = c.attr("Table");
    String name = null;
    if (table != null) {
      Arg a = table.named("name") != null ? table.named("name") : table.positional(0);
      name = a == null ? null : a.str();
    }
    put(
        new Model(
            c.fqn(),
            PhpSql.bare(name != null ? name : PhpNames.snake(c.simple())),
            "doctrine",
            Map.of()));
    Arg repo = c.attr("Entity").named("repositoryClass");
    if (repo != null) {
      String r = !repo.classes().isEmpty() ? repo.classes().get(0) : repo.str();
      if (r != null) {
        repos.put(PhpIndex.key(r.startsWith("\\") ? r.substring(1) : r), c.fqn());
      }
    }
  }

  /** {@code parent::__construct($registry, X::class)}. */
  private String repoEntity(Cls c) {
    PhpIndex.Hit init = idx.method(c.fqn(), "__construct");
    if (init == null) {
      return null;
    }
    for (Chain ch : init.func().chains()) {
      if (ch.root() == RootKind.STATIC && ch.text().equals("parent") && ch.first() != null) {
        for (Arg a : ch.first().args()) {
          if (!a.classes().isEmpty()) {
            return a.classes().get(0);
          }
        }
      }
    }
    return null;
  }

  private Map<String, String> relations(Cls c) {
    Map<String, String> out = new HashMap<>();
    for (PhpFile f : idx.files()) {
      for (Func fn : f.funcs()) {
        if (!c.fqn().equals(fn.cls())) {
          continue;
        }
        for (Chain ch : fn.chains()) {
          String target = relationTarget(ch);
          if (target != null) {
            out.put(
                PhpIndex.key(fn.name()), target.startsWith("\\") ? target.substring(1) : target);
          }
        }
      }
    }
    return out;
  }

  /** {@code $this->hasMany(X::class)} 의 X. */
  private static String relationTarget(Chain ch) {
    Seg s = ch.first();
    if (ch.root() != RootKind.VAR || !ch.text().equals("this") || s == null) {
      return null;
    }
    if (!RELATIONS.contains(PhpIndex.key(s.name())) || s.args().isEmpty()) {
      return null;
    }
    Arg a = s.args().get(0);
    return !a.classes().isEmpty() ? a.classes().get(0) : a.str();
  }

  Model model(String fqn) {
    return fqn == null ? null : models.get(PhpIndex.key(fqn));
  }

  // ---- 조작 ----

  void chain(PhpFile f, Func fn, Chain c, PhpCalls.Walk w) {
    List<String> names = c.names();
    if (c.root() == RootKind.STATIC && c.first() != null && c.first().call()) {
      Model m = model(c.text());
      if (m != null) {
        emit(new Site(f, fn, c.loop(), c.line()), m.table(), m.fqn(), op(names));
        return;
      }
      if (c.text().equals("DB") || c.text().endsWith("\\DB")) {
        facade(f, fn, c, names);
        return;
      }
    }
    for (int i = 0; i < c.segs().size(); i++) {
      if (segment(f, fn, c, w, i)) {
        return;
      }
    }
  }

  /** 마디 i 에서 조작을 찾았으면 true. */
  private boolean segment(PhpFile f, Func fn, Chain c, PhpCalls.Walk w, int i) {
    Seg s = c.segs().get(i);
    String name = PhpIndex.key(s.name());
    if (!s.call()) {
      return false;
    }
    String recv = i < w.recv().size() ? w.recv().get(i) : null;
    if (recv == null && i == 0 && c.root() == RootKind.VAR) {
      recv = c.text().equals("this") ? fn.cls() : calls.local(fn, c.text());
    }
    List<String> rest = c.names().subList(i + 1, c.names().size());
    Model m = model(recv);
    Model rel = m == null ? null : model(m.relations().get(name));
    if (rel != null) {
      emit(
          new Site(f, fn, c.loop(), s.line()),
          rel.table(),
          rel.fqn(),
          rest.isEmpty() ? "R" : op(rest));
      return true;
    }
    if (m != null && INSTANCE.contains(name)) {
      emit(new Site(f, fn, c.loop(), s.line()), m.table(), m.fqn(), op(List.of(name)));
      return true;
    }
    return doctrine(f, fn, c, s, recv, rest);
  }

  private boolean doctrine(PhpFile f, Func fn, Chain c, Seg s, String recv, List<String> rest) {
    String name = PhpIndex.key(s.name());
    if (name.equals("getrepository")
        && !s.args().isEmpty()
        && !s.args().get(0).classes().isEmpty()) {
      return repository(f, fn, c, s, rest.isEmpty());
    }
    String entity = entity(f, fn, c, s, recv);
    if (entity != null
        && DOCTRINE_READ.contains(name)
        && idx.method(recv == null ? "" : recv, s.name()) == null) {
      return emitModel(f, fn, c, s.line(), entity, "R");
    }
    return manager(f, fn, c, s);
  }

  /** {@code getRepository(X::class)} — 변수에 담으면 기억, 바로 쓰면 읽기. */
  private boolean repository(PhpFile f, Func fn, Chain c, Seg s, boolean last) {
    String e = s.args().get(0).classes().get(0);
    if (last && c.assign() != null) {
      repoVars.put(PhpLinker.funcId(f, fn) + "$" + c.assign(), e);
      return true;
    }
    return emitModel(f, fn, c, s.line(), e, "R");
  }

  private String entity(PhpFile f, Func fn, Chain c, Seg s, String recv) {
    String entity = recv == null ? null : repos.get(PhpIndex.key(recv));
    if (entity == null && c.root() == RootKind.VAR && c.first() == s) {
      entity = repoVars.get(PhpLinker.funcId(f, fn) + "$" + c.text());
    }
    return entity;
  }

  /** {@code $em->persist($x)}·{@code remove($x)}. */
  private boolean manager(PhpFile f, Func fn, Chain c, Seg s) {
    String name = PhpIndex.key(s.name());
    if (!(name.equals("persist") || name.equals("remove")) || s.args().isEmpty()) {
      return false;
    }
    String v = s.args().get(0).var();
    String type = v == null ? null : calls.local(fn, v);
    return type != null && emitModel(f, fn, c, s.line(), type, name.equals("remove") ? "D" : "CU");
  }

  private boolean emitModel(PhpFile f, Func fn, Chain c, int line, String fqn, String op) {
    Model m = model(fqn);
    if (m == null) {
      return false;
    }
    emit(new Site(f, fn, c.loop(), line), m.table(), m.fqn(), op);
    return true;
  }

  /** {@code DB::table('users')->where(...)->get()}. */
  private void facade(PhpFile f, Func fn, Chain c, List<String> names) {
    for (int i = 0; i < c.segs().size(); i++) {
      Seg s = c.segs().get(i);
      if (s.call()
          && s.name().equals("table")
          && !s.args().isEmpty()
          && s.args().get(0).str() != null) {
        String t = s.args().get(0).str().split("\\s+")[0];
        List<String> rest = names.subList(i + 1, names.size());
        emit(
            new Site(f, fn, c.loop(), s.line()),
            PhpSql.bare(t),
            null,
            rest.isEmpty() ? "R" : op(rest));
        return;
      }
    }
  }

  /** 마디 이름들 → CRUD 글자. 쓰기가 없으면 R. */
  static String op(List<String> names) {
    StringBuilder sb = new StringBuilder();
    for (String n : names) {
      String k = n.toLowerCase(Locale.ROOT);
      switch (k) {
        case "create",
            "insert",
            "insertgetid",
            "insertorignore",
            "forcecreate",
            "createmany",
            "savemany" ->
            sb.append('C');
        case "firstorcreate" -> sb.append("RC");
        case "updateorcreate", "upsert", "updateorinsert" -> sb.append("RCU");
        case "update", "increment", "decrement", "touch", "restore", "save", "push" ->
            sb.append('U');
        case "delete", "destroy", "forcedelete", "truncate" -> sb.append('D');
        default -> {}
      }
    }
    if (sb.isEmpty()) {
      return "R";
    }
    StringBuilder ordered = new StringBuilder();
    for (char ch : "CRUD".toCharArray()) {
      if (sb.indexOf(String.valueOf(ch)) >= 0) {
        ordered.append(ch);
      }
    }
    return ordered.toString();
  }

  /** 조작이 일어난 곳: 파일·함수·반복문·줄. */
  private record Site(PhpFile f, Func fn, String loop, int line) {}

  private void emit(Site at, String table, String modelFqn, String op) {
    emit(at, table, modelFqn, op, false);
  }

  private void emit(Site at, String table, String modelFqn, String op, boolean binding) {
    PhpFile f = at.f();
    Func fn = at.fn();
    String loop = at.loop();
    int line = at.line();
    String from = PhpLinker.funcId(f, fn);
    String simple = modelFqn == null ? table : modelFqn.substring(modelFqn.lastIndexOf('\\') + 1);
    String id =
        "orm:" + from.substring(PhpLinker.LANGUAGE.length() + 1) + "@" + line + ":" + simple;
    String where = f.path() + ":" + line;
    Map<String, String> a = new TreeMap<>();
    a.put("sql.type", "ORM");
    a.put("php.orm", op);
    if (binding) {
      a.put("php.binding", "true");
    }
    if (modelFqn != null) {
      a.put("php.model", PhpLinker.typeId(modelFqn));
    } else {
      a.put("php.builder", "DB::table");
    }
    if (out.node(
        new CodeNode(id, NodeKind.QUERY, PhpLinker.LANGUAGE, simple + "(" + op + ")", where, a))) {
      if (!out.has("table:" + table)) {
        out.node(PhpSql.tableNode(table, where, "unknown", null));
      }
      String writes = op.replace("R", "");
      if (op.contains("R")) {
        out.edge(id, "table:" + table, EdgeKind.READS, Map.of("location", where, "crud", "R"));
      }
      if (!writes.isEmpty()) {
        out.edge(id, "table:" + table, EdgeKind.WRITES, Map.of("location", where, "crud", writes));
      }
    }
    Map<String, String> e = new TreeMap<>();
    e.put("location", where);
    if (loop != null) {
      e.put("loop", loop);
    }
    out.edge(from, id, EdgeKind.EXECUTES, e);
  }

  /**
   * 라우트 모델 바인딩: 라우트가 가리키는 함수의 인자 타입이 모델·엔티티면 프레임워크가 그 행을 읽어 넘긴다(Laravel 암묵 바인딩·Symfony {@code
   * MapEntity}). 코드에 질의가 없어도 R 로 센다.
   */
  void bindings(java.util.Set<String> handlers) {
    for (PhpFile f : idx.files()) {
      for (Func fn : f.funcs()) {
        if (!handlers.contains(PhpLinker.funcId(f, fn))) {
          continue;
        }
        for (String type : fn.params().values()) {
          Model m = model(type);
          if (m != null) {
            emit(new Site(f, fn, null, fn.line()), m.table(), m.fqn(), "R", true);
          }
        }
      }
    }
  }
}
