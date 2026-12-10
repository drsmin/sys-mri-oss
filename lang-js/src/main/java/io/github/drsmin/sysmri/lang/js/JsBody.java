package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Body;
import io.github.drsmin.sysmri.lang.js.JsModel.Call;
import io.github.drsmin.sysmri.lang.js.JsModel.Http;
import io.github.drsmin.sysmri.lang.js.JsModel.Orm;
import io.github.drsmin.sysmri.lang.js.JsModel.Secret;
import io.github.drsmin.sysmri.lang.js.JsModel.Sql;
import io.github.drsmin.sysmri.lang.js.JsModel.Val;
import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 함수 본문(토큰 구간) 하나를 읽는다(D-111): 호출·참조·JSX 컴포넌트, 백엔드 HTTP 호출(fetch·axios·생성 클라이언트·감싼 함수), SQL(태그 템플릿
 * {@code sql`…`}·{@code query("…")}), Prisma 조작, 훅, 반복 안 호출. URL·SQL 문자열은 지역 상수·모듈 상수·인자를 따라 간단히 값을
 * 추정한다({@link Val}).
 */
final class JsBody {

  /** 호출·참조로 보지 않는 낱말. */
  static final Set<String> KEYWORDS =
      Set.of(
          "if",
          "for",
          "while",
          "switch",
          "catch",
          "return",
          "typeof",
          "function",
          "await",
          "async",
          "import",
          "super",
          "do",
          "else",
          "try",
          "finally",
          "throw",
          "case",
          "default",
          "break",
          "continue",
          "const",
          "let",
          "var",
          "new",
          "delete",
          "void",
          "yield",
          "in",
          "of",
          "instanceof",
          "class",
          "extends",
          "true",
          "false",
          "null",
          "undefined",
          "this",
          "as",
          "satisfies",
          "type",
          "interface",
          "export",
          "from",
          "static",
          "public",
          "private",
          "protected",
          "readonly",
          "get",
          "set",
          "keyof",
          "declare",
          "abstract",
          "enum",
          "implements",
          "with",
          "debugger",
          "NaN",
          "Infinity",
          "arguments",
          "console",
          "window",
          "document",
          "JSON",
          "Math",
          "Object",
          "Array",
          "String",
          "Number",
          "Boolean",
          "Promise",
          "Date",
          "Error",
          "Map",
          "Set",
          "Symbol",
          "RegExp",
          "process",
          "require",
          "module",
          "exports",
          "globalThis",
          "React");

  static final Set<String> VERBS =
      Set.of("get", "post", "put", "patch", "delete", "head", "options");

  /** URL 을 첫 인자로 받는 HTTP 함수. */
  private static final Set<String> FETCHERS =
      Set.of(
          "fetch",
          "window.fetch",
          "globalThis.fetch",
          "$fetch",
          "ofetch",
          "useFetch",
          "useLazyFetch",
          "useSWR",
          "useSWRImmutable",
          "useSWRMutation",
          "useSWRInfinite",
          "ky",
          "got",
          "axios",
          "axios.request",
          "superagent",
          "request");

  private static final Set<String> LOOP_METHODS =
      Set.of("map", "forEach", "flatMap", "reduce", "some", "every");

  private static final Pattern SECRET_NAME =
      Pattern.compile(
          "(?i).*(secret|token|api_?key|apikey|password|passwd|private_?key|access_?key|auth_?key"
              + "|client_?secret).*");
  private static final Pattern SECRET_VALUE =
      Pattern.compile(
          "^(sk_live_|sk-[A-Za-z0-9]{20}|AKIA[0-9A-Z]{16}|ghp_|github_pat_|xox[bpas]-|AIza[0-9A-Za-z_-]{30}"
              + "|-----BEGIN).*");

  /** 빌드 때 브라우저 번들에 그대로 박히는 공개 환경 변수인데 이름이 비밀 같은 것(D-112). */
  private static final Pattern PUBLIC_ENV_SECRET =
      Pattern.compile(
          "^(NEXT_PUBLIC|VITE|REACT_APP|EXPO_PUBLIC|NUXT_PUBLIC|GATSBY)_\\w*"
              + "(SECRET|PASSWORD|PRIVATE|SERVICE_ROLE|ACCESS_KEY|DB_)\\w*$");

