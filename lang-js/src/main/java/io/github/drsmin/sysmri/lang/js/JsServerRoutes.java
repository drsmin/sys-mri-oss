package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModel.Mount;
import io.github.drsmin.sysmri.lang.js.JsModel.SrvRoute;
import io.github.drsmin.sysmri.lang.js.JsModules.FuncSym;
import io.github.drsmin.sysmri.lang.js.JsModules.Sym;
import io.github.drsmin.sysmri.lang.js.JsRoutes.Entry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Node 서버 라우트 → API 진입점(D-112). 파일마다 읽은 등록({@link SrvRoute})에 붙이기 접두({@link Mount})를 파일을 넘어 이어
 * {@code api:/경로} 를 만든다: {@code app.use('/api', require('./routes/users'))} 아래 {@code
 * router.get('/:id')} 는 {@code api:/api/users/{id}}. 같은 경로에 메서드가 여럿이면 {@code 경로#GET}. NestJS 는 컨트롤러
 * 경로 + 메서드 경로 + {@code setGlobalPrefix}.
 */
final class JsServerRoutes {

  private static final int MAX_DEPTH = 6;

  private final JsModules mods;

  JsServerRoutes(JsModules mods) {
    this.mods = mods;
  }

  /** 진입점 목록(경로가 겹치는 것은 메서드로 가른다). */
  List<Entry> entries() {
    String global = globalPrefix();
    List<Entry> raw = new ArrayList<>();
    for (JsFile f : mods.files().values()) {
      for (SrvRoute r : f.server()) {
        String target = target(f, r);
        if (target == null) {
          continue;
        }
        Set<String> prefixes =
            r.via().equals("nest") ? Set.of(global) : prefixes(f, r.receiver(), 0);
        for (String p : prefixes) {
          String path = normalize(JsServerScan.join(p, r.path()));
          Set<String> verbs = r.verb().equals("ALL") ? Set.of() : Set.of(r.verb());
          raw.add(
              new Entry(
                  "api", path, verbs, target, List.of(), f.path() + ":" + r.line(), router(f, r)));
        }
      }
    }
    Map<String, Integer> perPath = new HashMap<>();
    raw.forEach(e -> perPath.merge(e.key(), 1, Integer::sum));
    List<Entry> out = new ArrayList<>();
    for (Entry e : raw) {
      boolean split = perPath.get(e.key()) > 1 && !e.verbs().isEmpty();
      String key = split ? e.key() + "#" + e.verbs().iterator().next() : e.key();
      out.add(new Entry("api", key, e.verbs(), e.target(), e.extra(), e.location(), e.router()));
    }
    return out;
  }

  private String globalPrefix() {
    for (JsFile f : mods.files().values()) {
      for (Mount m : f.mounts()) {
        if (m.target().equals("nest:global")) {
          return m.path();
        }
      }
    }
    return "";
  }

  private static String router(JsFile f, SrvRoute r) {
    if (r.via().equals("nest")) {
      return "nest";
    }
    for (Import im : f.imports()) {
      String s = im.source();
      if (JsServerScan.SERVER_LIBS.contains(s)) {
        return s.contains("koa") ? "koa" : s;
      }
    }
    return "node";
  }

  // ---- 처리 함수 ----

  private String target(JsFile f, SrvRoute r) {
    if (r.via().equals("nest")) {
      for (Func fn : f.funcs()) {
        if (r.receiver().equals(fn.cls()) && r.handler().equals(fn.name())) {
          return JsLinker.funcId(f, fn);
        }
      }
      return null;
    }
    for (Func fn : f.funcs()) {
      if (fn.cls() == null && fn.name().equals(r.handler())) {
        return JsLinker.funcId(f, fn);
      }
    }
    String[] parts = r.handler().split("\\.");
    Sym s = mods.local(f, parts[0]);
    for (int i = 1; i < parts.length && s != null; i++) {
      s = mods.member(s, parts[i]);
    }
    return s instanceof FuncSym fs ? JsLinker.funcId(fs.file(), fs.func()) : null;
  }

  // ---- 붙이기 접두 ----

  /** 받는 쪽 {@code recv} 에 붙는 접두들(없으면 빈 값 하나). */
  Set<String> prefixes(JsFile f, String recv, int depth) {
    Set<String> out = new LinkedHashSet<>();
    if (depth < MAX_DEPTH) {
      for (Mount m : f.mounts()) {
        if (m.target().equals(recv) && !m.receiver().equals(recv)) {
          prefixes(f, m.receiver(), depth + 1)
              .forEach(p -> out.add(JsServerScan.join(p, m.path())));
        }
      }
      if (out.isEmpty()) {
        crossFile(f, depth, out);
      }
    }
    if (out.isEmpty()) {
      out.add("");
    }
    String own = own(f, recv);
    Set<String> withOwn = new LinkedHashSet<>();
    out.forEach(p -> withOwn.add(own.isEmpty() ? p : JsServerScan.join(p, own)));
    return withOwn;
  }

  /** 다른 파일이 이 파일을 붙였으면 그 접두. */
  private void crossFile(JsFile f, int depth, Set<String> out) {
    for (JsFile g : mods.files().values()) {
      if (g == f) {
        continue;
      }
      for (Mount m : g.mounts()) {
        if (targetFile(g, m) == f) {
          prefixes(g, m.receiver(), depth + 1)
              .forEach(p -> out.add(JsServerScan.join(p, m.path())));
        }
      }
    }
  }

  /** Koa {@code new Router({ prefix })}. */
  private static String own(JsFile f, String recv) {
    for (Mount m : f.mounts()) {
      if (m.target().equals("self") && m.receiver().equals(recv)) {
        return m.path();
      }
    }
    return "";
  }

  private JsFile targetFile(JsFile g, Mount m) {
    String t = m.target();
    if (t.startsWith("require:")) {
      return mods.resolve(g, t.substring("require:".length()));
    }
    for (Import im : g.imports()) {
      if (t.equals(im.local())) {
        return mods.resolve(g, im.source());
      }
    }
    return null;
  }

  /** {@code :id}·{@code :id?} → {@code {id}}, {@code *} → {@code {rest*}}. */
  static String normalize(String path) {
    StringBuilder sb = new StringBuilder();
    for (String seg : path.split("/", -1)) {
      if (sb.length() > 0 || !seg.isEmpty()) {
        sb.append('/');
      }
      if (seg.startsWith(":")) {
        sb.append('{').append(seg.substring(1).replaceAll("[?+*]$|\\(.*$", "")).append('}');
      } else if (seg.equals("*") || seg.equals("(.*)")) {
        sb.append("{rest*}");
      } else {
        sb.append(seg);
      }
    }
    String s = sb.toString().replaceAll("/+", "/");
    return s.isEmpty() ? "/" : s;
  }
}
