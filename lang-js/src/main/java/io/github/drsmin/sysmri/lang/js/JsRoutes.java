package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Route;
import io.github.drsmin.sysmri.lang.js.JsModules.ClsSym;
import io.github.drsmin.sysmri.lang.js.JsModules.FuncSym;
import io.github.drsmin.sysmri.lang.js.JsModules.Sym;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 진입점(D-111). 화면 {@code page:<경로>}: Next.js App Router {@code app/**}{@code /page.tsx}·Pages Router
 * {@code pages/**}, React Router·TanStack Router 선언({@link JsRouteScan}). API {@code api:<경로>}:
 * Next.js Route Handler {@code app/**}{@code /route.ts} 의 {@code GET}·{@code POST}… 와 {@code
 * pages/api/**}. 서버 액션 {@code action:<모듈>#<함수>}: {@code 'use server'} 파일의 내보낸 함수·본문 첫 줄이 {@code
 * 'use server'} 인 함수. Next 폴더 규칙은 Next 를 의존하는 package.json 이나 {@code next.config.*} 가 있는 폴더 아래에서만
 * 본다(Next 아닌 앱의 {@code src/pages} 를 화면으로 오인하지 않게).
 */
final class JsRoutes {

  private static final Set<String> HANDLER_VERBS =
      Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");

  /**
   * 진입점 하나.
   *
   * @param type {@code page}·{@code api}·{@code action}
   * @param key 경로
   * @param verbs HTTP 메서드
   * @param target 받는 함수 id
   * @param extra 더 이을 함수 id(데이터 함수 {@code getServerSideProps} 등)
   * @param location 위치
   * @param router 라우터 종류
   */
  record Entry(
      String type,
      String key,
      Set<String> verbs,
      String target,
      List<String> extra,
      String location,
      String router) {}

  private final JsModules mods;
  private final Set<String> nextRoots;
  private final List<Entry> entries = new ArrayList<>();
  private final Map<String, Map<String, String>> marks = new HashMap<>();

  JsRoutes(JsModules mods, Set<String> nextRoots) {
    this.mods = mods;
    this.nextRoots = nextRoots;
  }

  void collect() {
    for (JsFile f : mods.files().values()) {
      next(f);
      declared(f);
      actions(f);
    }
    new JsServerRoutes(mods).entries().forEach(this::add);
  }

  /** 함수 id → 진입점이 붙이는 속성({@code js.handler}·{@code js.page}·{@code js.action}). */
  Map<String, String> marks(String funcId) {
    return marks.getOrDefault(funcId, Map.of());
  }

  private void mark(String id, String key) {
    marks.computeIfAbsent(id, k -> new TreeMap<>()).put(key, "true");
  }

  // ---- Next.js ----

  private void next(JsFile f) {
    for (String root : nextRoots) {
      String prefix = root.isEmpty() ? "" : root + "/";
      if (!f.path().startsWith(prefix)) {
        continue;
      }
      String rel = f.module().substring(prefix.length());
      for (String app : List.of("app/", "src/app/")) {
        if (rel.startsWith(app)) {
          appRouter(f, rel.substring(app.length()));
          return;
        }
      }
      for (String pages : List.of("pages/", "src/pages/")) {
        if (rel.startsWith(pages)) {
          pagesRouter(f, rel.substring(pages.length()));
          return;
        }
      }
    }
  }

  private void appRouter(JsFile f, String rel) {
    String base = rel.substring(rel.lastIndexOf('/') + 1);
    if (!base.equals("page") && !base.equals("route")) {
      return;
    }
    String dir = rel.contains("/") ? rel.substring(0, rel.lastIndexOf('/')) : "";
    String path = appPath(dir);
    if (path == null) {
      return;
    }
    if (base.equals("page")) {
      Func page = defaultFunc(f);
      if (page != null) {
        add(
            new Entry(
                "page",
                path,
                Set.of(),
                JsLinker.funcId(f, page),
                List.of(),
                loc(f, page),
                "next-app"));
      }
    } else {
      routeHandlers(f, path);
    }
  }

  /** {@code route.ts} 의 GET·POST… 내보내기. 여럿이면 진입점을 메서드마다 {@code 경로#GET}. */
  private void routeHandlers(JsFile f, String path) {
    List<Func> handlers = new ArrayList<>();
    for (Func fn : f.funcs()) {
      if (fn.cls() == null && fn.exported() && HANDLER_VERBS.contains(fn.name())) {
        handlers.add(fn);
      }
    }
    for (Func h : handlers) {
      String key = handlers.size() > 1 ? path + "#" + h.name() : path;
      add(
          new Entry(
              "api",
              key,
              Set.of(h.name()),
              JsLinker.funcId(f, h),
              List.of(),
              loc(f, h),
              "next-app"));
    }
  }

  /** App Router 폴더 → 경로. 비공개 폴더({@code _x})·가로채기({@code (.)x}) 면 null. */
  static String appPath(String dir) {
    StringBuilder sb = new StringBuilder();
    if (!dir.isEmpty()) {
      for (String seg : dir.split("/")) {
        if (seg.startsWith("_") || seg.startsWith("(.")) {
          return null;
        }
        if (seg.startsWith("(") || seg.startsWith("@")) {
          continue;
        }
        sb.append('/').append(dynamic(seg));
      }
    }
    return sb.length() == 0 ? "/" : sb.toString();
  }

  /** {@code [id]} → {@code {id}}, {@code [...slug]}·{@code [[...slug]]} → {@code {slug*}}. */
  static String dynamic(String seg) {
    if (seg.startsWith("[[...") && seg.endsWith("]]")) {
      return "{" + seg.substring(5, seg.length() - 2) + "*}";
    }
    if (seg.startsWith("[...") && seg.endsWith("]")) {
      return "{" + seg.substring(4, seg.length() - 1) + "*}";
    }
    if (seg.startsWith("[") && seg.endsWith("]")) {
      return "{" + seg.substring(1, seg.length() - 1) + "}";
    }
    return seg;
  }

  private void pagesRouter(JsFile f, String rel) {
    String base = rel.substring(rel.lastIndexOf('/') + 1);
    if (base.startsWith("_")) {
      return; // _app·_document·_error·_middleware
    }
    String path = pagesPath(rel);
    Func main = defaultFunc(f);
    if (main == null) {
      return;
    }
    if (path.equals("/api") || path.startsWith("/api/")) {
      add(
          new Entry(
              "api",
              path,
              main.body().verbs(),
              JsLinker.funcId(f, main),
              List.of(),
              loc(f, main),
              "next-pages"));
      return;
    }
    List<String> data = new ArrayList<>();
    for (Func fn : f.funcs()) {
      if (fn.cls() == null && fn.exported() && DATA_FUNCS.contains(fn.name())) {
        data.add(JsLinker.funcId(f, fn));
      }
    }
    add(
        new Entry(
            "page", path, Set.of(), JsLinker.funcId(f, main), data, loc(f, main), "next-pages"));
  }

  private static final Set<String> DATA_FUNCS =
      Set.of("getServerSideProps", "getStaticProps", "getStaticPaths");

  /** pages 폴더 상대 경로 → URL({@code index} 는 폴더 자체). */
  private static String pagesPath(String rel) {
    StringBuilder sb = new StringBuilder();
    String[] segs = rel.split("/");
    for (int i = 0; i < segs.length; i++) {
      if (i < segs.length - 1 || !segs[i].equals("index")) {
        sb.append('/').append(dynamic(segs[i]));
      }
    }
    return sb.length() == 0 ? "/" : sb.toString();
  }

  /** 기본 내보내기 함수(클래스면 render). */
  private Func defaultFunc(JsFile f) {
    Sym s = mods.exported(f, "default", 0);
    if (s instanceof ClsSym c) {
      s = mods.member(c, "render");
    }
    return s instanceof FuncSym fs && fs.file() == f ? fs.func() : null;
  }

  // ---- 라우터 선언 ----

  /** 라우트가 가리키는 컴포넌트 함수({@code X}·{@code Mod.X}·클래스면 render·{@code lazy(() => import('./X'))}). */
  private FuncSym routeTarget(JsFile f, Route r) {
    Sym s = null;
    String c = r.component();
    if (c != null) {
      int dot = c.indexOf('.');
      s = mods.local(f, dot < 0 ? c : c.substring(0, dot));
      if (dot >= 0 && s != null) {
        s = mods.member(s, c.substring(dot + 1));
      }
      if (s instanceof ClsSym cs) {
        s = mods.member(cs, "render");
      }
    } else if (r.lazy() != null) {
      JsFile lf = mods.resolve(f, r.lazy());
      s = lf == null ? null : mods.exported(lf, "default", 0);
    }
    return s instanceof FuncSym fs ? fs : null;
  }

  private void declared(JsFile f) {
    for (Route r : f.routes()) {
      FuncSym target = routeTarget(f, r);
      if (target == null) {
        continue;
      }
      String router =
          r.via().equals("createFileRoute")
              ? "tanstack"
              : r.via().startsWith("jsx") ? "react-router" : "router-object";
      add(
          new Entry(
              "page",
              r.path(),
              Set.of(),
              JsLinker.funcId(target.file(), target.func()),
              List.of(),
              f.path() + ":" + r.line(),
              router));
    }
  }

  // ---- 서버 액션 ----

  private void actions(JsFile f) {
    boolean fileLevel = f.directive().equals("use server");
    for (Func fn : f.funcs()) {
      if (fn.cls() == null && ((fileLevel && fn.exported()) || fn.body().useServer())) {
        String id = JsLinker.funcId(f, fn);
        add(
            new Entry(
                "action",
                f.module() + "#" + fn.name(),
                Set.of("POST"),
                id,
                List.of(),
                loc(f, fn),
                "next-server-action"));
      }
    }
  }

  private static String loc(JsFile f, Func fn) {
    return f.path() + ":" + fn.line();
  }

  private void add(Entry e) {
    entries.add(e);
    switch (e.type()) {
      case "api" -> mark(e.target(), "js.handler");
      case "action" -> mark(e.target(), "js.action");
      default -> mark(e.target(), "js.page");
    }
  }

  void emit(JsLinker out) {
    Map<String, Integer> perKey = new HashMap<>();
    entries.forEach(e -> perKey.merge(e.type() + " " + e.key(), 1, Integer::sum));
    Map<String, Entry> seen = new LinkedHashMap<>();
    for (Entry e : entries) {
      String id = entryId(e, perKey, seen);
      if (seen.putIfAbsent(id, e) != null) {
        continue;
      }
      String webPath =
          e.key().contains("#") && e.type().equals("api")
              ? e.key().substring(0, e.key().indexOf('#'))
              : e.key();
      Map<String, String> a = new TreeMap<>();
      a.put("entry.type", e.type());
      a.put("web.path", webPath);
      a.put("js.router", e.router());
      if (!e.verbs().isEmpty()) {
        a.put("http.verbs", String.join(",", new TreeSet<>(e.verbs())));
      }
      String name =
          e.type().equals("api") && !e.verbs().isEmpty()
              ? String.join(",", new TreeSet<>(e.verbs())) + " " + webPath
              : e.type().equals("action")
                  ? "action " + e.key().substring(e.key().lastIndexOf('/') + 1)
                  : webPath;
      if (out.node(
          new CodeNode(id, NodeKind.ENTRYPOINT, JsLinker.LANGUAGE, name, e.location(), a))) {
        Map<String, String> ea = new TreeMap<>();
        ea.put("location", e.location());
        ea.put("route.url", webPath);
        out.edge(id, e.target(), EdgeKind.ROUTES_TO, ea);
        for (String x : e.extra()) {
          out.edge(id, x, EdgeKind.ROUTES_TO, ea);
        }
      }
    }
  }

  /** 진입점 id. 같은 경로가 여럿이면 함수 이름을, 그래도 겹치면(한 저장소의 앱 여럿) 앱 폴더를 붙인다(D-124). */
  private static String entryId(Entry e, Map<String, Integer> perKey, Map<String, Entry> seen) {
    boolean shared = perKey.get(e.type() + " " + e.key()) > 1;
    String fn = e.target().substring(e.target().lastIndexOf('#') + 1);
    String id = e.type() + ":" + e.key() + (shared ? "#" + fn : "");
    Entry first = seen.get(id);
    return first != null && !first.target().equals(e.target())
        ? id + "@" + appRoot(e.target())
        : id;
  }

  /** 라우트 파일이 든 앱 폴더({@code js:apps/web/src/app/page#Page} → {@code apps/web}). 못 찾으면 파일 폴더. */
  static String appRoot(String target) {
    String p = target.startsWith("js:") ? target.substring(3) : target;
    int h = p.indexOf('#');
    p = h >= 0 ? p.substring(0, h) : p;
    for (String mark :
        List.of("/src/app/", "/src/pages/", "/app/", "/pages/", "/src/routes/", "/src/")) {
      int i = ("/" + p).indexOf(mark);
      if (i > 0) {
        return p.substring(0, i - 1);
      }
    }
    int s = p.lastIndexOf('/');
    return s > 0 ? p.substring(0, s) : p;
  }

  /** 시험용. */
  List<Entry> entries() {
    return List.copyOf(entries);
  }
}