  private final JsToks t;
  private final int from;
  private final int to;
  private final List<String> params;
  private final Map<String, String> consts;
  private final Map<String, Val> env = new HashMap<>();
  private final Map<String, int[]> envObj = new HashMap<>();
  private final String[] loop;

  private final List<Call> calls = new ArrayList<>();
  private final List<Http> https = new ArrayList<>();
  private final List<Sql> sqls = new ArrayList<>();
  private final List<Orm> orms = new ArrayList<>();
  private final JsOrmUse orm;
  private final Map<String, Integer> hooks = new TreeMap<>();
  private final Set<String> verbs = new TreeSet<>();
  private final List<Secret> secrets = new ArrayList<>();
  private int jsx;

  private JsBody(JsToks t, int from, int to, List<String> params, Map<String, String> consts) {
    this.t = t;
    this.from = from;
    this.to = Math.min(to, t.size());
    this.params = params;
    this.consts = consts;
    this.orm = new JsOrmUse(t);
    this.loop = new String[Math.max(0, this.to - from)];
  }

  /** [from, to) 를 읽는다. {@code consts} 는 모듈 수준 문자열 상수. */
  static Body read(JsToks t, int from, int to, List<String> params, Map<String, String> consts) {
    if (from >= to) {
      return Body.EMPTY;
    }
    JsBody b = new JsBody(t, from, to, params, consts);
    b.loops();
    b.scan();
    boolean useServer = (t.is(from, "{") && directive(t.at(from + 1))) || directive(t.at(from));
    return new Body(
        b.calls, b.https, b.sqls, b.orms, b.hooks, b.jsx, useServer, b.verbs, b.secrets);
  }

  /** 모듈 상수만 보고 [a, b) 값 추정. */
  static Val evalOnly(JsToks t, int a, int b, Map<String, String> consts) {
    return evalWith(t, a, b, List.of(), consts);
  }

  /** 인자 이름을 아는 식 하나의 값(URL 만드는 화살표 함수 몸통, D-124). */
  static Val evalWith(JsToks t, int a, int b, List<String> params, Map<String, String> consts) {
    return new JsBody(t, a, b, params, consts).eval(a, b);
  }

  private static boolean directive(JsToken k) {
    return k != null && k.kind() == Kind.STRING && k.text().equals("use server");
  }

  // ---- 반복 구간 ----

  private void loops() {
    for (int k = from; k < to; k++) {
      JsToken x = t.at(k);
      if (x.is("for") || x.is("while")) {
        statementLoop(k, x.text());
      } else if (x.is("do") && t.is(k + 1, "{")) {
        mark(k, t.close(k + 1), "while");
      } else if (loopMethod(k, x)) {
        mark(k + 1, t.close(k + 1), x.text());
      }
    }
  }

  private void statementLoop(int k, String kind) {
    int o = t.is(k + 1, "await") ? k + 2 : k + 1;
    if (t.is(o, "(")) {
      int c = t.close(o);
      mark(k, t.is(c + 1, "{") ? t.close(c + 1) : t.stmtEnd(c + 1, to), kind);
    }
  }

  /** {@code xs.map(…)}·{@code xs?.forEach(…)}. */
  private boolean loopMethod(int k, JsToken x) {
    return x.ident()
        && LOOP_METHODS.contains(x.text())
        && k > from
        && (t.is(k - 1, ".") || t.is(k - 1, "?."))
        && t.is(k + 1, "(");
  }

  private void mark(int a, int b, String kind) {
    for (int k = Math.max(a, from); k <= Math.min(b, to - 1); k++) {
      if (loop[k - from] == null) {
        loop[k - from] = kind;
      }
    }
  }

  private String loopAt(int k) {
    return k >= from && k < to ? loop[k - from] : null;
  }

  // ---- 본문 훑기 ----

