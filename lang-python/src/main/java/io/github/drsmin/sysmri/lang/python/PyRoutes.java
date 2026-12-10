package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Cls;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModules.Sym;
import io.github.drsmin.sysmri.lang.python.PyModules.VarSym;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 진입점(D-107). 웹: Flask·FastAPI 라우트 데코레이터({@code @app.route}·{@code @bp.get}·{@code @router.post}) 와
 * Blueprint· APIRouter 접두({@code url_prefix}·{@code prefix}, {@code register_blueprint}·{@code
 * include_router} 로 붙인 것 포함), Django {@code urlpatterns}({@code include} 따라 접두를 잇는다, {@link
 * PyDjangoUrls}) → {@code api:<경로>}. 배치: {@code if __name__ == "__main__"} 블록 · click/typer 명령 ·
 * Celery 작업 · Django 관리 명령 → {@code batch:<이름>}.
 */
final class PyRoutes {

  /** 라우터를 만드는 클래스 이름. */
  static final Set<String> ROUTER_CTORS =
      Set.of("Flask", "Blueprint", "APIRouter", "FastAPI", "Quart", "Sanic", "APIBlueprint");

  private static final Set<String> VERBS =
      Set.of("get", "post", "put", "delete", "patch", "head", "options");

  /** 라우터 변수를 못 풀 때도 라우터로 볼 이름. */
  private static final Set<String> ROUTER_NAMES =
      Set.of("app", "bp", "blueprint", "router", "api", "routes", "api_router", "application");

  /**
   * 진입점 하나.
   *
   * @param type {@code api}·{@code batch}·{@code page}(NiceGUI 화면, D-126)
   * @param key 경로(api) 또는 이름(batch)
   * @param verbs HTTP 메서드(배치는 빈 값)
   * @param target 핸들러 함수 id
   * @param location 핸들러 위치
   */
  record Entry(String type, String key, Set<String> verbs, String target, String location) {}

  private final PyModules mods;
  private final Map<String, String> ownPrefix = new HashMap<>();
  private final Map<String, String[]> mounts = new HashMap<>();
  private final Map<String, Entry> entries = new LinkedHashMap<>();

  PyRoutes(PyModules mods) {
    this.mods = mods;
  }

  /** 진입점을 모은다. */
  void collect() {
    routers();
    mods.files().forEach((m, f) -> f.calls().forEach(c -> mount(m, c)));
    mods.files().forEach((m, f) -> f.funcs().forEach(fn -> fn.calls().forEach(c -> mount(m, c))));
    mods.files().forEach((m, f) -> f.funcs().forEach(fn -> decorated(m, f, fn)));
    new PyDjangoUrls(mods, this).collect();
    mods.files().forEach(this::batches);
  }

  /** 웹 핸들러 함수 id. */
  Set<String> handlers() {
    Set<String> out = new TreeSet<>();
    entries.values().stream().filter(e -> e.type().equals("api")).forEach(e -> out.add(e.target()));
    return out;
  }

  private void routers() {
    mods.files()
        .forEach(
            (m, f) -> {
              for (Assign a : f.assigns()) {
                if (a.call() != null && ROUTER_CTORS.contains(a.call().last())) {
                  ownPrefix.put(
                      m + ":" + a.name(),
                      constants(m, prefixArg(a.call(), "url_prefix", "prefix")));
                }
              }
            });
  }

  private static String prefixArg(Call c, String... names) {
    for (String n : names) {
      Arg a = c.keyword(n);
      if (a != null) {
        String s = a.str();
        if (s != null) {
          return s;
        }
        String d = a.dotted();
        return d == null ? "" : "{" + d + "}";
      }
    }
    return "";
  }

  /** 접두에 남은 {@code {settings.API_V1_STR}} 를 상수 값으로 푼다(못 풀면 이름의 끝 조각을 자리표시로). */
  private String constants(String m, String prefix) {
    if (!prefix.startsWith("{") || !prefix.endsWith("}")) {
      return prefix;
    }
    String d = prefix.substring(1, prefix.length() - 1);
    String v = mods.constant(m, d);
    return v != null ? v : "{" + d.substring(d.lastIndexOf('.') + 1) + "}";
  }

