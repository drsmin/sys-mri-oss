package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer.Result;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Cls;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModules.ClassSym;
import io.github.drsmin.sysmri.lang.python.PyModules.FuncSym;
import io.github.drsmin.sysmri.lang.python.PyModules.Sym;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Python 파일들 → 그래프(D-107). 파일·클래스·함수 노드와 CONTAINS, 호출(CALLS), SQL(QUERY·EXECUTES·READS·WRITES),
 * 진입점({@link PyRoutes}) 을 낸다. 호출 신뢰도: 이름이 그대로 풀리면 표시 없음(높음), 지역·속성 타입으로 풀면 {@code medium}, 받는 쪽을
 * 모르고 프로젝트에 하나뿐인 메서드 이름으로 이으면 {@code low}(후보).
 */
final class PyLinker {

  static final String LANGUAGE = "python";

  /** 이름만으로 잇지 않는 흔한 메서드 이름. */
  private static final Set<String> COMMON =
      Set.of(
          "get",
          "set",
          "add",
          "save",
          "update",
          "delete",
          "create",
          "remove",
          "run",
          "close",
          "open",
          "read",
          "write",
          "load",
          "dump",
          "dumps",
          "loads",
          "send",
          "copy",
          "append",
          "extend",
          "items",
          "keys",
          "values",
          "format",
          "join",
          "split",
          "strip",
          "lower",
          "upper",
          "replace",
          "find",
          "filter",
          "first",
          "all",
          "count",
          "commit",
          "rollback",
          "execute",
          "fetchone",
          "fetchall",
          "query",
          "flush",
          "refresh",
          "render",
          "process");

  private final PyModules mods;
  private final Map<String, CodeNode> nodes = new LinkedHashMap<>();
  private final Map<CodeEdge.Key, CodeEdge> edges = new LinkedHashMap<>();
  private final Map<String, List<FuncSym>> byMethodName = new HashMap<>();
  private final PySql sql;
  private final PyAgents agents;

  private PyLinker(List<PyFile> files) {
    this.mods = new PyModules(files);
    this.sql = new PySql(mods, this);
    this.agents = new PyAgents(mods);
  }

  static Result link(List<PyFile> files) {
    PyLinker l = new PyLinker(files);
    PyRoutes routes = new PyRoutes(l.mods);
    routes.collect();
    l.agents.collect();
    l.declare(routes.handlers());
    l.sql.models();
    l.mods.files().forEach((m, f) -> f.funcs().forEach(fn -> l.calls(m, fn)));
    l.mods.files().forEach((m, f) -> f.funcs().forEach(fn -> l.sql.uses(m, fn)));
    routes.emit(l);
    l.agents.emit(l);
    return new Result(List.copyOf(l.nodes.values()), List.copyOf(l.edges.values()));
  }

  // ---- 노드 ----

  private void declare(Set<String> handlers) {
    mods.files()
        .forEach(
            (m, f) -> {
              String fileId = "file:" + f.path();
              String fileName = f.path().substring(f.path().lastIndexOf('/') + 1);
              node(
                  new CodeNode(
                      fileId,
                      NodeKind.CONTAINER,
                      LANGUAGE,
                      fileName,
                      f.path() + ":1",
                      Map.of("py.module", m)));
              for (Cls c : f.classes()) {
                node(typeNode(m, f, c));
                int dot = c.qual().lastIndexOf('.');
                contains(
                    dot < 0 ? fileId : typeId(m, c.qual().substring(0, dot)), typeId(m, c.qual()));
              }
              for (Func fn : f.funcs()) {
                String id = funcId(m, fn);
                node(funcNode(m, f, fn, handlers.contains(id)));
                contains(fn.cls() == null ? fileId : typeId(m, fn.cls()), id);
                if (fn.cls() != null) {
                  byMethodName
                      .computeIfAbsent(fn.name(), k -> new ArrayList<>())
                      .add(new FuncSym(m, fn));
                }
              }
            });
  }