  private void scan() {
    for (int k = from; k < to; k++) {
      JsToken x = t.at(k);
      switch (x.kind()) {
        case JSX_OPEN -> {
          jsx++;
          String n = x.text();
          if (!n.isEmpty() && (Character.isUpperCase(n.charAt(0)) || n.contains("."))) {
            calls.add(new Call(n, x.line(), "jsx", List.of(), loopAt(k)));
          }
        }
        case STRING -> verbCheck(k, x);
        case IDENT -> k = ident(k);
        default -> {}
      }
    }
  }

  /** {@code req.method === 'POST'}·{@code case 'POST':}. */
  private void verbCheck(int k, JsToken x) {
    String v = x.text();
    if (!VERBS.contains(v.toLowerCase(Locale.ROOT)) || !v.equals(v.toUpperCase(Locale.ROOT))) {
      return;
    }
    JsToken p = t.at(k - 1);
    if (p != null && (p.is("===") || p.is("==") || p.is("case") || p.is("!=="))) {
      verbs.add(v);
    }
  }

  /** 낱말 하나에서: 지역 선언·호출·참조. 다음에 볼 자리 - 1 을 돌려준다. */
  private int ident(int k) {
    JsToken prev = t.at(k - 1);
    String w = t.at(k).text();
    if (prev != null && (prev.is(".") || prev.is("?."))) {
      member(k, w);
      return k;
    }
    if (skipWord(k, w)) {
      return k;
    }
    List<String> segs = new ArrayList<>();
    segs.add(w);
    int j = chain(k + 1, segs);
    int open = callOpen(j);
    if (open >= 0) {
      call(k, segs, String.join(".", segs), open, prev != null && prev.is("new"));
      return j - 1;
    }
    int tj = t.is(j, "<") ? t.skipAngles(j) : j;
    JsToken tpl = t.at(tj);
    if (tpl != null && tpl.kind() == Kind.TEMPLATE && !tpl.nl()) {
      tagged(segs, tpl);
      return j - 1;
    }
    secret(k, w, t.at(j));
    if (reference(k, segs, j)) {
      calls.add(new Call(String.join(".", segs), t.at(k).line(), "ref", List.of(), loopAt(k)));
    }
    return j - 1;
  }

  /** {@code (options.client ?? client).post({...})} — 받는 쪽이 식이면 이름 없는 대상으로 본다. */
  private void member(int k, String w) {
    if (PUBLIC_ENV_SECRET.matcher(w).matches()) {
      secrets.add(new Secret(w, "(공개 환경 변수)", t.at(k).line()));
    }
    if (t.is(k - 2, ")") || t.is(k - 2, "]")) {
      int open = t.is(k + 1, "<") ? t.skipAngles(k + 1) : k + 1;
      if (t.is(open, "(")) {
        call(k, List.of("?", w), "?." + w, open, false);
      }
    }
  }

  /** 지역 선언·{@code new}(다음 낱말이 생성 호출로 잡힌다)·예약어. */
  private boolean skipWord(int k, String w) {
    if ((w.equals("const") || w.equals("let") || w.equals("var")) && local(k + 1)) {
      return true;
    }
    if (w.equals("new") && t.at(k + 1) != null && t.at(k + 1).ident()) {
      return true;
    }
    return KEYWORDS.contains(w) && !w.equals("this");
  }

  /** {@code a.b?.c!.d} 이름 마디를 모으고 그 다음 자리. */
  private int chain(int j, List<String> segs) {
    while (true) {
      if (t.is(j, "!") && (t.is(j + 1, ".") || t.is(j + 1, "?."))) {
        j++;
      }
      if (!(t.is(j, ".") || t.is(j, "?.")) || t.at(j + 1) == null || !t.at(j + 1).ident()) {
        return j;
      }
      segs.add(t.at(j + 1).text());
      j += 2;
    }
  }

