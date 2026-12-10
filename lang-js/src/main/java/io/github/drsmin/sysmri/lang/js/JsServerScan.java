package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Mount;
import io.github.drsmin.sysmri.lang.js.JsModel.SrvRoute;
import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 파일 하나의 Node 서버 라우트(D-112). Express·Koa 라우터·Fastify 단축형 {@code app.get('/x', mw, handler)}·{@code
 * router.route('/x').get(h).post(h2)}, 붙이기 {@code app.use('/api', usersRouter)}·{@code
 * fastify.register(plugin, { prefix: '/v1' })}·Koa {@code new Router({ prefix: '/x' })}, NestJS
 * {@code @Controller('x')} 클래스의 {@code @Get(':id')} 메서드와 {@code app.setGlobalPrefix('api')}. 이름 없는
 * 처리 함수(화살표 등)는 {@link Inline} 으로 돌려주고 함수 만들기는 파서가 한다.
 */
final class JsServerScan {

  static final Set<String> VERBS =
      Set.of("get", "post", "put", "patch", "delete", "del", "all", "head", "options");

  /** 서버 라이브러리(이 중 하나를 가져온 파일만 이름이 흔한 받는 쪽을 믿는다). */
  static final Set<String> SERVER_LIBS =
      Set.of(
          "express",
          "fastify",
          "koa",
          "koa-router",
          "@koa/router",
          "restify",
          "hono",
          "polka",
          "@nestjs/common");

  private static final Set<String> FACTORIES =
      Set.of("express", "Router", "fastify", "Fastify", "Koa", "Hono", "polka", "createServer");

  private static final Set<String> NEST_VERBS =
      Set.of("@Get", "@Post", "@Put", "@Patch", "@Delete", "@All", "@Head", "@Options");

  /** 이름 없는 처리 함수: 토큰 [from, to). */
  record Inline(String name, int from, int to, int line) {}

  private final JsToks t;
  private final Map<String, String> consts;
  private final boolean serverFile;
  private final Set<String> receivers = new HashSet<>(Set.of("app", "router", "server"));
  final List<SrvRoute> routes = new ArrayList<>();
  final List<Mount> mounts = new ArrayList<>();
  final List<Inline> inlines = new ArrayList<>();

  JsServerScan(JsToks t, Map<String, String> consts, boolean serverFile) {
    this.t = t;
    this.consts = consts;
    this.serverFile = serverFile;
  }

  JsServerScan scan() {
    factories();
    for (int k = 0; k < t.size(); k++) {
      if (t.at(k).text().equals("@Controller")) {
        k = nestController(k);
      } else if (receiverAt(k)) {
        member(k);
      }
    }
    return this;
  }

  // ---- 받는 쪽 ----

  /** {@code const app = express()}·{@code express.Router()}·{@code new Router({ prefix })}. */
  private void factories() {
    for (int k = 0; k + 3 < t.size(); k++) {
      int eq = t.is(k + 1, ":") && t.is(k + 3, "=") ? k + 3 : k + 1; // const app: Express = …
      if (!(t.at(k).ident() && t.is(eq, "="))) {
        continue;
      }
      int f = t.is(eq + 1, "new") ? eq + 2 : eq + 1;
      int open = factoryCall(f);
      if (open > 0) {
        String name = t.at(k).text();
        receivers.add(name);
        String prefix = prefixOption(open);
        if (prefix != null) {
          mounts.add(new Mount(name, prefix, "self", t.at(k).line()));
        }
      }
    }
  }

  /** {@code f} 에서 공장 호출이면 여는 괄호 자리, 아니면 -1. */
  private int factoryCall(int f) {
    int k = f;
    if (t.is(k, "require") && t.str(k + 2) && t.is(k + 3, ")")) {
      k += 4; // require('express').Router()
      if (t.is(k, "(")) {
        return k;
      }
      return routerCall(k);
    }
    if (t.at(k) == null) {
      return -1;
    }
    if (t.at(k).is("express") && t.is(k + 1, ".")) {
      return routerCall(k + 1);
    }
    return FACTORIES.contains(t.at(k).text()) && t.is(k + 1, "(") ? k + 1 : -1;
  }

  /** {@code .Router(} 의 여는 괄호 자리. */
  private int routerCall(int k) {
    return t.is(k, ".") && t.is(k + 1, "Router") && t.is(k + 2, "(") ? k + 2 : -1;
  }

  /** 인자 객체의 {@code prefix: '/x'}. */
  private String prefixOption(int open) {
    int close = t.close(open);
    for (int k = open + 1; k + 2 < close; k++) {
      if (t.is(k, "prefix") && t.is(k + 1, ":")) {
        return path(k + 2, k + 3);
      }
    }
    return null;
  }

