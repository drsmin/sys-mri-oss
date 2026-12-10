package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.js.JsModel.Body;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModel.ReExport;
import io.github.drsmin.sysmri.lang.js.JsModel.Val;
import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 소스 파일 하나 → {@link JsFile}(D-111). 맨 위 문장만 본다: import·export·require, 함수 선언, 함수를 담은 변수({@code
 * const X = () => …}·{@code memo(…)}), 클래스와 메서드, 메서드를 담은 객체 상수, 모듈 문자열 상수. 함수 안의 함수는 바깥 함수 본문으로 친다.
 */
final class JsFileParser extends JsDeclParser {

  /** 확장자(긴 것 먼저). */
  static final List<String> EXTS =
      List.of(".d.ts", ".tsx", ".jsx", ".mts", ".cts", ".mjs", ".cjs", ".ts", ".js");

  /** 코드 수준 근거로 모으는 낱말. */
  private static final Set<String> LEVEL_WORDS =
      Set.of(
          "createClass",
          "componentWillMount",
          "componentWillReceiveProps",
          "componentWillUpdate",
          "PropTypes",
          "getInitialProps",
          "getServerSideProps",
          "getStaticProps",
          "createRoot",
          "hydrateRoot",
          "useActionState",
          "useOptimistic",
          "useFormStatus",
          "useTransition",
          "useId");

  private JsFileParser(SourceFile file, List<JsToken> tokens) {
    super(file, tokens);
  }

  static JsFile parse(SourceFile file) {
    String name = file.path().toLowerCase(Locale.ROOT);
    boolean jsx = !(name.endsWith(".ts") || name.endsWith(".mts") || name.endsWith(".cts"));
    List<JsToken> tokens = JsLexer.lex(file.content(), jsx);
    return new JsFileParser(file, tokens).run();
  }

  /** 확장자 뗀 경로. */
  static String module(String path) {
    String lower = path.toLowerCase(Locale.ROOT);
    for (String e : EXTS) {
      if (lower.endsWith(e)) {
        return path.substring(0, path.length() - e.length());
      }
    }
    return path;
  }

  private JsFile run() {
    String directive = "";
    JsToken first = t.at(0);
    if (first != null
        && first.kind() == Kind.STRING
        && (first.text().equals("use client") || first.text().equals("use server"))) {
      directive = first.text();
    }
    consts();
    int i = 0;
    while (i < t.size()) {
      int next = statement(i);
      i = Math.max(next, i + 1);
    }
    for (String id : defaultIdents) {
      if (declared(id)) {
        exports.computeIfAbsent(id, k -> new ArrayList<>()).add("default");
        break;
      }
    }
    levelWords();
    JsServerScan server = serverRoutes();
    JsOrmScan orm = new JsOrmScan(t, imports).scan();
    Body module0 = moduleBody();
    int lines = (int) file.content().chars().filter(c -> c == '\n').count() + 1;
    return new JsFile(
        file.path(),
        module(file.path()),
        directive,
        imports,
        reexports,
        exports,
        funcs,
        classes,
        new JsRouteScan(t, file.path()).scan(),
        consts,
        module0,
        level,
        lines,
        server.routes,
        server.mounts,
        orm.defs,
        orm.refs,
        orm.props,
        new JsAgentScan(t, imports).scan());
  }

  /** Node 서버 라우트(D-112). 이름 없는 처리 함수는 함수로 만들고 모듈 수준 코드에서 뺀다. */
  private JsServerScan serverRoutes() {
    boolean serverFile =
        imports.stream().anyMatch(im -> JsServerScan.SERVER_LIBS.contains(im.source()));
    JsServerScan s = new JsServerScan(t, consts, serverFile).scan();
    for (JsServerScan.Inline in : s.inlines) {
      funcs.add(arrowFunc(new Decl(in.name(), null, in.line(), false, false), in.from(), in.to()));
      carve(in.from(), in.to());
    }
    return s;
  }

  /** 모듈 수준 코드 범위에서 [a, b) 를 뺀다. */
  private void carve(int a, int b) {
    List<int[]> out = new ArrayList<>();
    for (int[] r : moduleCode) {
      if (b <= r[0] || a >= r[1]) {
        out.add(r);
        continue;
      }
      if (r[0] < a) {
        out.add(new int[] {r[0], a});
      }
      if (b < r[1]) {
        out.add(new int[] {b, r[1]});
      }
    }
    moduleCode.clear();
    moduleCode.addAll(out);
  }

  private boolean declared(String name) {
    return funcs.stream().anyMatch(f -> f.cls() == null && f.name().equals(name))
        || classes.stream().anyMatch(c -> c.name().equals(name));
  }