  /** 호출 괄호 자리({@code f<T>(}·{@code f?.(} 포함). 호출이 아니면 -1. */
  private int callOpen(int j) {
    int open = j;
    if (t.is(open, "<")) {
      int after = t.skipAngles(open);
      if (after != open && t.is(after, "(")) {
        open = after;
      }
    }
    if (t.is(open, "?.") && t.is(open + 1, "(")) {
      open++;
    }
    return t.is(open, "(") ? open : -1;
  }

  /** 다른 함수·컴포넌트를 가리키는 참조인가(객체 키·인자·대입 대상·지역 이름은 아니다). */
  private boolean reference(int k, List<String> segs, int j) {
    JsToken nx = t.at(j);
    boolean single = segs.size() == 1;
    String head = segs.get(0);
    if (nx != null && nx.is(":") && (t.is(k - 1, "{") || t.is(k - 1, ","))) {
      return false; // 객체 키
    }
    if (single && (t.is(j, "=>") || t.is(j, "=") || head.equals("this"))) {
      return false; // 인자·대입 대상·this
    }
    return !params.contains(head) && !env.containsKey(head);
  }

  /** 지역 선언 {@code const x = …} → 값 추정을 기억한다. 구조 분해면 거짓. */
  private boolean local(int k) {
    JsToken n = t.at(k);
    if (n == null || !n.ident()) {
      return false;
    }
    int eq = k + 1;
    if (t.is(eq, ":")) {
      while (eq < to && !t.is(eq, "=") && !t.is(eq, ";")) {
        eq++;
      }
    }
    if (!t.is(eq, "=")) {
      return true;
    }
    int end = t.stmtEnd(eq + 1, to);
    if (t.is(eq + 1, "{")) {
      envObj.put(n.text(), new int[] {eq + 1, t.close(eq + 1)});
    }
    env.put(n.text(), eval(eq + 1, end));
    orm.local(n.text(), eq + 1, end);
    return true;
  }

  private void call(int k, List<String> segs, String target, int open, boolean isNew) {
    JsToken x = t.at(k);
    int close = t.close(open);
    List<int[]> args = t.split(open, close);
    List<Val> vals = new ArrayList<>();
    List<String> verbsOf = new ArrayList<>();
    for (int i = 0; i < Math.min(4, args.size()); i++) {
      argument(args.get(i), vals, verbsOf);
    }
    String last = segs.get(segs.size() - 1);
    String lp = loopAt(k);
    calls.add(new Call(target, x.line(), isNew ? "new" : "call", vals, lp, verbsOf));
    if (last.length() > 3 && last.startsWith("use") && Character.isUpperCase(last.charAt(3))) {
      hooks.merge(last, 1, Integer::sum);
    }
    http(new Site(target, last, segs.size(), args, vals, x.line(), lp));
    if (!vals.isEmpty() && JsUrls.looksLikeSql(vals.get(0).text())) {
      Val v = vals.get(0);
      boolean dynamic = v.text().contains("{}") || v.param() >= 0;
      sqls.add(new Sql(JsUrls.sqlText(v.text()), x.line(), dynamic, target, lp));
    }
    orm.call(segs, args, close, x.line(), lp, orms);
  }

  /** 인자 하나의 값과(객체면) 그 안의 method. {@code request({ url: BASE + "/x", method: "POST" })}. */
  private void argument(int[] a, List<Val> vals, List<String> verbsOf) {
    Val v = eval(a[0], a[1]);
    String verb = "";
    int[] o = t.is(a[0], "{") ? object(a) : null;
    if (o != null) {
      Val u = prop(o, "url");
      v = u != null ? u : v;
      verb = verbOf(prop(o, "method"));
    }
    vals.add(v);
    verbsOf.add(verb);
  }

  private static String verbOf(Val m) {
    return m != null && VERBS.contains(m.text().toLowerCase(Locale.ROOT))
        ? m.text().toUpperCase(Locale.ROOT)
        : "";
  }

