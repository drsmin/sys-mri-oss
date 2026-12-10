package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModules.ClassSym;
import io.github.drsmin.sysmri.lang.python.PyModules.FuncSym;
import io.github.drsmin.sysmri.lang.python.PyModules.ModuleSym;
import io.github.drsmin.sysmri.lang.python.PyModules.Sym;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Django URL 설정 → 웹 진입점(D-107). {@code urlpatterns} 의 {@code path}·{@code re_path}·{@code url} 을
 * 읽고, {@code include(...)} 를 따라 접두를 잇는다. 뿌리는 설정의 {@code ROOT_URLCONF}, 없으면 다른 곳이 include 하지 않는 URL
 * 모듈. 클래스 뷰({@code X.as_view()})는 클래스(와 조상)에 정의된 HTTP 메서드 함수마다 진입점을 낸다.
 */
final class PyDjangoUrls {

  private static final List<String> HTTP = List.of("get", "post", "put", "patch", "delete");
  private static final int MAX_DEPTH = 8;

  private final PyModules mods;
  private final PyRoutes routes;
  private final Map<String, List<Call>> confs = new LinkedHashMap<>();

  PyDjangoUrls(PyModules mods, PyRoutes routes) {
    this.mods = mods;
    this.routes = routes;
  }

  void collect() {
    String root = null;
    for (var e : mods.files().entrySet()) {
      for (Assign a : e.getValue().assigns()) {
        if (a.name().equals("urlpatterns")) {
          confs.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).addAll(a.list());
        } else if (a.name().equals("ROOT_URLCONF") && a.str() != null) {
          root = a.str();
        }
      }
    }
    if (confs.isEmpty()) {
      return;
    }
    Set<String> roots = new LinkedHashSet<>();
    if (root != null && confs.containsKey(mods.absolute("", root))) {
      roots.add(mods.absolute("", root));
    } else {
      Set<String> included = new LinkedHashSet<>();
      confs.forEach(
          (m, pats) ->
              pats.forEach(
                  p -> {
                    String inc = include(m, p);
                    if (inc != null) {
                      included.add(inc);
                    }
                  }));
      confs.keySet().stream().filter(m -> !included.contains(m)).forEach(roots::add);
    }
    roots.forEach(r -> walk(r, "", 0));
  }

  private void walk(String m, String prefix, int depth) {
    if (depth > MAX_DEPTH) {
      return;
    }
    for (Call p : confs.getOrDefault(m, List.of())) {
      Arg route = p.positional(0);
      if (!isPattern(p) || route == null || route.str() == null) {
        continue;
      }
      String path = PyRoutes.join(prefix, clean(route.str()));
      String inc = include(m, p);
      if (inc != null) {
        walk(inc, path, depth + 1);
      } else {
        view(m, p, path);
      }
    }
  }

  private static boolean isPattern(Call p) {
    String l = p.last();
    return l.equals("path") || l.equals("re_path") || l.equals("url");
  }

  private static String clean(String route) {
    String r = route;
    if (r.startsWith("^")) {
      r = r.substring(1);
    }
    if (r.endsWith("$")) {
      r = r.substring(0, r.length() - 1);
    }
    return r;
  }

  /** {@code include("app.urls")}·{@code include(app.urls)} 의 모듈. */
  private String include(String m, Call p) {
    Arg v = p.positional(1);
    if (!isPattern(p) || v == null || v.toks().size() < 3) {
      return null;
    }
    List<Tok> t = v.toks();
    if (!t.get(0).is("include") || !t.get(1).is("(")) {
      return null;
    }
    List<Arg> inner = PyCalls.args(t, 1, PyCalls.close(t, 1));
    if (inner.isEmpty()) {
      return null;
    }
    String s = inner.get(0).str();
    if (s != null) {
      return mods.absolute("", s);
    }
    String d = inner.get(0).dotted();
    Sym sym = d == null ? null : mods.dotted(m, d);
    return sym instanceof ModuleSym ms ? ms.module() : null;
  }

  private void view(String m, Call p, String path) {
    Arg v = p.positional(1) != null ? p.positional(1) : p.keyword("view");
    if (v == null) {
      return;
    }
    String where = mods.files().get(m).path() + ":" + p.line();
    List<Tok> t = v.toks();
    int end = PyCalls.chainEnd(t, 0, t.size());
    String chain = end < 0 ? null : PyFileParser.dotted(t, 0, end);
    if (chain != null && chain.endsWith(".as_view")) {
      Sym s = mods.dotted(m, chain.substring(0, chain.length() - ".as_view".length()));
      if (s instanceof ClassSym c) {
        classView(c, path, where);
      }
      return;
    }
    Sym s = chain != null ? mods.dotted(m, chain) : stringView(v.str());
    if (s instanceof FuncSym f) {
      routes.api(path, Set.of("ANY"), PyLinker.funcId(f.module(), f.func()), where);
    } else if (s instanceof ClassSym c) {
      classView(c, path, where);
    }
  }

  /** 옛 문자열 뷰 {@code 'app.views.index'}. */
  private Sym stringView(String s) {
    if (s == null || !s.contains(".")) {
      return null;
    }
    int dot = s.lastIndexOf('.');
    String module = mods.absolute("", s.substring(0, dot));
    return mods.files().containsKey(module) ? mods.name(module, s.substring(dot + 1)) : null;
  }

  private void classView(ClassSym c, String path, String where) {
    for (String verb : HTTP) {
      Sym s = mods.member(c, verb, 0);
      if (s instanceof FuncSym f) {
        routes.api(
            path,
            Set.of(verb.toUpperCase(Locale.ROOT)),
            PyLinker.funcId(f.module(), f.func()),
            where);
      }
    }
  }
}