  /** 모듈 수준 문자열 상수(먼저 모아 둬야 본문이 쓴다). */
  private void consts() {
    int d = 0;
    for (int k = 0; k < t.size(); k++) {
      JsToken x = t.at(k);
      if (JsToks.open(x)) {
        d++;
      } else if (JsToks.close(x)) {
        d--;
      } else if (d == 0 && (x.is("const") || x.is("let") || x.is("var"))) {
        constAt(k);
      }
    }
  }

  private final List<int[]> constStrings = new ArrayList<>();

  /** {@code const x = '문자열'} 이면 비밀값 검사용으로 둔다(D-112). */
  private void constString(int name, int eq, int end) {
    if (t.str(eq + 1) && end == eq + 2) {
      constStrings.add(new int[] {name, end});
    }
  }

  private void constAt(int k) {
    JsToken n = t.at(k + 1);
    int eq = k + 2;
    if (t.is(eq, ":")) {
      while (eq < t.size() && !t.is(eq, "=") && !t.is(eq, ";")) {
        eq++;
      }
    }
    if (n == null || !n.ident() || !t.is(eq, "=")) {
      return;
    }
    int end = t.stmtEnd(eq + 1, t.size());
    constString(k + 1, eq, end);
    urlBuilder(n.text(), eq + 1, end);
    Val v = constValue(eq + 1, end);
    if (v != null && v.known() && v.param() < 0 && !v.text().equals("{}")) {
      consts.put(n.text(), v.text());
    }
  }

  /**
   * {@code const api = (path: string) => `${BASE}/api/${path}`} — 인자 하나를 받아 URL 을 만드는 화살표 함수는 상수
   * {@code api()} 에 틀로 둔다. 본문이 {@code fetch(api(path))} 를 읽을 때 채운다(D-124).
   */
  private void urlBuilder(String name, int a, int end) {
    if (!t.is(a, "(") || t.at(a + 1) == null || !t.at(a + 1).ident()) {
      return;
    }
    int close = t.close(a);
    if (close < 0 || close + 2 >= end || !t.is(close + 1, "=>") || t.is(close + 2, "{")) {
      return;
    }
    for (int k = a + 1; k < close; k++) {
      if (t.is(k, ",")) {
        return;
      }
    }
    Val v = JsBody.evalWith(t, close + 2, end, List.of(t.at(a + 1).text()), consts);
    if (v.param() == 0 && v.text().contains(JsUrls.SLOT)) {
      consts.put(name + "()", v.text());
    }
  }

  private static final Set<String> CONST_OPS =
      Set.of("+", "(", ")", "?", ":", "??", "||", ".", "${", "}$");

  /** 문자열·템플릿·{@code +} 로만 된 값. */
  private Val constValue(int a, int b) {
    for (int k = a; k < b; k++) {
      JsToken x = t.at(k);
      if (!(x.literal() || x.ident() || CONST_OPS.contains(x.text()))) {
        return null;
      }
    }
    if (b - a == 1 && !t.at(a).literal()) {
      String c = consts.get(t.at(a).text());
      return c == null ? null : new Val(c, -1);
    }
    return JsBody.evalOnly(t, a, b, consts);
  }

  /** 맨 위 문장 하나. 다음 문장 자리를 돌려준다. */
  private int statement(int i) {
    JsToken x = t.at(i);
    if (x.is(";")) {
      return i + 1;
    }
    if (x.is("import") && !t.is(i + 1, "(") && !t.is(i + 1, ".")) {
      return importStmt(i);
    }
    if (x.is("export")) {
      return exportStmt(i);
    }
    if (x.ident() && x.text().startsWith("@")) {
      return t.is(i + 1, "(") ? t.close(i + 1) + 1 : i + 1; // 데코레이터
    }
    int decl = declaration(i, false, false);
    return decl > 0 ? decl : commonJs(x, i);
  }

  /** CommonJS 내보내기 또는 그 밖의 모듈 수준 코드. */
  private int commonJs(JsToken x, int i) {
    if (x.is("module") && t.is(i + 1, ".") && t.is(i + 2, "exports") && t.is(i + 3, "=")) {
      return cjsExports(i + 4);
    }
    if (x.is("exports") && t.is(i + 1, ".") && t.at(i + 2) != null && t.is(i + 3, "=")) {
      return exportsAssign(i);
    }
    int end = Math.max(t.stmtEnd(i, t.size()), i + 1);
    moduleCode.add(new int[] {i, end});
    requires(i, end);
    return end;
  }