  /** 태그 템플릿: {@code sql`SELECT …`} 은 바인드 SQL. */
  private void tagged(List<String> segs, JsToken tpl) {
    String last = segs.get(segs.size() - 1);
    if (!last.equalsIgnoreCase("sql")) {
      return;
    }
    String text = tpl.text().replaceAll("\\{[^{}]*\\}", ":p");
    if (JsUrls.looksLikeSql(text)) {
      sqls.add(new Sql(text.strip(), tpl.line(), false, String.join(".", segs), null));
    }
  }

  // ---- HTTP ----

  /** 호출 자리 하나: 대상·마지막 마디·마디 수·인자 구간·인자 값·줄·반복. */
  private record Site(
      String target,
      String last,
      int nsegs,
      List<int[]> args,
      List<Val> vals,
      int line,
      String lp) {}

  /** 찾은 URL 과 그것이 든 객체 인자. */
  private record Found(Val url, int[] obj) {}

  private void http(Site c) {
    Found f = found(c);
    if (f == null || f.url() == null) {
      return;
    }
    Val m = f.obj() == null ? null : prop(f.obj(), "method");
    int verbParam = m != null && m.param() >= 0 ? m.param() : -1;
    String verb = verbParam < 0 ? verbOf(m) : "";
    if (verb.isEmpty()) {
      verb = VERBS.contains(c.last()) ? c.last().toUpperCase(Locale.ROOT) : null;
    }
    addHttp(c, f.url(), verb, verbParam);
  }

  /** URL 이 인자에서 오면 감싼 함수(틀이 있으면 틀째), 아니면 정해진 URL. */
  private void addHttp(Site c, Val url, String verb, int verbParam) {
    if (url.param() >= 0) {
      String tpl = url.text().equals(JsUrls.SLOT) ? null : url.text();
      https.add(new Http(verb, tpl, c.line(), c.target(), url.param(), verbParam, c.lp()));
    } else if (JsUrls.path(JsUrls.blank(url.text())) != null) {
      // 다른 파일 상수({=API_BASE_URL}) 는 연결 단계에서 푼다
      String v = verb == null ? "GET" : verb;
      https.add(new Http(v, url.text(), c.line(), c.target(), -1, verbParam, c.lp()));
    }
  }

  private Found found(Site c) {
    if (FETCHERS.contains(c.target())
        || (c.nsegs() == 2 && c.target().startsWith("axios.") && !VERBS.contains(c.last()))) {
      return fetchUrl(c);
    }
    return c.nsegs() >= 2 && VERBS.contains(c.last()) ? verbUrl(c) : objectUrl(c);
  }

  /** {@code fetch(url, {method})}·{@code axios(url|{url})}. */
  private Found fetchUrl(Site c) {
    if (c.vals().isEmpty()) {
      return null;
    }
    int[] a0 = c.args().get(0);
    if (!c.vals().get(0).known() && c.vals().get(0).param() < 0) {
      int[] obj = object(a0);
      return new Found(obj == null ? null : prop(obj, "url"), obj);
    }
    int[] obj =
        t.is(a0[0], "{") ? object(a0) : c.args().size() > 1 ? object(c.args().get(1)) : null;
    return new Found(c.vals().get(0), obj);
  }

  /** {@code api.get(url)}·{@code client.post({url})}. */
  private Found verbUrl(Site c) {
    if (c.vals().isEmpty()) {
      return null;
    }
    Val url = c.vals().get(0);
    if (!url.known() && url.param() < 0) {
      int[] obj = object(c.args().get(0));
      return new Found(obj == null ? null : prop(obj, "url"), obj);
    }
    if (JsUrls.path(JsUrls.blank(url.text())) == null && url.param() < 0) {
      return null; // map.get('key') 같은 것
    }
    return new Found(url, null);
  }

  /** 아무 함수나 {@code { url: '/x', method }} 객체를 넘기면. */
  private Found objectUrl(Site c) {
    for (int[] a : c.args()) {
      int[] o = object(a);
      Val u = o == null ? null : prop(o, "url");
      if (u != null && (JsUrls.path(JsUrls.blank(u.text())) != null || u.param() >= 0)) {
        return new Found(u, o);
      }
    }
    return null;
  }