  /**
   * {@code app.register_blueprint(bp, url_prefix=...)}·{@code app.include_router(r, prefix=...)}.
   */
  private void mount(String m, Call c) {
    if (!c.last().equals("register_blueprint") && !c.last().equals("include_router")) {
      return;
    }
    Arg child = c.positional(0);
    String key = child == null ? null : varKey(m, child.dotted());
    if (key == null || mounts.containsKey(key)) {
      return;
    }
    String parent = varKey(m, c.receiver());
    String prefix = constants(m, prefixArg(c, "url_prefix", "prefix"));
    boolean replaces = c.last().equals("register_blueprint") && !prefix.isEmpty();
    mounts.put(key, new String[] {parent, prefix, replaces ? "replace" : "add"});
  }

  private String varKey(String m, String dotted) {
    if (dotted == null || dotted.isEmpty()) {
      return null;
    }
    Sym s = mods.dotted(m, dotted);
    return s instanceof VarSym v ? v.module() + ":" + v.assign().name() : null;
  }

  /** 라우터 변수의 전체 접두. */
  private String prefix(String key, int depth) {
    if (key == null || depth > 8) {
      return "";
    }
    String own = ownPrefix.getOrDefault(key, "");
    String[] mount = mounts.get(key);
    if (mount == null) {
      return own;
    }
    String parent = prefix(mount[0], depth + 1);
    return mount[2].equals("replace") ? parent + mount[1] : parent + mount[1] + own;
  }

  private void decorated(String m, PyFile f, Func fn) {
    for (Call d : fn.decos()) {
      if (page(m, f, fn, d)) {
        continue;
      }
      String verb = d.last();
      boolean route = verb.equals("route") || verb.equals("api_route");
      if ((!route && !VERBS.contains(verb)) || d.receiver().isEmpty()) {
        continue;
      }
      String key = varKey(m, d.receiver());
      boolean known = key != null && ownPrefix.containsKey(key);
      String rule = rule(d);
      if (rule == null || (!known && !guessRouter(d.receiver(), rule))) {
        continue;
      }
      Set<String> verbs = verbs(d, route);
      String path = join(known ? prefix(key, 0) : "", rule);
      api(path, verbs, PyLinker.funcId(m, fn), f.path() + ":" + fn.line());
    }
  }

  /** NiceGUI 화면 {@code @ui.page("/경로")}(D-126). 화면 데코레이터면 true. */
  private boolean page(String m, PyFile f, Func fn, Call d) {
    if (!d.target().equals("ui.page") && !d.target().equals("nicegui.ui.page")) {
      return false;
    }
    String rule = rule(d);
    if (rule != null) {
      String target = PyLinker.funcId(m, fn);
      entries.putIfAbsent(
          "page " + rule + " " + target,
          new Entry("page", rule, Set.of(), target, f.path() + ":" + fn.line()));
    }
    return true;
  }

  /** {@code @x.route(..., methods=[...])} 면 그 목록(없으면 GET), {@code @x.get} 이면 GET. */
  private static Set<String> verbs(Call d, boolean route) {
    Set<String> verbs = new TreeSet<>();
    if (route) {
      Arg methods = d.keyword("methods");
      (methods == null ? List.of("GET") : methods.strings())
          .forEach(v -> verbs.add(v.toUpperCase(Locale.ROOT)));
    } else {
      verbs.add(d.last().toUpperCase(Locale.ROOT));
    }
    return verbs;
  }

  private static String rule(Call d) {
    Arg a = d.positional(0);
    if (a == null) {
      a = d.keyword("rule") != null ? d.keyword("rule") : d.keyword("path");
    }
    return a == null ? null : a.str();
  }