  /** {@code exports.x = …}. */
  private int exportsAssign(int i) {
    String name = t.at(i + 2).text();
    int end = t.stmtEnd(i + 4, t.size());
    if (functionish(i + 4, end)) {
      funcs.add(arrowFunc(new Decl(name, null, t.at(i).line(), true, false), i + 4, end));
    }
    exports.computeIfAbsent(name, k -> new ArrayList<>()).add(name);
    return after(end);
  }

  /** {@code function}·{@code class}·{@code const}… 선언이면 다음 자리, 아니면 -1. */
  private int declaration(int i, boolean exported, boolean isDefault) {
    JsToken x = t.at(i);
    if (x == null) {
      return -1;
    }
    if (x.is("declare")) {
      return after(t.stmtEnd(i, t.size()));
    }
    int j = x.is("async") || x.is("abstract") ? i + 1 : i;
    if (t.is(j, "function")) {
      return function(j, exported, isDefault);
    }
    if (t.is(j, "class")) {
      return cls(j, exported, isDefault);
    }
    if (x.is("const") || x.is("let") || x.is("var")) {
      return t.is(i + 1, "enum") ? skipBlock(i + 2) : variable(i, exported);
    }
    return typeDecl(x, i);
  }

  private static final Set<String> TYPE_BLOCKS = Set.of("interface", "enum", "namespace", "module");

  /** 타입만 있는 선언(interface·enum·namespace·type)은 건너뛴다. 아니면 -1. */
  private int typeDecl(JsToken x, int i) {
    JsToken n = t.at(i + 1);
    if (n == null) {
      return -1;
    }
    if (TYPE_BLOCKS.contains(x.text()) && (n.ident() || n.kind() == Kind.STRING)) {
      return skipBlock(i + 1);
    }
    if (x.is("type") && n.ident() && (t.is(i + 2, "=") || t.is(i + 2, "<"))) {
      return after(t.stmtEnd(i + 2, t.size()));
    }
    return -1;
  }

  // ---- import·export ----

  private int importStmt(int i) {
    int end = t.stmtEnd(i, t.size());
    int line = t.at(i).line();
    int src = lastString(i + 1, end);
    if (src < 0) {
      return after(end);
    }
    String source = t.at(src).text();
    int k = i + 1;
    if (t.is(k, "type") && !t.is(k + 1, ",") && !t.is(k + 1, "from")) {
      k++;
    }
    int before = imports.size();
    while (k < src) {
      JsToken x = t.at(k);
      if (x.is("*") && t.is(k + 1, "as")) {
        imports.add(new Import(source, t.at(k + 2).text(), "*", line));
        k += 3;
      } else if (x.is("{")) {
        k = namedImports(k, source, line);
      } else if (x.ident() && !x.is("from")) {
        imports.add(new Import(source, x.text(), "default", line));
        k++;
      } else {
        k++;
      }
    }
    if (imports.size() == before) {
      imports.add(new Import(source, null, "*", line));
    }
    return after(end);
  }

  private int lastString(int a, int b) {
    for (int k = b - 1; k >= a; k--) {
      if (t.str(k)) {
        return k;
      }
    }
    return -1;
  }

  /** {@code { a, b as c, type T }}. 닫는 괄호 다음 자리. */
  private int namedImports(int k, String source, int line) {
    int c = t.close(k);
    for (int[] s : t.split(k, c)) {
      int a = s[0];
      if (t.is(a, "type") && s[1] - a > 1) {
        a++;
      }
      JsToken n = t.at(a);
      if (n != null && (n.ident() || n.kind() == Kind.STRING)) {
        String local = t.is(a + 1, "as") ? t.at(a + 2).text() : n.text();
        imports.add(new Import(source, local, n.text(), line));
      }
    }
    return c + 1;
  }

  private int exportStmt(int i) {
    int k = i + 1;
    if (t.is(k, "type") && t.is(k + 1, "{")) {
      k++;
    }
    if (t.is(k, "default")) {
      return exportDefault(k + 1);
    }
    if (t.is(k, "=")) {
      return after(t.stmtEnd(k, t.size()));
    }
    if (t.is(k, "*")) {
      int end = t.stmtEnd(k, t.size());
      String source = sourceIn(k, end);
      if (source != null) {
        String as = t.is(k + 1, "as") ? t.at(k + 2).text() : "*";
        reexports.add(new ReExport(source, "*", as));
      }
      return after(end);
    }
    if (t.is(k, "{")) {
      return namedExports(k);
    }
    int decl = declaration(k, true, false);
    return decl > 0 ? decl : after(t.stmtEnd(k, t.size()));
  }