  /** 인자 구간이 객체 리터럴이면 그 구간, 이름이면 지역 객체 구간. */
  private int[] object(int[] a) {
    if (t.is(a[0], "{")) {
      return new int[] {a[0], t.close(a[0])};
    }
    JsToken x = t.at(a[0]);
    if (a[1] - a[0] == 1 && x != null && x.ident()) {
      return envObj.get(x.text());
    }
    return null;
  }

  /** 객체 리터럴 속성 값. 줄임 표기 {@code { url }} 은 그 이름의 값. */
  private Val prop(int[] o, String key) {
    for (int[] m : t.split(o[0], o[1])) {
      JsToken k = t.at(m[0]);
      if (k == null || !(k.ident() || k.kind() == Kind.STRING) || !k.text().equals(key)) {
        continue;
      }
      if (m[1] - m[0] == 1) {
        return name(key);
      }
      if (t.is(m[0] + 1, ":")) {
        return eval(m[0] + 2, m[1]);
      }
    }
    return null;
  }

  // ---- 값 추정 ----

  /** [a, b) 식의 문자열 값 추정. */
  Val eval(int a, int b) {
    while (a < b && t.is(a, "(") && t.close(a) == b - 1) {
      a++;
      b--;
    }
    if (a >= b) {
      return Val.UNKNOWN;
    }
    if (t.is(a, "await")) {
      a++;
    }
    Val alt = alternative(a, b);
    return alt != null ? alt : concat(a, b);
  }

  /** {@code c ? x : y}·{@code x ?? y}·{@code x || y}: 아는 쪽. 그런 식이 아니면 null. */
  private Val alternative(int a, int b) {
    int q = t.find(a, b, "?");
    int colon = q > a ? t.find(q + 1, b, ":") : -1;
    if (colon > 0) {
      return either(eval(q + 1, colon), colon + 1, b);
    }
    for (String alt : List.of("??", "||")) {
      int o = t.find(a, b, alt);
      if (o > a) {
        return either(eval(a, o), o + 1, b);
      }
    }
    return null;
  }

  private Val either(Val v, int a, int b) {
    return v.known() || v.param() >= 0 ? v : eval(a, b);
  }

  /** {@code a + b + …} 이어 붙이기. */
  private Val concat(int a, int b) {
    StringBuilder sb = new StringBuilder();
    int param = -1;
    for (int[] p : plusParts(a, b)) {
      Val v = piece(p[0], p[1]);
      param = param < 0 ? v.param() : param;
      sb.append(slotOf(v, param));
    }
    return urlVal(sb.toString(), param);
  }

  /** 조각 글자. 인자 자리는 첫 인자 것만 남긴다(틀은 인자 하나로 채운다). */
  private static String slotOf(Val v, int param) {
    return v.param() >= 0 && v.param() != param ? JsUrls.fill(v.text()) : v.text();
  }

  /**
   * 인자 자리가 든 글자의 값. {@code "/polls?page=" + page} 처럼 URL 이 글자로 정해졌으면 인자는 질의 값일 뿐이라 정해진 URL, 인자가 경로
   * 끝 조각이면({@code `${BASE}/api/${path}`}) 부르는 쪽이 채울 URL 틀(D-124).
   */
  private static Val urlVal(String text, int param) {
    if (param >= 0 && !JsUrls.tailSlot(text) && JsUrls.path(JsUrls.blank(text)) != null) {
      return new Val(JsUrls.fill(text), -1);
    }
    return new Val(text, param);
  }

  /** 맨 위 깊이 {@code +} 로 나눈 구간들. */
  private List<int[]> plusParts(int a, int b) {
    List<int[]> out = new ArrayList<>();
    int start = a;
    int d = 0;
    for (int k = a; k < b; k++) {
      JsToken x = t.at(k);
      if (JsToks.open(x)) {
        d++;
      } else if (JsToks.close(x)) {
        d--;
      } else if (d == 0 && x.is("+") && k > start) {
        out.add(new int[] {start, k});
        start = k + 1;
      }
    }
    out.add(new int[] {start, b});
    return out;
  }