  private static boolean guessRouter(String receiver, String rule) {
    String last = receiver.substring(receiver.lastIndexOf('.') + 1);
    return (ROUTER_NAMES.contains(last) || last.endsWith("_bp") || last.endsWith("router"))
        && (rule.isEmpty() || rule.startsWith("/"));
  }

  /** 접두와 경로를 잇는다(빈 조각·겹 슬래시 정리). */
  static String join(String prefix, String path) {
    String p = (prefix == null ? "" : prefix) + "/" + (path == null ? "" : path);
    p = p.replaceAll("/{2,}", "/");
    String last = path == null || path.isEmpty() ? (prefix == null ? "" : prefix) : path;
    if (p.length() > 1 && p.endsWith("/") && !last.endsWith("/")) {
      p = p.substring(0, p.length() - 1);
    }
    return p.startsWith("/") ? p : "/" + p;
  }

  /** 웹 진입점 하나(같은 경로·같은 핸들러면 메서드를 합친다). */
  void api(String path, Set<String> verbs, String target, String location) {
    Entry had = entries.get("api " + path + " " + target);
    Set<String> v = new TreeSet<>(verbs);
    if (had != null) {
      v.addAll(had.verbs());
    }
    entries.put(
        "api " + path + " " + target,
        new Entry("api", path, v, target, had == null ? location : had.location()));
  }

  private void batch(String name, String target, String location) {
    entries.putIfAbsent("batch " + name, new Entry("batch", name, Set.of(), target, location));
  }

  private void batches(String m, PyFile f) {
    for (Func fn : f.funcs()) {
      String where = f.path() + ":" + fn.line();
      if (fn.qual().equals("__main__")) {
        batch(m, PyLinker.funcId(m, fn), where);
        continue;
      }
      for (Call d : fn.decos()) {
        if (jobDecorator(d)) {
          batch(m + "." + fn.qual(), PyLinker.funcId(m, fn), where);
          break;
        }
      }
    }
    for (Cls c : f.classes()) {
      boolean command = c.bases().stream().anyMatch(b -> b.endsWith("BaseCommand"));
      Func handle = mods.func(m, c.qual() + ".handle");
      if (command && handle != null) {
        batch(m, PyLinker.funcId(m, handle), f.path() + ":" + handle.line());
      }
    }
  }

  private static boolean jobDecorator(Call d) {
    String t = d.target();
    return t.equals("shared_task")
        || (d.last().equals("task") && !d.receiver().isEmpty())
        || (d.last().equals("command") && !d.receiver().isEmpty())
        || t.equals("click.command");
  }

  /** 노드·엣지를 낸다. 같은 경로를 여러 핸들러가 받으면 id 에 {@code #함수} 를 붙인다. */
  void emit(PyLinker out) {
    Map<String, Integer> perPath = new HashMap<>();
    entries.values().forEach(e -> perPath.merge(e.type() + " " + e.key(), 1, Integer::sum));
    for (Entry e : entries.values()) {
      boolean shared = perPath.get(e.type() + " " + e.key()) > 1;
      String fn = e.target().substring(e.target().lastIndexOf('#') + 1);
      String id = e.type() + ":" + e.key() + (shared ? "#" + fn : "");
      Map<String, String> a = new TreeMap<>();
      a.put("entry.type", e.type());
      a.put("web.path", e.key());
      if (!e.verbs().isEmpty()) {
        a.put("http.verbs", String.join(",", e.verbs()));
      }
      String name = e.verbs().isEmpty() ? e.key() : String.join(",", e.verbs()) + " " + e.key();
      if (out.node(
          new CodeNode(id, NodeKind.ENTRYPOINT, PyLinker.LANGUAGE, name, e.location(), a))) {
        Map<String, String> ea = new TreeMap<>();
        ea.put("location", e.location());
        ea.put("route.url", e.key());
        out.edge(id, e.target(), EdgeKind.ROUTES_TO, ea);
      }
    }
  }

  /** 시험용: 모은 진입점. */
  List<Entry> entries() {
    return new ArrayList<>(new LinkedHashSet<>(entries.values()));
  }
}