  /** {@code export { a, b as c } [from 'x']}. */
  private int namedExports(int k) {
    int c = t.close(k);
    int end = t.stmtEnd(c + 1, t.size());
    String source = sourceIn(c + 1, end);
    for (int[] s : t.split(k, c)) {
      int a = s[0];
      if (t.is(a, "type") && s[1] - a > 1) {
        a++;
      }
      JsToken n = t.at(a);
      if (n == null || !n.ident()) {
        continue;
      }
      String as = t.is(a + 1, "as") ? t.at(a + 2).text() : n.text();
      if (source != null) {
        reexports.add(new ReExport(source, n.text(), as));
      } else {
        exports.computeIfAbsent(n.text(), x -> new ArrayList<>()).add(as);
      }
    }
    return after(Math.max(end, c));
  }

  private String sourceIn(int a, int b) {
    for (int k = a; k < b; k++) {
      if (t.is(k, "from") && t.str(k + 1)) {
        return t.at(k + 1).text();
      }
    }
    return null;
  }

  private int exportDefault(int k) {
    int decl = declaration(k, true, true);
    if (decl > 0) {
      return decl;
    }
    int end = t.stmtEnd(k, t.size());
    JsToken x = t.at(k);
    if (x != null && x.ident() && end - k == 1) {
      defaultIdents.add(0, x.text());
      return after(end);
    }
    if (functionish(k, end)) {
      funcs.add(arrowFunc(new Decl("default", null, x == null ? 1 : x.line(), true, true), k, end));
      return after(end);
    }
    // memo(X)·connect(a)(X)·withRouter(X): 안의 이름 중 이 파일에 선언된 것
    for (int j = end - 1; j >= k; j--) {
      JsToken n = t.at(j);
      if (n.ident() && !JsBody.KEYWORDS.contains(n.text())) {
        defaultIdents.add(n.text());
      }
    }
    moduleCode.add(new int[] {k, end});
    return after(end);
  }

  /** {@code module.exports = X | { a, b } | function …}. */
  private int cjsExports(int k) {
    int end = t.stmtEnd(k, t.size());
    JsToken x = t.at(k);
    if (x != null && x.ident() && end - k == 1) {
      defaultIdents.add(0, x.text());
    } else if (t.is(k, "{")) {
      for (int[] s : t.split(k, t.close(k))) {
        JsToken n = t.at(s[0]);
        if (n != null && n.ident()) {
          String as = n.text();
          String local = t.is(s[0] + 1, ":") && t.at(s[0] + 2) != null ? t.at(s[0] + 2).text() : as;
          exports.computeIfAbsent(local, z -> new ArrayList<>()).add(as);
        }
      }
    } else if (functionish(k, end)) {
      funcs.add(arrowFunc(new Decl("default", null, x.line(), true, true), k, end));
    }
    return after(end);
  }

  /** 문장 안의 {@code require('x')}·{@code import('x')}. */
  private void requires(int a, int b) {
    for (int k = a; k < b; k++) {
      if ((t.is(k, "require") || t.is(k, "import"))
          && t.is(k + 1, "(")
          && t.at(k + 2) != null
          && t.at(k + 2).kind() == Kind.STRING) {
        imports.add(new Import(t.at(k + 2).text(), null, "*", t.at(k).line()));
      }
    }
  }

  // ---- 선언 ----

  private int variable(int i, boolean exported) {
    int k = i + 1;
    int end = t.stmtEnd(k, t.size());
    JsToken n = t.at(k);
    if (n == null || !n.ident()) {
      moduleCode.add(new int[] {i, end});
      requires(i, end);
      destructuredRequire(k, end);
      return after(end);
    }
    int eq = t.is(k + 1, ":") ? typedEq(k + 1, end) : k + 1;
    String name = n.text();
    if (exported) {
      exports.computeIfAbsent(name, z -> new ArrayList<>()).add(name);
    }
    if (t.is(eq, "=")) {
      value(name, n.line(), eq + 1, end, exported);
    }
    return after(end);
  }

  private static final Set<String> TYPE_OPEN = Set.of("<", "{", "(", "[");
  private static final Set<String> TYPE_CLOSE = Set.of(">", "}", ")", "]");

  /** {@code : 타입 =} 의 {@code =} 자리. */
  private int typedEq(int eq, int end) {
    int d = 0;
    while (eq < end) {
      JsToken x = t.at(eq);
      if (d == 0 && x.is("=")) {
        return eq;
      }
      if (x.kind() == Kind.PUNCT && TYPE_OPEN.contains(x.text())) {
        d++;
      } else if (x.kind() == Kind.PUNCT && TYPE_CLOSE.contains(x.text())) {
        d--;
      }
      eq++;
    }
    return eq;
  }

