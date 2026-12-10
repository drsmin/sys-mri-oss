package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpLexer.Kind;
import io.github.drsmin.sysmri.lang.php.PhpLexer.Tok;
import io.github.drsmin.sysmri.lang.php.PhpModel.Arg;
import io.github.drsmin.sysmri.lang.php.PhpModel.Chain;
import io.github.drsmin.sysmri.lang.php.PhpModel.RootKind;
import io.github.drsmin.sysmri.lang.php.PhpModel.Seg;
import io.github.drsmin.sysmri.lang.php.PhpModel.Str;
import io.github.drsmin.sysmri.lang.php.PhpToks.Names;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 함수 몸체(또는 파일 맨 위 코드) 한 구간 → 식({@link Chain})·지역 타입·문자열 변수(D-142). 이름 없는 함수 인자 안의 식은 그 함수를 받은 식을
 * {@code parent} 로 가리킨다 — {@code Route::prefix('x')->group(function () { Route::get(...); })} 의 접두를
 * 잇는 데 쓴다.
 */
final class PhpBody {

  /** 함수 호출처럼 보이지만 언어 구문인 낱말. */
  private static final Set<String> KEYWORDS =
      Set.of(
          "if",
          "elseif",
          "while",
          "for",
          "foreach",
          "switch",
          "catch",
          "function",
          "fn",
          "array",
          "list",
          "isset",
          "empty",
          "unset",
          "echo",
          "print",
          "return",
          "match",
          "declare",
          "exit",
          "die",
          "include",
          "include_once",
          "require",
          "require_once",
          "and",
          "or",
          "new",
          "clone",
          "use",
          "static",
          "yield",
          "throw",
          "instanceof",
          "as",
          "case",
          "default",
          "else");

  private static final Set<String> LOOPS = Set.of("for", "foreach", "while", "do");

  private final List<Tok> t;
  private final Names names;
  private final String path;
  private final String self;
  private final List<Chain> chains = new ArrayList<>();
  private final Map<String, String> types = new HashMap<>();
  private final Map<String, Str> strs = new HashMap<>();
  private final Map<String, String> propTypes = new HashMap<>();
  private final List<int[]> loops = new ArrayList<>();

  PhpBody(List<Tok> t, Names names, String path, String self, Map<String, String> params) {
    this.t = t;
    this.names = names;
    this.path = path;
    this.self = self;
    params.forEach(
        (k, v) -> {
          if (!v.isEmpty()) {
            types.put(k, v);
          }
        });
  }

  List<Chain> chains() {
    return chains;
  }

  Map<String, String> types() {
    return types;
  }

  Map<String, Str> strs() {
    return strs;
  }

  Map<String, String> propTypes() {
    return propTypes;
  }

  /** 구간 [from, to) 를 읽는다. */
  void scan(int from, int to, int parent) {
    int k = from;
    while (k < to) {
      k = step(k, to, parent);
    }
  }

  private int step(int k, int to, int parent) {
    Tok x = t.get(k);
    if (x.name() && LOOPS.contains(x.text().toLowerCase(Locale.ROOT))) {
      loop(k, to);
      return k + 1;
    }
    if (x.kind() == Kind.VAR && k + 1 < to) {
      Tok n = t.get(k + 1);
      if (n.is("=")) {
        return assign(k, to, parent);
      }
      if (n.is(".=")) {
        append(x.text(), k + 2, to);
        return k + 2;
      }
      if (x.text().equals("this") && promoted(k, to)) {
        return k + 1;
      }
    }
    if (x.kind() == Kind.DOC) {
      docVar(x.text());
      return k + 1;
    }
    int end = chain(k, to, parent, null);
    return end > k ? end : k + 1;
  }

  /** {@code $x = 식}: {@code new X}·문자열이면 기억하고, 식이면 식에 대입 이름을 붙인다. */
  private int assign(int k, int to, int parent) {
    String var = t.get(k).text();
    int rhs = k + 2;
    int end = PhpToks.stmtEnd(t, rhs, to);
    newType(var, rhs, to);
    Str v = rhs < end ? PhpToks.value(t.subList(rhs, end), strs) : null;
    if (v != null) {
      strs.put(var, v);
    } else {
      strs.remove(var);
    }
    if (rhs < to) {
      int before = chains.size();
      int after = chain(rhs, to, parent, var);
      if (after > rhs) {
        factory(var, before < chains.size() ? chains.get(before) : null);
        return after;
      }
    }
    return rhs;
  }