  private boolean receiverAt(int k) {
    JsToken x = t.at(k);
    return x.ident()
        && receivers.contains(x.text())
        && !t.is(k - 1, ".")
        && t.is(k + 1, ".")
        && t.at(k + 2) != null
        && t.is(k + 3, "(");
  }

  // ---- Express·Koa·Fastify ----

  private void member(int k) {
    String recv = t.at(k).text();
    String m = t.at(k + 2).text();
    int open = k + 3;
    if (VERBS.contains(m)) {
      verb(recv, m, open, null);
    } else if (m.equals("route") && t.str(open + 1)) {
      chain(recv, open);
    } else if (m.equals("use") || m.equals("register")) {
      mount(recv, open, m.equals("register"));
    } else if (m.equals("setGlobalPrefix") && t.str(open + 1)) {
      mounts.add(new Mount("", path(open + 1, open + 2), "nest:global", t.at(k).line()));
    }
  }

  /** {@code router.route('/x').get(h).post(h2)}. */
  private void chain(String recv, int open) {
    String p = path(open + 1, open + 2);
    int j = t.close(open) + 1;
    while (t.is(j, ".") && t.at(j + 1) != null && VERBS.contains(t.at(j + 1).text())) {
      int o = j + 2;
      if (!t.is(o, "(")) {
        return;
      }
      verb(recv, t.at(j + 1).text(), o, p);
      j = t.close(o) + 1;
    }
  }

  /** 등록 하나. {@code fixed} 가 있으면 경로 인자 없이 처리 함수만 받는다({@code route()} 사슬). */
  private void verb(String recv, String m, int open, String fixed) {
    List<int[]> args = t.split(open, t.close(open));
    if (args.isEmpty()) {
      return;
    }
    String p = fixed != null ? fixed : path(args.get(0)[0], args.get(0)[1]);
    int first = fixed != null ? 0 : 1;
    if (p == null || args.size() <= first || !trusted(p, args.get(args.size() - 1))) {
      return;
    }
    String verb = m.equals("del") ? "DELETE" : m.toUpperCase(Locale.ROOT);
    int[] h = args.get(args.size() - 1);
    String handler = handler(verb, p, h);
    if (handler != null) {
      routes.add(new SrvRoute(verb, p, recv, handler, t.at(open).line(), "node"));
    }
  }

  /** 받는 쪽 이름이 흔하면 서버 라이브러리를 가져온 파일이거나 경로가 {@code /} 로 시작해야 한다. */
  private boolean trusted(String p, int[] handler) {
    return serverFile || p.startsWith("/") || inlineFunction(handler[0], handler[1]);
  }

  /** 처리 함수: 이름 없는 함수면 그 이름({@code GET /x}), 참조면 점 이름, 감싼 호출이면 안쪽. */
  private String handler(String verb, String p, int[] r) {
    if (inlineFunction(r[0], r[1])) {
      String base = verb + " " + p;
      String name = base;
      if (inlines.stream().anyMatch(i -> i.name().equals(base))) {
        name = base + " @" + t.at(r[0]).line();
      }
      inlines.add(new Inline(name, r[0], r[1], t.at(r[0]).line()));
      return name;
    }
    String d = dotted(r[0], r[1]);
    if (d != null) {
      return d;
    }
    // asyncHandler(ctrl.list) · catchAsync(async (req, res) => …)
    if (t.at(r[0]).ident() && t.is(r[0] + 1, "(") && t.close(r[0] + 1) == r[1] - 1) {
      return handler(verb, p, new int[] {r[0] + 2, r[1] - 1});
    }
    return null;
  }

  private boolean inlineFunction(int a, int b) {
    int k = t.is(a, "async") ? a + 1 : a;
    if (t.is(k, "function")) {
      return true;
    }
    if (t.is(k, "(")) {
      return t.is(t.close(k) + 1, "=>") || t.is(t.close(k) + 1, ":");
    }
    return t.at(k) != null && t.at(k).ident() && t.is(k + 1, "=>") && k + 1 < b;
  }

  /** {@code a}·{@code a.b}·{@code a.b.c} 만으로 된 범위면 그 이름. */
  private String dotted(int a, int b) {
    StringBuilder sb = new StringBuilder();
    for (int k = a; k < b; k++) {
      boolean even = (k - a) % 2 == 0;
      JsToken x = t.at(k);
      if (even ? !x.ident() : !x.is(".")) {
        return null;
      }
      sb.append(x.text());
    }
    return sb.length() == 0 || (b - a) % 2 == 0 ? null : sb.toString();
  }

