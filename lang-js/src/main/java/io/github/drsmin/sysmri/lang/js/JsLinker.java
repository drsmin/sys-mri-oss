package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer.Result;
import io.github.drsmin.sysmri.lang.js.JsModel.Call;
import io.github.drsmin.sysmri.lang.js.JsModel.Cls;
import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Http;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModel.Val;
import io.github.drsmin.sysmri.lang.js.JsModules.ClsSym;
import io.github.drsmin.sysmri.lang.js.JsModules.FuncSym;
import io.github.drsmin.sysmri.lang.js.JsModules.Sym;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * JS·TS 파일들 → 그래프(D-111). 파일(CONTAINER)·클래스(TYPE)·함수·컴포넌트·훅(FUNCTION), import(파일 → 파일 DEPENDS_ON),
 * 호출·컴포넌트 그리기·함수 넘기기(CALLS), SQL·Prisma(QUERY·EXECUTES·READS·WRITES), 진입점({@link JsRoutes}). 백엔드
 * HTTP 호출은 함수 속성 {@code http.calls} 로 싣고, 다른 언어의 API 진입점과 잇는 일은 core 가 한다(언어를 넘는 연결은 플러그인이 모른다).
 */
final class JsLinker {

  static final String LANGUAGE = "js";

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
          "then",
          "catch",
          "finally",
          "map",
          "filter",
          "reduce",
          "forEach",
          "find",
          "push",
          "join",
          "split",
          "toString",
          "json",
          "text",
          "send",
          "emit",
          "render",
          "call",
          "apply",
          "bind",
          "includes",
          "slice",
          "splice",
          "replace",
          "trim",
          "keys",
          "values",
          "entries",
          "close",
          "open",
          "init",
          "load",
          "fetch",
          "submit",
          "reset",
          "clear",
          "handle",
          "query",
          "run",
          "parse",
          "validate",
          "dispatch",
          "navigate",
          "refetch",
          "mutate",
          "invalidateQueries");

  private final JsModules mods;
  private final List<JsConfig.Model> models;
  private final Map<String, CodeNode> nodes = new LinkedHashMap<>();
  private final Map<CodeEdge.Key, CodeEdge> edges = new LinkedHashMap<>();
  private final Map<String, List<FuncSym>> byMethodName = new HashMap<>();
  private final Map<Func, JsFile> owner = new IdentityHashMap<>();
  private final Map<Func, List<String>> resolvedHttp = new IdentityHashMap<>();
  private final Map<Func, List<String>> httpLoops = new IdentityHashMap<>();
  private final JsRoutes routes;
  private final JsClient clients;

  private JsLinker(JsModules mods, List<JsConfig.Model> models, JsClient clients) {
    this.mods = mods;
    this.models = models;
    this.routes = new JsRoutes(mods, clients.nextRoots());
    this.clients = clients;
  }

  static Result link(
      List<JsFile> files,
      List<JsConfig.Ts> ts,
      List<JsStack.Pkg> pkgs,
      List<JsConfig.Model> models,
      Set<String> nextRoots) {
    JsLinker l =
        new JsLinker(new JsModules(files, ts, pkgs), models, new JsClient(nextRoots, pkgs));
    l.index();
    l.routes.collect();
    l.http();
    l.declare();
    l.mods.files().values().forEach(l::imports);
    l.mods.files().values().forEach(f -> f.funcs().forEach(fn -> l.calls(f, fn)));
    JsSql sql = new JsSql(l);
    sql.models(models);
    sql.ormModels(new JsOrmModels(l.mods));
    l.mods.files().values().forEach(f -> f.funcs().forEach(fn -> sql.uses(f, fn)));
    l.routes.emit(l);
    new JsAgents(l, l.mods).run(); // LangChain.js·LangGraph.js 에이전트(D-116)
    return new Result(List.copyOf(l.nodes.values()), List.copyOf(l.edges.values()));
  }

  private void index() {
    mods.files()
        .values()
        .forEach(
            f ->
                f.funcs()
                    .forEach(
                        fn -> {
                          owner.put(fn, f);
                          if (fn.cls() != null) {
                            byMethodName
                                .computeIfAbsent(fn.name(), k -> new ArrayList<>())
                                .add(new FuncSym(f, fn));
                          }
                        }));
  }

  // ---- 노드 ----

  private void declare() {
    for (JsFile f : mods.files().values()) {
      Map<String, String> fa = new TreeMap<>();
      fa.put("js.module", f.module());
      fa.put("js.lines", Integer.toString(f.lines()));
      if (!f.directive().isEmpty()) {
        fa.put("js.directive", f.directive());
      }
      List<String> secrets = new ArrayList<>();
      f.funcs().forEach(fn -> fn.body().secrets().forEach(s -> secrets.add(secret(s))));
      f.module0().secrets().forEach(s -> secrets.add(secret(s)));
      boolean client = clients.client(f);
      if (!secrets.isEmpty()) {
        fa.put("js.secrets", String.join(";", secrets));
      }
      if (client) {
        fa.put("ui.client", "true");
        if (!secrets.isEmpty()) {
          fa.put("ui.secrets", String.join(";", secrets));
        }
      }
      node(
          new CodeNode(fileId(f), NodeKind.CONTAINER, LANGUAGE, f.fileName(), f.path() + ":1", fa));
      for (Cls c : f.classes()) {
        Map<String, String> a = new TreeMap<>();
        a.put("js.module", f.module());
        if (c.base() != null) {
          a.put("js.extends", c.base());
        }
        if (c.object()) {
          a.put("js.object", "true");
        }
        node(
            new CodeNode(
                clsId(f, c.name()),
                NodeKind.TYPE,
                LANGUAGE,
                c.name(),
                f.path() + ":" + c.line(),
                a));
        contains(fileId(f), clsId(f, c.name()));
      }
      for (Func fn : f.funcs()) {
        node(funcNode(f, fn, client));
        contains(fn.cls() == null ? fileId(f) : clsId(f, fn.cls()), funcId(f, fn));
      }
    }
  }

  private static String secret(JsModel.Secret s) {
    return s.name() + "=" + s.masked() + "@" + s.line();
  }

  private CodeNode funcNode(JsFile f, Func fn, boolean client) {
    Map<String, String> a = new TreeMap<>();
    a.put("js.module", f.module());
    a.put("js.kind", kind(f, fn));
    a.put("js.lines", Integer.toString(fn.lines()));
    if (fn.exported()) {
      a.put("js.exported", "true");
    }
    if (f.directive().equals("use client")) {
      a.put("js.client", "true");
    }
    if (!fn.body().hooks().isEmpty()) {
      List<String> h = new ArrayList<>();
      fn.body().hooks().forEach((k, v) -> h.add(k + "×" + v));
      a.put("js.hooks", String.join(",", h));
    }
    if (fn.body().jsx() > 0) {
      a.put("js.jsx", Integer.toString(fn.body().jsx()));
    }
    List<String> http = resolvedHttp.getOrDefault(fn, List.of());
    if (!http.isEmpty()) {
      a.put("http.calls", String.join(";", http));
    }
    routes.marks(funcId(f, fn)).forEach(a::put);
    ui(a, fn, client);
    return new CodeNode(
        funcId(f, fn), NodeKind.FUNCTION, LANGUAGE, display(f, fn), f.path() + ":" + fn.line(), a);
  }

  /** 언어 중립 프런트 속성(D-112): {@code ui.client}·{@code ui.lines}(컴포넌트)·{@code http.loop}. */
  private void ui(Map<String, String> a, Func fn, boolean client) {
    if (client) {
      a.put("ui.client", "true");
      if (a.get("js.kind").equals("component")) {
        a.put("ui.lines", Integer.toString(fn.lines()));
      }
    }
    List<String> loops = httpLoops.getOrDefault(fn, List.of());
    if (!loops.isEmpty()) {
      a.put("http.loop", String.join(";", loops));
    }
  }

  /** 컴포넌트·훅·메서드·함수. */
  static String kind(JsFile f, Func fn) {
    if (fn.cls() != null) {
      return "method";
    }
    String n = fn.name();
    if (n.length() > 3 && n.startsWith("use") && Character.isUpperCase(n.charAt(3))) {
      return "hook";
    }
    if (fn.body().jsx() > 0 && (Character.isUpperCase(n.charAt(0)) || n.equals("default"))) {
      return "component";
    }
    return "function";
  }

  /** 보이는 이름: {@code Items}·{@code ItemsService.readItems}·{@code invoices/page.default}. */
  private static String display(JsFile f, Func fn) {
    if (fn.cls() != null) {
      return fn.cls() + "." + fn.name();
    }
    String base = f.module().substring(f.module().lastIndexOf('/') + 1);
    if (fn.name().equals("default")
        || Set.of("index", "page", "route", "layout", "actions").contains(base)) {
      String dir = JsConfig.dir(f.module());
      String parent = dir.substring(dir.lastIndexOf('/') + 1);
      return (parent.isEmpty() ? "" : parent + "/") + base + "." + fn.name();
    }
    return fn.name();
  }

  static String fileId(JsFile f) {
    return "file:" + f.path();
  }

  static String clsId(JsFile f, String cls) {
    return LANGUAGE + ":" + f.module() + "#" + cls;
  }

  static String funcId(JsFile f, Func fn) {
    return LANGUAGE + ":" + f.module() + "#" + fn.qual();
  }

  boolean node(CodeNode n) {
    return nodes.putIfAbsent(n.id(), n) == null;
  }

  /** 있는 노드에 속성을 더한다(D-116). 노드가 없으면 false. */
  boolean attrs(String id, Map<String, String> extra) {
    CodeNode n = nodes.get(id);
    if (n == null) {
      return false;
    }
    Map<String, String> a = new TreeMap<>(n.attributes());
    extra.forEach(a::putIfAbsent);
    nodes.put(id, new CodeNode(n.id(), n.kind(), n.language(), n.name(), n.location(), a));
    return true;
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

  // ---- import ----

  private void imports(JsFile f) {
    for (Import im : f.imports()) {
      JsFile target = mods.resolve(f, im.source());
      if (target == null || target == f) {
        continue;
      }
      Map<String, String> a = new TreeMap<>();
      a.put("location", f.path() + ":" + im.line());
      a.put("js.import", im.source());
      edge(fileId(f), fileId(target), EdgeKind.DEPENDS_ON, a);
    }
  }

  // ---- 호출 ----

  /** 호출 대상과 신뢰도. */
  record Target(String id, Func func, String confidence) {}

  Target target(JsFile f, Func fn, Call c) {
    String[] segs = c.target().split("\\.");
    Sym s = start(f, fn, segs);
    int i = 1;
    String injected = injected(f, fn, segs);
    if (injected != null) {
      s = mods.local(f, injected);
      i = 2;
    }
    for (; i < segs.length && s != null; i++) {
      s = mods.member(s, segs[i]);
    }
    if (s instanceof ClsSym cs && (c.how().equals("jsx") || c.how().equals("new"))) {
      s = mods.member(cs, c.how().equals("jsx") ? "render" : "constructor");
    }
    if (s instanceof FuncSym fs) {
      return new Target(funcId(fs.file(), fs.func()), fs.func(), "high");
    }
    return s == null && segs.length >= 2 && c.how().equals("call") ? byName(segs) : null;
  }

  /** {@code this.users.find} 의 {@code users} 가 타입을 밝힌 속성이면 그 타입 이름(D-113). */
  private static String injected(JsFile f, Func fn, String[] segs) {
    if (segs.length < 3 || !segs[0].equals("this") || fn == null || fn.cls() == null) {
      return null;
    }
    return f.props().get(fn.cls() + "." + segs[1]);
  }

  /** 첫 마디의 심볼({@code this} 면 그 함수의 클래스). */
  private Sym start(JsFile f, Func fn, String[] segs) {
    if (!segs[0].equals("this")) {
      return mods.local(f, segs[0]);
    }
    return fn == null || fn.cls() == null || segs.length < 2 ? null : mods.cls(f, fn.cls());
  }

  /** 받는 쪽을 못 풀었을 때: 그 이름의 메서드가 프로젝트에 하나뿐이면 신뢰도 낮음으로. */
  private Target byName(String[] segs) {
    String name = segs[segs.length - 1];
    List<FuncSym> hits = byMethodName.getOrDefault(name, List.of());
    if (hits.size() == 1 && name.length() >= 4 && !COMMON.contains(name)) {
      FuncSym h = hits.get(0);
      return new Target(funcId(h.file(), h.func()), h.func(), "low");
    }
    return null;
  }

  private void calls(JsFile f, Func fn) {
    String from = funcId(f, fn);
    for (Call c : fn.body().calls()) {
      Target t = target(f, fn, c);
      if (t == null || t.id().equals(from)) {
        continue;
      }
      Map<String, String> a = new TreeMap<>();
      a.put("location", f.path() + ":" + c.line());
      if (!c.how().equals("call")) {
        a.put("js.call", c.how());
      }
      if (!t.confidence().equals("high")) {
        a.put("confidence", t.confidence());
        a.put("js.resolution", "name-only");
      }
      if (c.loop() != null) {
        a.put("loop", c.loop());
      }
      edge(from, t.id(), EdgeKind.CALLS, a);
    }
  }

  // ---- HTTP: 감싼 함수 따라가기 ----

  /** 감싼 함수 → 그 함수가 URL 을 받는 HTTP 호출(인자 자리). {@link #http()} 동안만 쓴다. */
  private Map<Func, List<Http>> wrappers;

  /** 함수 → {@code 메서드 경로 @줄} 목록. {@link #http()} 동안만 쓴다. */
  private Map<Func, List<String>> httpOut;

  /** 감싼 함수({@code apiFetch(path)}) 를 부르는 곳까지 URL 을 넘겨 함수마다 {@code 메서드 경로 @줄} 목록을 만든다. */
  private void http() {
    wrappers = new IdentityHashMap<>();
    httpOut = new IdentityHashMap<>();
    owner.forEach(
        (fn, f) -> {
          for (Http h : fn.body().https()) {
            if (h.urlParam() >= 0) {
              wrappers.computeIfAbsent(fn, k -> new ArrayList<>()).add(resolved(f, h));
            } else if (h.url() != null) {
              String path = JsUrls.path(text(f, h.url()));
              if (path != null) {
                addHttp(fn, h.verb() + " " + path + " @" + h.line());
                loop(fn, h.loop(), h.verb() + " " + path + " @" + h.line());
              }
            }
          }
        });
    // 감싼 함수를 감싼 함수: 새로 생긴 감싼 함수가 없을 때까지(최대 4단)
    for (int r = 0; r < 4; r++) {
      if (!round()) {
        break;
      }
    }
    unused();
    resolvedHttp.putAll(httpOut);
  }

  /** 감싼 함수의 URL 틀 안 다른 파일 상수는 그 함수 파일에서 푼다(D-124). */
  private Http resolved(JsFile f, Http h) {
    return h.url() == null
        ? h
        : new Http(
            h.verb(), text(f, h.url()), h.line(), h.via(), h.urlParam(), h.verbParam(), h.loop());
  }

  /** 채운 적 없는 URL 틀(부르는 쪽을 못 찾음)은 그 함수에 틀 그대로({@code GET /items/{}}) 남긴다 — 예전처럼. */
  private void unused() {
    wrappers.forEach(
        (fn, ws) -> {
          for (Http w : ws) {
            String path = w.url() == null || filled.contains(w) ? null : JsUrls.path(w.url());
            if (path != null) {
              String verb = w.verb() == null ? "GET" : w.verb();
              addHttp(fn, verb + " " + path + " @" + w.line());
              loop(fn, w.loop(), verb + " " + path + " @" + w.line());
            }
          }
        });
  }

  /** 부르는 쪽이 채운 URL 틀. {@link #http()} 동안만 쓴다. */
  private final Set<Http> filled = Collections.newSetFromMap(new IdentityHashMap<>());

  /** 반복문 안 HTTP 호출(D-112, 속성 {@code http.loop}: {@code GET /x @12 map}). */
  private void loop(Func fn, String loop, String entry) {
    if (loop != null) {
      List<String> mine = httpLoops.computeIfAbsent(fn, k -> new ArrayList<>());
      if (!mine.contains(entry + " " + loop)) {
        mine.add(entry + " " + loop);
      }
    }
  }

  private void addHttp(Func fn, String entry) {
    List<String> mine = httpOut.computeIfAbsent(fn, k -> new ArrayList<>());
    if (!mine.contains(entry)) {
      mine.add(entry);
    }
  }

  /** 한 바퀴: 감싼 함수를 부르는 곳마다 URL 을 풀거나 위로 넘긴다. 새 감싼 함수가 생기면 참. */
  private boolean round() {
    boolean grew = false;
    for (Map.Entry<Func, JsFile> e : owner.entrySet()) {
      for (Call c : e.getKey().body().calls()) {
        if (!c.how().equals("call") || c.args().isEmpty()) {
          continue;
        }
        Target t = target(e.getValue(), e.getKey(), c);
        List<Http> ws = t == null ? null : wrappers.get(t.func());
        for (Http w : ws == null ? List.<Http>of() : List.copyOf(ws)) {
          grew |= w.urlParam() < c.args().size() && through(e.getValue(), e.getKey(), c, w);
        }
      }
    }
    return grew;
  }

  /** 감싼 함수 {@code w} 를 부르는 호출 {@code c}. 인자가 다시 이 함수의 인자면 이 함수도 감싼 함수가 된다(참). */
  private boolean through(JsFile f, Func fn, Call c, Http w) {
    Val arg = c.args().get(w.urlParam());
    Val verbArg =
        w.verbParam() >= 0 && w.verbParam() < c.args().size() ? c.args().get(w.verbParam()) : null;
    if (arg.param() >= 0) {
      int vp = verbArg != null ? verbArg.param() : -1;
      String tpl = template(f, w, arg.text());
      Http up = new Http(w.verb(), tpl, c.line(), c.target(), arg.param(), vp, c.loop());
      filled.add(w);
      List<Http> mine = wrappers.computeIfAbsent(fn, k -> new ArrayList<>());
      if (mine.stream().anyMatch(x -> x.line() == up.line() && x.urlParam() == up.urlParam())) {
        return false;
      }
      mine.add(up);
      return true;
    }
    String path = JsUrls.path(text(f, filledUrl(w, arg.text())));
    if (path != null) {
      filled.add(w);
      String verb = wrapperVerb(w, c, verbArg);
      addHttp(fn, (verb == null ? "GET" : verb) + " " + path + " @" + c.line());
      loop(fn, c.loop(), (verb == null ? "GET" : verb) + " " + path + " @" + c.line());
    }
    return false;
  }

  /** 위로 넘길 URL 틀: 감싼 함수 틀에 인자 글자(그것도 틀일 수 있다)를 채운다. 틀이 없으면 인자 글자 그대로. */
  private String template(JsFile f, Http w, String arg) {
    String t = w.url() == null ? arg : w.url().replace(JsUrls.SLOT, arg);
    return t.equals(JsUrls.SLOT) ? null : text(f, t);
  }

  /** 부르는 쪽 인자로 채운 URL. 숫자 인자({@code getItem(5)})는 모르는 조각으로 둔다. */
  private static String filledUrl(Http w, String arg) {
    if (w.url() == null) {
      return arg;
    }
    return w.url().replace(JsUrls.SLOT, arg.matches("\\d+") ? "{}" : arg);
  }

  /** 감싼 함수 호출의 메서드: 객체 인자 method → 메서드 인자 → 호출 이름(api.post) → 감싼 함수 안 것. */
  private static String wrapperVerb(Http w, Call c, Val verbArg) {
    if (verbArg != null && JsBody.VERBS.contains(verbArg.text().toLowerCase(Locale.ROOT))) {
      return verbArg.text().toUpperCase(Locale.ROOT);
    }
    String objVerb = w.urlParam() < c.verbs().size() ? c.verbs().get(w.urlParam()) : "";
    if (!objVerb.isEmpty()) {
      return objVerb;
    }
    if (w.verb() != null) {
      return w.verb();
    }
    String last = c.target().substring(c.target().lastIndexOf('.') + 1);
    return JsBody.VERBS.contains(last.toLowerCase(Locale.ROOT))
        ? last.toUpperCase(Locale.ROOT)
        : null;
  }

  /** 다른 파일에서 가져온 문자열 상수 자리({@code {=API_BASE_URL}}) 를 그 값으로, 못 풀면 {@code {}}. */
  private String text(JsFile f, String raw) {
    java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{=([^{}]*)\\}").matcher(raw);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String v = imported(f, m.group(1));
      m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(v == null ? "{}" : v));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  private String imported(JsFile f, String name) {
    for (Import im : f.imports()) {
      if (name.equals(im.local()) && !im.imported().equals("*")) {
        JsFile target = mods.resolve(f, im.source());
        if (target == null) {
          return null;
        }
        String key =
            im.imported().equals("default") || im.imported().equals("cjs") ? null : im.imported();
        for (Map.Entry<String, List<String>> e : target.exports().entrySet()) {
          if (key != null
              && e.getValue().contains(key)
              && target.consts().containsKey(e.getKey())) {
            return target.consts().get(e.getKey());
          }
        }
      }
    }
    return null;
  }

  JsModules modules() {
    return mods;
  }

  JsFile ownerOf(Func fn) {
    return owner.get(fn);
  }

  List<JsConfig.Model> models() {
    return models;
  }
}