  /** 변수 값 [a, end). */
  private void value(String name, int line, int a, int end, boolean exported) {
    if (lazyImport(name, a, end)) {
      moduleCode.add(new int[] {a, end});
    } else if (t.callWithString(a, "require")) {
      imports.add(new Import(t.at(a + 2).text(), name, "cjs", line));
    } else if (t.is(a, "{") && t.close(a) == end - 1 && objectMethods(name, a, line, exported)) {
      return;
    } else if (t.is(a, "class") || t.is(a, "abstract") && t.is(a + 1, "class")) {
      cls(t.is(a, "class") ? a : a + 1, exported, false, name);
    } else if (functionish(a, end)) {
      funcs.add(arrowFunc(new Decl(name, null, line, exported, false), a, end));
    } else {
      moduleCode.add(new int[] {a, end});
      requires(a, end);
    }
  }

  /** {@code const {a, b} = require('./x')}. */
  private void destructuredRequire(int k, int end) {
    if (!t.is(k, "{")) {
      return;
    }
    int c = t.close(k);
    if (t.is(c + 1, "=") && t.callWithString(c + 2, "require")) {
      String source = t.at(c + 4).text();
      for (int[] s : t.split(k, c)) {
        JsToken n = t.at(s[0]);
        if (n != null && n.ident()) {
          String local =
              t.is(s[0] + 1, ":") && t.at(s[0] + 2) != null ? t.at(s[0] + 2).text() : n.text();
          imports.add(new Import(source, local, n.text(), n.line()));
        }
      }
    }
  }

  /** {@code const X = lazy(() => import('./X'))}·{@code dynamic(() => import(...))}. */
  private boolean lazyImport(String name, int a, int b) {
    for (int k = a; k < b; k++) {
      if (t.callWithString(k, "import")) {
        if (lazyWrapper(a, k)) {
          imports.add(new Import(t.at(k + 2).text(), name, "default", t.at(k).line()));
          return true;
        }
      }
    }
    return false;
  }

  private static final Set<String> LAZY =
      Set.of("lazy", "dynamic", "loadable", "defineAsyncComponent", "lazyWithPreload");

  private boolean lazyWrapper(int a, int b) {
    for (int j = a; j < b; j++) {
      if (t.at(j).ident() && LAZY.contains(t.at(j).text())) {
        return true;
      }
    }
    return false;
  }

  // ---- 모듈 수준 ----

  private Body moduleBody() {
    List<JsModel.Call> calls = new ArrayList<>();
    List<JsModel.Http> https = new ArrayList<>();
    List<JsModel.Sql> sqls = new ArrayList<>();
    List<JsModel.Orm> orms = new ArrayList<>();
    List<JsModel.Secret> secrets = new ArrayList<>();
    int jsx = 0;
    for (int[] r : moduleCode) {
      Body b = JsBody.read(t, r[0], r[1], List.of(), consts);
      calls.addAll(b.calls());
      https.addAll(b.https());
      sqls.addAll(b.sqls());
      orms.addAll(b.orms());
      secrets.addAll(b.secrets());
      jsx += b.jsx();
    }
    for (int[] r : constStrings) {
      secrets.addAll(JsBody.read(t, r[0], r[1], List.of(), consts).secrets());
    }
    return new Body(calls, https, sqls, orms, Map.of(), jsx, false, Set.of(), secrets);
  }

  private void levelWords() {
    for (int k = 0; k < t.size(); k++) {
      JsToken x = t.at(k);
      if (!x.ident()) {
        continue;
      }
      if (LEVEL_WORDS.contains(x.text())) {
        level.putIfAbsent(x.text(), x.line());
      } else if (x.is("render") && t.is(k - 1, ".") && t.is(k - 2, "ReactDOM")) {
        level.putIfAbsent("ReactDOM.render", x.line());
      } else if (x.is("extends") && classComponent(k + 1)) {
        level.putIfAbsent("class-component", x.line());
      }
    }
    for (Import im : imports) {
      if (ROUTER_IMPORTS.contains(im.source())) {
        level.putIfAbsent("import:" + im.source(), im.line());
      }
    }
  }

  private static final Set<String> ROUTER_IMPORTS =
      Set.of("next/router", "next/navigation", "react-router", "react-router-dom");

  /** {@code Component}·{@code PureComponent}·{@code React.Component}. */
  private boolean classComponent(int k) {
    int j = t.is(k, "React") && t.is(k + 1, ".") ? k + 2 : k;
    return t.is(j, "Component") || t.is(j, "PureComponent");
  }
}