  /** {@code $x = new X} → x 는 X. */
  private void newType(String var, int rhs, int to) {
    if (rhs + 1 >= to || !t.get(rhs).word("new") || !t.get(rhs + 1).name()) {
      return;
    }
    String type = names.resolve(t.get(rhs + 1).text());
    if (type != null) {
      types.put(var, type.equals("self") && self != null ? self : type);
    }
  }

  /** 정적 생성·조회 식({@code X::find(1)}·{@code X::create([...])})을 담은 변수는 X 타입으로 본다. */
  private static final Set<String> FACTORIES =
      Set.of(
          "find",
          "findorfail",
          "first",
          "firstorfail",
          "create",
          "firstorcreate",
          "updateorcreate",
          "make",
          "findornew",
          "firstornew",
          "sole",
          "forcecreate",
          "getinstance",
          "instance");

  private void factory(String var, Chain c) {
    if (c == null
        || c.root() != RootKind.STATIC
        || c.segs().isEmpty()
        || c.text().equals("parent")) {
      return;
    }
    String last = c.segs().get(c.segs().size() - 1).name().toLowerCase(Locale.ROOT);
    if (FACTORIES.contains(last) && c.segs().get(c.segs().size() - 1).call()) {
      types.put(var, c.text());
    }
  }

  private void append(String var, int rhs, int to) {
    int end = PhpToks.stmtEnd(t, rhs, to);
    Str add = rhs < end ? PhpToks.value(t.subList(rhs, end), strs) : null;
    Str had = strs.get(var);
    if (had == null) {
      return;
    }
    boolean dyn = had.dynamic() || add == null || add.dynamic();
    strs.put(var, new Str(had.text() + (add == null ? " :p" : add.text()), dyn, had.line()));
  }

  /** {@code $this->x = $param;} → 속성 타입. */
  private boolean promoted(int k, int to) {
    if (k + 4 >= to
        || !t.get(k + 1).is("->")
        || !t.get(k + 2).name()
        || !t.get(k + 3).is("=")
        || t.get(k + 4).kind() != Kind.VAR) {
      return false;
    }
    String type = types.get(t.get(k + 4).text());
    if (type != null && k + 5 < to && t.get(k + 5).is(";")) {
      propTypes.put(t.get(k + 2).text(), type);
    }
    return false;
  }

  /** 몸체 안 {@code @var Type $x} 주석. */
  private void docVar(String doc) {
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile("@var\\s+([\\\\\\w|?]+)\\s+\\$(\\w+)").matcher(doc);
    while (m.find()) {
      String type = firstClass(m.group(1));
      if (type != null) {
        types.put(m.group(2), type);
      }
    }
  }

  /** {@code A|null}·{@code ?A} 의 첫 클래스 타입. */
  String firstClass(String union) {
    for (String p : union.split("[|&]")) {
      String r = names.resolve(p.strip().replace("[]", ""));
      if (r != null && !r.equals("self") && !r.equals("parent") && !p.endsWith("[]")) {
        return r;
      }
    }
    return null;
  }

  /** 반복문 머리 → 몸체 구간을 기억한다. */
  private void loop(int k, int to) {
    int body;
    if (t.get(k).word("do")) {
      body = k + 1;
    } else {
      if (k + 1 >= to || !t.get(k + 1).is("(")) {
        return;
      }
      body = PhpToks.close(t, k + 1) + 1;
    }
    if (body < to && t.get(body).is("{")) {
      loops.add(new int[] {body, PhpToks.close(t, body), t.get(k).line()});
    } else if (body < to) {
      loops.add(new int[] {body, PhpToks.stmtEnd(t, body, to), t.get(k).line()});
    }
  }

  private String loopAt(int k) {
    int[] best = null;
    for (int[] l : loops) {
      if (k >= l[0] && k <= l[1] && (best == null || l[0] > best[0])) {
        best = l;
      }
    }
    return best == null ? null : path + ":" + best[2];
  }

  // ---- 식 ----