  private static CodeNode typeNode(String m, PyFile f, Cls c) {
    Map<String, String> a = new TreeMap<>();
    a.put("py.module", m);
    if (!c.bases().isEmpty()) {
      a.put("py.bases", String.join(",", c.bases()));
    }
    if (!c.decos().isEmpty()) {
      a.put("py.decorators", String.join(",", c.decos().stream().map(Call::target).toList()));
    }
    if (c.table() != null) {
      a.put("py.table", c.table());
    }
    String simple = c.qual().substring(c.qual().lastIndexOf('.') + 1);
    return new CodeNode(
        typeId(m, c.qual()), NodeKind.TYPE, LANGUAGE, simple, f.path() + ":" + c.line(), a);
  }

  private static CodeNode funcNode(String m, PyFile f, Func fn, boolean handler) {
    Map<String, String> a = new TreeMap<>();
    a.put("py.module", m);
    if (!fn.decos().isEmpty()) {
      a.put("py.decorators", String.join(",", fn.decos().stream().map(Call::target).toList()));
    }
    if (handler) {
      a.put("py.handler", "true");
    }
    String name =
        fn.cls() != null
            ? fn.cls().substring(fn.cls().lastIndexOf('.') + 1) + "." + fn.name()
            : m.substring(m.lastIndexOf('.') + 1) + "." + fn.qual();
    return new CodeNode(
        funcId(m, fn), NodeKind.FUNCTION, LANGUAGE, name, f.path() + ":" + fn.line(), a);
  }

  static String typeId(String module, String qual) {
    return LANGUAGE + ":" + module + "." + qual;
  }

  static String funcId(String module, Func fn) {
    if (fn.cls() != null) {
      return typeId(module, fn.cls()) + "#" + fn.name();
    }
    return LANGUAGE + ":" + module + "#" + fn.qual();
  }

  boolean node(CodeNode n) {
    Map<String, String> more = agents == null ? null : agents.extra.get(n.id());
    if (more != null && !more.isEmpty()) {
      Map<String, String> a = new TreeMap<>(n.attributes());
      more.forEach(a::putIfAbsent);
      n = new CodeNode(n.id(), n.kind(), n.language(), n.name(), n.location(), a);
    }
    return nodes.putIfAbsent(n.id(), n) == null;
  }

  void edge(String from, String to, EdgeKind kind, Map<String, String> attrs) {
    CodeEdge e = new CodeEdge(from, to, kind, EdgeOrigin.STATIC, attrs);
    CodeEdge had = edges.putIfAbsent(e.key(), e);
    if (had != null && attrs.containsKey("loop") && !had.attributes().containsKey("loop")) {
      Map<String, String> merged = new TreeMap<>(had.attributes());
      merged.put("loop", attrs.get("loop"));
      edges.put(e.key(), new CodeEdge(from, to, kind, EdgeOrigin.STATIC, merged));
    }
  }

  private void contains(String from, String to) {
    CodeEdge e = new CodeEdge(from, to, EdgeKind.CONTAINS);
    edges.putIfAbsent(e.key(), e);
  }

  // ---- 호출 ----

  private void calls(String m, Func fn) {
    String from = funcId(m, fn);
    String path = mods.files().get(m).path();
    for (Call c : fn.calls()) {
      Target t = target(m, fn, c);
      if (t == null || t.id().equals(from)) {
        continue;
      }
      Map<String, String> a = new TreeMap<>();
      a.put("location", path + ":" + c.line());
      if (!t.confidence().equals("high")) {
        a.put("confidence", t.confidence());
        a.put("py.resolution", t.how());
      }
      if (c.loop() != null) {
        a.put("loop", c.loop());
      }
      edge(from, t.id(), EdgeKind.CALLS, a);
    }
  }

  /** 호출 대상과 신뢰도. */
  private record Target(String id, String confidence, String how) {}

