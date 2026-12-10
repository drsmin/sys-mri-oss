package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer.Result;
import io.github.drsmin.sysmri.lang.php.PhpCalls.Target;
import io.github.drsmin.sysmri.lang.php.PhpModel.Attr;
import io.github.drsmin.sysmri.lang.php.PhpModel.Chain;
import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * PHP 파일들 → 그래프(D-142). 파일·클래스·함수 노드와 CONTAINS, 호출(CALLS), SQL·ORM({@link PhpSql}·{@link PhpOrm}),
 * 진입점({@link PhpRoutes})을 낸다.
 */
final class PhpLinker {

  static final String LANGUAGE = "php";

  private final PhpIndex idx;
  private final PhpCalls calls;
  private final Map<String, CodeNode> nodes = new LinkedHashMap<>();
  private final Map<CodeEdge.Key, CodeEdge> edges = new LinkedHashMap<>();

  private PhpLinker(List<PhpFile> files) {
    this.idx = new PhpIndex(files);
    this.calls = new PhpCalls(idx);
  }

  static Result link(List<PhpFile> files) {
    PhpLinker l = new PhpLinker(files);
    PhpRoutes routes = new PhpRoutes(l.idx);
    routes.collect();
    l.declare(routes.handlers());
    PhpOrm orm = new PhpOrm(l.idx, l, l.calls);
    orm.models();
    orm.bindings(routes.handlers());
    PhpSql sql = new PhpSql(l);
    for (PhpFile f : files) {
      for (Func fn : all(f)) {
        l.calls.begin();
        for (Chain c : fn.chains()) {
          PhpCalls.Walk w = l.calls.walk(f, fn, c);
          l.calls(f, fn, c, w);
          sql.chain(f, fn, c);
          orm.chain(f, fn, c, w);
        }
      }
    }
    routes.emit(l);
    return new Result(List.copyOf(l.nodes.values()), List.copyOf(l.edges.values()));
  }

  static List<Func> all(PhpFile f) {
    List<Func> out = new ArrayList<>(f.funcs());
    if (f.main() != null) {
      out.add(f.main());
    }
    return out;
  }

  // ---- 노드 ----

  private void declare(Set<String> handlers) {
    for (PhpFile f : idx.files()) {
      String fileId = "file:" + f.path();
      Map<String, String> fa = new TreeMap<>();
      if (!f.ns().isEmpty()) {
        fa.put("php.namespace", f.ns());
      }
      node(new CodeNode(fileId, NodeKind.CONTAINER, LANGUAGE, f.fileName(), f.path() + ":1", fa));
      for (Cls c : f.classes()) {
        node(typeNode(f, c));
        contains(fileId, typeId(c.fqn()));
      }
      for (Func fn : all(f)) {
        String id = funcId(f, fn);
        node(funcNode(f, fn, handlers.contains(id)));
        contains(fn.cls() == null ? fileId : typeId(fn.cls()), id);
      }
    }
  }

  private static CodeNode typeNode(PhpFile f, Cls c) {
    Map<String, String> a = new TreeMap<>();
    a.put("php.kind", c.kind());
    int sep = c.fqn().lastIndexOf('\\');
    if (sep > 0) {
      a.put("php.namespace", c.fqn().substring(0, sep));
    }
    if (c.parent() != null) {
      a.put("php.extends", c.parent());
    }
    if (!c.ifaces().isEmpty()) {
      a.put("php.implements", String.join(",", c.ifaces()));
    }
    if (!c.attrs().isEmpty()) {
      a.put(
          "php.attributes",
          String.join(",", c.attrs().stream().map(Attr::simple).distinct().toList()));
    }
    return new CodeNode(
        typeId(c.fqn()), NodeKind.TYPE, LANGUAGE, c.simple(), f.path() + ":" + c.line(), a);
  }

  private static CodeNode funcNode(PhpFile f, Func fn, boolean handler) {
    Map<String, String> a = new TreeMap<>();
    if (!f.ns().isEmpty()) {
      a.put("php.namespace", f.ns());
    }
    if (!fn.attrs().isEmpty()) {
      a.put(
          "php.attributes",
          String.join(",", fn.attrs().stream().map(Attr::simple).distinct().toList()));
    }
    if (handler) {
      a.put("php.handler", "true");
    }
    if (!"public".equals(fn.visibility())) {
      a.put("php.visibility", fn.visibility());
    }
    String name;
    if (fn.cls() != null) {
      name = fn.cls().substring(fn.cls().lastIndexOf('\\') + 1) + "." + fn.name();
    } else if (fn.name().equals(PhpFileParser.MAIN)) {
      name = f.fileName();
    } else {
      name = fn.name();
    }
    return new CodeNode(
        funcId(f, fn), NodeKind.FUNCTION, LANGUAGE, name, f.path() + ":" + fn.line(), a);
  }

  static String typeId(String fqn) {
    return LANGUAGE + ":" + fqn;
  }

  static String funcId(PhpFile f, Func fn) {
    if (fn.cls() != null) {
      return typeId(fn.cls()) + "#" + fn.name();
    }
    if (fn.name().equals(PhpFileParser.MAIN)) {
      return LANGUAGE + ":" + f.path() + "#" + PhpFileParser.MAIN;
    }
    return LANGUAGE + ":" + f.ns() + "#" + fn.name();
  }

  boolean node(CodeNode n) {
    return nodes.putIfAbsent(n.id(), n) == null;
  }

  boolean has(String id) {
    return nodes.containsKey(id);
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

  private void calls(PhpFile f, Func fn, Chain c, PhpCalls.Walk w) {
    String from = funcId(f, fn);
    for (Target t : w.targets()) {
      String to = funcId(t.hit().file(), t.hit().func());
      if (to.equals(from)) {
        continue;
      }
      Map<String, String> a = new TreeMap<>();
      a.put("location", f.path() + ":" + t.line());
      if (!t.confidence().equals("high")) {
        a.put("confidence", t.confidence());
        a.put("php.resolution", t.how());
      }
      if (c.loop() != null) {
        a.put("loop", c.loop());
      }
      edge(from, to, EdgeKind.CALLS, a);
    }
  }
}