  /** k 에서 식이 시작하면 읽고 끝 다음 위치를, 아니면 k 를 돌려준다. */
  private int chain(int k, int to, int parent, String assign) {
    Root r = afterMember(k) ? null : root(k, to);
    return r == null ? k : build(k, to, parent, assign, r);
  }

  /** 식 머리: 종류·이름·머리 다음 위치. */
  private record Root(RootKind kind, String text, int next) {}

  private boolean afterMember(int k) {
    if (k == 0) {
      return false;
    }
    Tok p = t.get(k - 1);
    return p.is("->") || p.is("?->") || p.is("::") || p.word("function");
  }

  private Root root(int k, int to) {
    Tok x = t.get(k);
    if (x.kind() == Kind.VAR) {
      return new Root(RootKind.VAR, x.text(), k + 1);
    }
    if (x.word("new") && k + 1 < to && t.get(k + 1).name()) {
      return new Root(RootKind.NEW, cls(t.get(k + 1).text()), k + 2);
    }
    if (!x.name() || KEYWORDS.contains(x.text().toLowerCase(Locale.ROOT)) || k + 1 >= to) {
      return null;
    }
    if (t.get(k + 1).is("::")) {
      return new Root(RootKind.STATIC, cls(x.text()), k + 1);
    }
    return t.get(k + 1).is("(") ? new Root(RootKind.FUNC, x.text(), k + 1) : null;
  }

  private String cls(String raw) {
    String r = names.resolve(raw);
    if (r == null) {
      return raw;
    }
    return r.equals("self") && self != null ? self : r;
  }

  private int build(int k, int to, int parent, String assign, Root root) {
    RootKind kind = root.kind();
    String text = root.text();
    int j = root.next();
    int id = chains.size();
    chains.add(null);
    List<Arg> rootArgs = List.of();
    if ((kind == RootKind.NEW || kind == RootKind.FUNC) && j < to && t.get(j).is("(")) {
      int c = PhpToks.close(t, j);
      rootArgs = args(j, c, id, parent);
      j = c + 1;
    }
    List<Seg> segs = new ArrayList<>();
    j = segs(j, to, id, parent, segs);
    if (kind == RootKind.VAR && segs.isEmpty()) {
      chains.remove(id);
      return k + 1;
    }
    chains.set(
        id, new Chain(id, parent, kind, text, rootArgs, segs, t.get(k).line(), assign, loopAt(k)));
    return j;
  }

  private int segs(int j, int to, int id, int parent, List<Seg> segs) {
    while (j + 1 < to) {
      Tok op = t.get(j);
      Tok nm = t.get(j + 1);
      boolean member = op.is("->") || op.is("?->") || op.is("::");
      if (member && (nm.name() || nm.kind() == Kind.VAR)) {
        int line = nm.line();
        j += 2;
        if (j < to && t.get(j).is("(")) {
          int c = PhpToks.close(t, j);
          segs.add(new Seg(nm.text(), true, args(j, c, id, parent), line));
          j = c + 1;
        } else {
          segs.add(new Seg(nm.text(), false, List.of(), line));
        }
      } else if (op.is("[") && !segs.isEmpty()) {
        int c = PhpToks.close(t, j);
        scan(j + 1, c, parent);
        j = c + 1;
      } else {
        break;
      }
    }
    return j;
  }

  /** 괄호 ( … ) 안 인자. 인자 안 식도 읽는다 — 이름 없는 함수면 이 식을 parent 로. */
  private List<Arg> args(int open, int close, int id, int parent) {
    List<Arg> out = new ArrayList<>();
    for (int[] r : PhpToks.split(t, open + 1, close)) {
      int s = r[0];
      String name = null;
      if (r[1] - s >= 2 && t.get(s).name() && t.get(s + 1).is(":")) {
        name = t.get(s).text();
        s += 2;
      }
      Arg a = arg(name, s, r[1]);
      out.add(a);
      scan(s, r[1], a.closure() ? id : parent);
    }
    return out;
  }

  Arg arg(String name, int from, int to) {
    List<String> classes = new ArrayList<>();
    for (int k = from; k + 2 < to; k++) {
      if (t.get(k).name() && t.get(k + 1).is("::") && t.get(k + 2).word("class")) {
        classes.add(cls(t.get(k).text()));
      }
    }
    return new Arg(name, t.subList(from, Math.max(from, to)), classes);
  }
}