  private Val piece(int s, int e) {
    if (s >= e) {
      return Val.UNKNOWN;
    }
    JsToken f = t.at(s);
    if (f.kind() == Kind.STRING && e - s == 1) {
      return new Val(f.text(), -1);
    }
    if (f.kind() == Kind.TEMPLATE) {
      return template(f.text());
    }
    return f.ident() ? identPiece(s, e, f) : Val.UNKNOWN;
  }

  private Val identPiece(int s, int e, JsToken f) {
    int j = s + 1;
    StringBuilder chain = new StringBuilder(f.text());
    while (j + 1 < e && (t.is(j, ".") || t.is(j, "?.")) && t.at(j + 1).ident()) {
      chain.append('.').append(t.at(j + 1).text());
      j += 2;
    }
    if (j == e || t.is(j, "${") && t.close(j) == e - 1) {
      return name(chain.toString());
    }
    if (f.text().equals("new") && j < e) {
      return piece(s + 1, e);
    }
    if (t.is(j, "(") && t.close(j) == e - 1) {
      return wrapped(chain.toString(), j, e);
    }
    return Val.UNKNOWN;
  }

  /**
   * {@code encodeURI("/x" + id)} 처럼 URL 을 감싼 호출: 첫 인자가 URL 이면 그것. 모듈의 URL 만드는 화살표 함수({@code
   * api('version')}, 상수 {@code api()} 틀)면 틀에 첫 인자를 채운다(D-124).
   */
  private Val wrapped(String callee, int open, int e) {
    List<int[]> args = t.split(open, e - 1);
    if (args.isEmpty()) {
      return Val.UNKNOWN;
    }
    Val v = eval(args.get(0)[0], args.get(0)[1]);
    String builder = consts.get(callee + "()");
    if (builder != null) {
      return urlVal(builder.replace(JsUrls.SLOT, v.text()), v.param());
    }
    return v.param() >= 0 || JsUrls.path(JsUrls.blank(v.text())) != null ? v : Val.UNKNOWN;
  }

  private static final Pattern SLOT = Pattern.compile("\\{([^{}]*)\\}");

  private Val template(String text) {
    Matcher m = SLOT.matcher(text);
    StringBuilder sb = new StringBuilder();
    int param = -1;
    while (m.find()) {
      String expr = m.group(1).strip();
      Val v = expr.matches("[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)*") ? name(expr) : Val.UNKNOWN;
      if (param < 0) {
        param = v.param();
      }
      m.appendReplacement(sb, Matcher.quoteReplacement(slotOf(v, param)));
    }
    m.appendTail(sb);
    return urlVal(sb.toString(), param);
  }

  private Val name(String n) {
    int dot = n.indexOf('.');
    int i = params.indexOf(dot < 0 ? n : n.substring(0, dot));
    if (i >= 0) {
      return new Val(JsUrls.SLOT, i);
    }
    Val v = env.get(n);
    if (v != null) {
      return v;
    }
    String c = consts.get(n);
    return c != null ? new Val(c, -1) : new Val("{=" + n + "}", -1);
  }

  // ---- 비밀값 ----

  /** 비밀다운 이름(apiKey·secret…)에 12자 넘는 글자·숫자 섞인 값. */
  private static boolean namedSecret(String name, String s) {
    return SECRET_NAME.matcher(name).matches()
        && s.length() >= 12
        && !s.contains(" ")
        && s.chars().anyMatch(Character::isDigit)
        && s.chars().anyMatch(Character::isLetter);
  }

  private void secret(int k, String name, JsToken nx) {
    if (nx == null || !(nx.is("=") || nx.is(":"))) {
      return;
    }
    JsToken v = t.at(k + 2);
    if (v == null || v.kind() != Kind.STRING) {
      return;
    }
    String s = v.text();
    if (namedSecret(name, s) || SECRET_VALUE.matcher(s).matches()) {
      String masked = s.length() <= 6 ? "***" : s.substring(0, 4) + "…(" + s.length() + "자)";
      secrets.add(new Secret(name, masked, v.line()));
    }
  }
}
