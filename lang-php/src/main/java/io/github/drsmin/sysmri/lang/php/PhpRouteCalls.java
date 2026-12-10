package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpLexer.Kind;
import io.github.drsmin.sysmri.lang.php.PhpLexer.Tok;
import io.github.drsmin.sysmri.lang.php.PhpModel.Arg;
import io.github.drsmin.sysmri.lang.php.PhpModel.Chain;
import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import io.github.drsmin.sysmri.lang.php.PhpModel.RootKind;
import io.github.drsmin.sysmri.lang.php.PhpModel.Seg;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 코드로 등록하는 라우트(D-142): Laravel {@code Route::get('/x', [C::class, 'm'])}·{@code 'C@m'}·{@code
 * resource}·{@code group}·{@code prefix}·{@code controller}, Lumen {@code $router->get}, Slim
 * {@code $app->get('/x', C::class . ':m')}. 묶음 안 등록은 이름 없는 함수를 받은 식의 접두·이름공간을 물려받는다. {@code
 * routes/api.php} 는 Laravel 관례대로 {@code /api} 아래다.
 */
final class PhpRouteCalls {

  private static final Set<String> VERBS =
      Set.of("get", "post", "put", "patch", "delete", "options", "any");
  private static final Set<String> ROUTERS =
      Set.of("router", "route", "routes", "app", "group", "r", "api", "web");
  private static final String LARAVEL_NS = "App\\Http\\Controllers";

  /** resource 메서드: 이름, HTTP, 경로 꼬리. */
  private static final String[][] RESOURCE = {
    {"index", "GET", ""},
    {"create", "GET", "/create"},
    {"store", "POST", ""},
    {"show", "GET", "/{id}"},
    {"edit", "GET", "/{id}/edit"},
    {"update", "PUT,PATCH", "/{id}"},
    {"destroy", "DELETE", "/{id}"}
  };

  /**
   * 묶음 문맥.
   *
   * @param prefix 경로 접두
   * @param ns 컨트롤러 이름공간(Laravel 문자열 액션용)
   * @param controller {@code Route::controller(X::class)} 의 X
   */
  private record Ctx(String prefix, String ns, String controller) {}

  private final PhpIndex idx;
  private final PhpRoutes out;

  PhpRouteCalls(PhpIndex idx, PhpRoutes out) {
    this.idx = idx;
    this.out = out;
  }

  void collect() {
    for (PhpFile f : idx.files()) {
      String base = f.path().matches("(.*/)?routes/api\\.php") ? "/api" : "";
      for (Func fn : PhpLinker.all(f)) {
        Map<Integer, Ctx> ctx = new HashMap<>();
        for (Chain c : fn.chains()) {
          if (!router(c)) {
            continue;
          }
          Ctx parent = c.parent() >= 0 ? ctx.get(c.parent()) : null;
          ctx.put(c.id(), chain(f, c, parent != null ? parent : new Ctx(base, "", null)));
        }
      }
    }
  }

  private static boolean router(Chain c) {
    if (c.root() == RootKind.STATIC) {
      String s = c.text().substring(c.text().lastIndexOf('\\') + 1);
      return s.equals("Route") || s.equals("Router");
    }
    return c.root() == RootKind.VAR && ROUTERS.contains(c.text().toLowerCase(Locale.ROOT));
  }

  private Ctx chain(PhpFile f, Chain c, Ctx ctx) {
    Ctx cur = ctx;
    for (Seg s : c.segs()) {
      String n = s.name().toLowerCase(Locale.ROOT);
      String a0 = s.args().isEmpty() ? null : s.args().get(0).str();
      switch (n) {
        case "prefix" -> cur = new Ctx(cur.prefix() + "/" + nz(a0), cur.ns(), cur.controller());
        case "namespace" -> cur = new Ctx(cur.prefix(), join(cur.ns(), nz(a0)), cur.controller());
        case "controller" -> cur = new Ctx(cur.prefix(), cur.ns(), cls(s.args()));
        case "group" -> cur = group(s, cur);
        case "match" -> match(f, s, cur);
        case "resource", "apiresource" -> resource(f, s, n.equals("apiresource"), c, cur);
        default -> verb(f, s, n, cur);
      }
    }
    return cur;
  }

  private void match(PhpFile f, Seg s, Ctx cur) {
    if (s.args().size() >= 3) {
      Set<String> verbs = new LinkedHashSet<>();
      s.args().get(0).strings().forEach(v -> verbs.add(v.toUpperCase(Locale.ROOT)));
      route(f, s, verbs, s.args().get(1), s.args().get(2), cur);
    }
  }

  private void verb(PhpFile f, Seg s, String n, Ctx cur) {
    if (VERBS.contains(n) && s.args().size() >= 2) {
      Set<String> v = n.equals("any") ? Set.of() : Set.of(n.toUpperCase(Locale.ROOT));
      route(f, s, v, s.args().get(0), s.args().get(1), cur);
    }
  }

  /** {@code group(['prefix' => 'x', 'namespace' => 'Api'], fn)} — 배열 인자의 키. */
  private Ctx group(Seg s, Ctx cur) {
    for (Arg a : s.args()) {
      if (a.closure()) {
        continue;
      }
      Map<String, String> kv = pairs(a.toks());
      if (kv.containsKey("prefix")) {
        cur = new Ctx(cur.prefix() + "/" + kv.get("prefix"), cur.ns(), cur.controller());
      }
      if (kv.containsKey("namespace")) {
        cur = new Ctx(cur.prefix(), join(cur.ns(), kv.get("namespace")), cur.controller());
      }
    }
    return cur;
  }