  /** {@code app.use('/api', router, other)}·{@code fastify.register(plugin, { prefix: '/v1' })}. */
  private void mount(String recv, int open, boolean register) {
    List<int[]> args = t.split(open, t.close(open));
    int line = t.at(open).line();
    if (register) {
      if (args.size() >= 2 && t.is(args.get(1)[0], "{")) {
        String p = prefixOption(args.get(1)[0]);
        String target = target(args.get(0));
        if (p != null && target != null) {
          mounts.add(new Mount(recv, p, target, line));
        }
      }
      return;
    }
    if (args.size() < 2) {
      return;
    }
    String p = path(args.get(0)[0], args.get(0)[1]);
    if (p == null) {
      return;
    }
    for (int i = 1; i < args.size(); i++) {
      String target = target(args.get(i));
      if (target != null) {
        mounts.add(new Mount(recv, p, target, line));
      }
    }
  }

  /** 붙이는 대상: 이름({@code users})·{@code users.routes()}·{@code require('./users')}. */
  private String target(int[] r) {
    if (t.is(r[0], "require") && t.str(r[0] + 2)) {
      return "require:" + t.at(r[0] + 2).text();
    }
    JsToken x = t.at(r[0]);
    if (x == null || !x.ident()) {
      return null;
    }
    boolean alone = r[1] == r[0] + 1;
    boolean routesCall = t.is(r[0] + 1, ".") && t.is(r[0] + 2, "routes");
    return alone || routesCall ? x.text() : null;
  }

  // ---- 경로 ----

  /** [a, b) 가 문자열·변수 없는 템플릿·모듈 상수 하나면 그 값(앞 {@code /} 붙임). */
  String path(int a, int b) {
    if (b != a + 1 || t.at(a) == null) {
      return null;
    }
    JsToken x = t.at(a);
    String v = null;
    if (x.kind() == Kind.STRING || x.kind() == Kind.TEMPLATE && !x.text().contains("${")) {
      v = x.text();
    } else if (x.ident() && consts.containsKey(x.text())) {
      v = consts.get(x.text());
    }
    return v == null || v.contains("{}") ? null : v;
  }

  // ---- NestJS ----

  /** {@code @Controller('x') export class X { @Get(':id') find() {} }}. 클래스 본문 끝 자리. */
  private int nestController(int k) {
    String base = "";
    int j = k + 1;
    if (t.is(j, "(")) {
      int c = t.close(j);
      base = t.str(j + 1) ? t.at(j + 1).text() : orEmpty(prefixLike(j));
      j = c + 1;
    }
    int cls = j;
    while (cls < t.size() && !t.is(cls, "class")) {
      cls++;
    }
    if (cls + 1 >= t.size()) {
      return k;
    }
    String name = t.at(cls + 1).text();
    int open = cls + 2;
    while (open < t.size() && !t.is(open, "{")) {
      open++;
    }
    int close = t.close(open);
    nestMembers(name, base, open, close);
    return close;
  }

  private String prefixLike(int open) {
    int close = t.close(open);
    for (int k = open + 1; k + 2 < close; k++) {
      if (t.is(k, "path") && t.is(k + 1, ":") && t.str(k + 2)) {
        return t.at(k + 2).text();
      }
      if (t.is(k, "[") && t.str(k + 1)) {
        return t.at(k + 1).text();
      }
    }
    return null;
  }

  private static String orEmpty(String s) {
    return s == null ? "" : s;
  }

  private void nestMembers(String cls, String base, int open, int close) {
    String[] pending = null; // {verb, sub}
    int k = open + 1;
    while (k < close) {
      JsToken x = t.at(k);
      if (x.ident() && x.text().startsWith("@")) {
        if (NEST_VERBS.contains(x.text())) {
          pending = new String[] {x.text().substring(1).toUpperCase(Locale.ROOT), nestSub(k)};
        }
        k = t.is(k + 1, "(") ? t.close(k + 1) + 1 : k + 1;
      } else if (pending != null && x.ident() && methodName(k)) {
        routes.add(
            new SrvRoute(pending[0], join(base, pending[1]), cls, x.text(), x.line(), "nest"));
        pending = null;
        k++;
      } else {
        k = JsToks.open(x) ? t.close(k) + 1 : k + 1;
      }
    }
  }

  private String nestSub(int k) {
    return t.is(k + 1, "(") && t.str(k + 2) ? t.at(k + 2).text() : "";
  }

  /** 메서드 이름 자리인가(꾸밈말 아님, 뒤가 인자 괄호). */
  private boolean methodName(int k) {
    return !JsDeclParser.MODIFIERS.contains(t.at(k).text())
        && (t.is(k + 1, "(") || t.is(k + 1, "<"));
  }

  /** 경로 마디 잇기({@code users} + {@code :id} → {@code /users/:id}). */
  static String join(String a, String b) {
    String s = "/" + strip(a) + "/" + strip(b);
    s = s.replaceAll("/+", "/");
    return s.length() > 1 && s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
  }

  private static String strip(String s) {
    String r = s;
    while (r.startsWith("/")) {
      r = r.substring(1);
    }
    while (r.endsWith("/")) {
      r = r.substring(0, r.length() - 1);
    }
    return r;
  }
}