  private Target target(String m, Func fn, Call c) {
    String t = c.target();
    if (t.startsWith("?.") || t.startsWith("super.")) {
      return byName(c.last(), t.startsWith("super.") ? null : "name-only");
    }
    String head = t.contains(".") ? t.substring(0, t.indexOf('.')) : t;
    if ((head.equals("self") || head.equals("cls")) && fn.cls() != null) {
      return t.equals(head) ? ownClass(m, fn) : self(m, fn, t.substring(head.length() + 1));
    }
    Target typed = typed(m, fn, t);
    if (typed != null) {
      return typed;
    }
    Target direct = callable(mods.dotted(m, t), "high", "name");
    if (direct != null || !t.contains(".")) {
      return direct;
    }
    return byName(c.last(), "name-only");
  }

  /** {@code cls(...)} = 자기 클래스 생성. */
  private Target ownClass(String m, Func fn) {
    Cls own = mods.cls(m, fn.cls());
    return own == null ? null : callable(new ClassSym(m, own), "high", "cls");
  }

  /** {@code self.m()}·{@code self.repo.m()}. */
  private Target self(String m, Func fn, String rest) {
    ClassSym own = new ClassSym(m, mods.cls(m, fn.cls()));
    if (own.cls() == null) {
      return null;
    }
    if (!rest.contains(".")) {
      return callable(mods.member(own, rest, 0), "high", "self");
    }
    String attr = rest.substring(0, rest.indexOf('.'));
    String type = attrType(m, fn, own, attr);
    ClassSym cs = mods.typeOf(m, type);
    if (cs == null) {
      return byName(rest.substring(rest.lastIndexOf('.') + 1), "name-only");
    }
    return walk(cs, rest.substring(attr.length() + 1), "self-attr");
  }

  /** {@code self.x} 의 타입: 이 함수 → {@code __init__} → 클래스 속성 주석 순. */
  private String attrType(String m, Func fn, ClassSym own, String attr) {
    String t = fn.types().get("self." + attr);
    if (t != null) {
      return t;
    }
    for (ClassSym c : mods.lineage(own)) {
      Func init = mods.func(c.module(), c.cls().qual() + ".__init__");
      if (init != null && init.types().containsKey("self." + attr)) {
        return init.types().get("self." + attr);
      }
      if (c.cls().types().containsKey(attr)) {
        return c.cls().types().get(attr);
      }
    }
    return null;
  }

  /** 지역 이름의 타입으로({@code repo.find()} 에서 {@code repo: Repo}). */
  private Target typed(String m, Func fn, String t) {
    int dot = t.indexOf('.');
    if (dot < 0) {
      return null;
    }
    String type = fn.types().get(t.substring(0, dot));
    ClassSym cs = mods.typeOf(m, type);
    return cs == null ? null : walk(cs, t.substring(dot + 1), "local-type");
  }

  private Target walk(ClassSym start, String rest, String how) {
    Sym s = start;
    for (String part : rest.split("\\.")) {
      s = s == null ? null : mods.member(s, part, 0);
    }
    return callable(s, "medium", how);
  }

  /** 함수면 그 함수, 클래스면 {@code __init__}(정의된 것만). */
  private Target callable(Sym s, String confidence, String how) {
    if (s instanceof FuncSym f) {
      return new Target(funcId(f.module(), f.func()), confidence, how);
    }
    if (s instanceof ClassSym c) {
      Sym init = mods.member(c, "__init__", 0);
      return init instanceof FuncSym f
          ? new Target(funcId(f.module(), f.func()), confidence, how)
          : null;
    }
    return null;
  }

  /** 받는 쪽을 모를 때: 프로젝트에 하나뿐인 메서드 이름이면 후보로. */
  private Target byName(String name, String how) {
    if (how == null || name.startsWith("__") || name.length() < 4 || COMMON.contains(name)) {
      return null;
    }
    List<FuncSym> hits = byMethodName.getOrDefault(name, List.of());
    if (hits.size() != 1) {
      return null;
    }
    return new Target(funcId(hits.get(0).module(), hits.get(0).func()), "low", how);
  }

  PyModules modules() {
    return mods;
  }
}