  /** {@code 'k' => 'v'} 쌍. */
  static Map<String, String> pairs(List<Tok> t) {
    Map<String, String> out = new HashMap<>();
    for (int k = 0; k + 2 < t.size(); k++) {
      if (t.get(k).kind() == Kind.STRING
          && t.get(k + 1).is("=>")
          && t.get(k + 2).kind() == Kind.STRING) {
        out.putIfAbsent(t.get(k).text(), t.get(k + 2).text());
      }
    }
    return out;
  }

  private void route(PhpFile f, Seg s, Set<String> verbs, Arg path, Arg action, Ctx ctx) {
    String p = path.str();
    if (p == null) {
      return;
    }
    String target = action(action, ctx);
    if (target != null) {
      out.add("api", ctx.prefix() + "/" + p, verbs, target, f.path() + ":" + s.line(), "laravel");
    }
  }

  private void resource(PhpFile f, Seg s, boolean api, Chain c, Ctx ctx) {
    if (s.args().size() < 2 || s.args().get(0).str() == null) {
      return;
    }
    String name = s.args().get(0).str();
    String ctl = controller(s.args().get(1), ctx);
    if (ctl == null) {
      return;
    }
    Pick pick = Pick.of(s, c);
    for (String[] r : RESOURCE) {
      PhpIndex.Hit h = pick.skips(api, r[0]) ? null : idx.method(ctl, r[0]);
      if (h != null) {
        Set<String> verbs = new LinkedHashSet<>(List.of(r[1].split(",")));
        out.add(
            "api",
            ctx.prefix() + "/" + name + r[2],
            verbs,
            PhpLinker.funcId(h.file(), h.func()),
            f.path() + ":" + s.line(),
            "laravel");
      }
    }
  }

  /** resource 의 only·except(옵션 배열이나 뒤 체인). */
  private record Pick(Set<String> only, Set<String> except) {
    static Pick of(Seg s, Chain c) {
      Pick p = new Pick(new LinkedHashSet<>(), new LinkedHashSet<>());
      if (s.args().size() >= 3) {
        Map<String, List<String>> opts = lists(s.args().get(2).toks());
        p.only.addAll(opts.getOrDefault("only", List.of()));
        p.except.addAll(opts.getOrDefault("except", List.of()));
      }
      for (Seg more : c.segs()) {
        if (more.args().isEmpty()) {
          continue;
        }
        if (more.name().equalsIgnoreCase("only")) {
          p.only.addAll(more.args().get(0).strings());
        } else if (more.name().equalsIgnoreCase("except")) {
          p.except.addAll(more.args().get(0).strings());
        }
      }
      return p;
    }

    boolean skips(boolean api, String action) {
      return api && (action.equals("create") || action.equals("edit"))
          || !only.isEmpty() && !only.contains(action)
          || except.contains(action);
    }
  }

  /** 액션 → 받는 함수 id. */
  private String action(Arg a, Ctx ctx) {
    String ctl = null;
    String method = null;
    if (!a.classes().isEmpty()) {
      ctl = a.classes().get(0);
      List<String> strs = a.strings();
      method = strs.isEmpty() ? "__invoke" : strs.get(strs.size() - 1).replaceFirst("^:", "");
    } else {
      String s = a.str();
      if (s == null) {
        s = a.strings().stream().filter(x -> x.contains("@")).findFirst().orElse(null);
      }
      if (s == null) {
        return null;
      }
      int at = Math.max(s.indexOf('@'), s.indexOf(':'));
      if (at > 0) {
        Cls c = byName(s.substring(0, at), ctx);
        ctl = c == null ? null : c.fqn();
        method = s.substring(at + 1);
      } else if (ctx.controller() != null) {
        ctl = ctx.controller();
        method = s;
      }
    }
    PhpIndex.Hit h = ctl == null ? null : idx.method(ctl, method);
    return h == null ? null : PhpLinker.funcId(h.file(), h.func());
  }

  private String controller(Arg a, Ctx ctx) {
    if (!a.classes().isEmpty()) {
      return a.classes().get(0);
    }
    Cls c = a.str() == null ? null : byName(a.str(), ctx);
    return c == null ? null : c.fqn();
  }

  private Cls byName(String name, Ctx ctx) {
    String n = name.startsWith("\\") ? name.substring(1) : name;
    if (!ctx.ns().isEmpty()) {
      Cls c = idx.cls(join(LARAVEL_NS, join(ctx.ns(), n)));
      if (c == null) {
        c = idx.cls(join(ctx.ns(), n));
      }
      if (c != null) {
        return c;
      }
    }
    Cls c = idx.cls(join(LARAVEL_NS, n));
    return c != null ? c : idx.bySimple(n);
  }

  private static String cls(List<Arg> args) {
    return args.isEmpty() || args.get(0).classes().isEmpty() ? null : args.get(0).classes().get(0);
  }

  private static String join(String a, String b) {
    String x = a.replaceAll("^\\\\|\\\\$", "");
    String y = b.replaceAll("^\\\\|\\\\$", "");
    if (b.startsWith("\\") || x.isEmpty()) {
      return y;
    }
    return y.isEmpty() ? x : x + "\\" + y;
  }

  /** {@code ['only' => ['a', 'b']]} → 키 → 문자열들. */
  static Map<String, List<String>> lists(List<Tok> t) {
    Map<String, List<String>> out = new HashMap<>();
    for (int k = 0; k + 2 < t.size(); k++) {
      if (t.get(k).kind() == Kind.STRING && t.get(k + 1).is("=>") && t.get(k + 2).is("[")) {
        int c = PhpToks.close(t, k + 2);
        out.put(
            t.get(k).text(),
            t.subList(k + 3, c).stream()
                .filter(x -> x.kind() == Kind.STRING)
                .map(Tok::text)
                .toList());
      }
    }
    return out;
  }

  private static String nz(String s) {
    return s == null ? "" : s;
  }
}
