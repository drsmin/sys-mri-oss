package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.js.JsModel.Body;
import io.github.drsmin.sysmri.lang.js.JsModel.Cls;
import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModel.ReExport;
import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@link JsFileParser} 의 바탕(D-111): 읽은 결과를 모으는 자리와 함수·클래스·메서드 객체 선언 읽기. 맨 위 문장 가르기(import·export·
 * 변수)는 {@link JsFileParser} 가 한다.
 */
abstract class JsDeclParser {

  static final Set<String> MODIFIERS =
      Set.of(
          "public",
          "private",
          "protected",
          "static",
          "async",
          "readonly",
          "abstract",
          "override",
          "declare",
          "get",
          "set",
          "accessor",
          "*");

  final SourceFile file;
  final JsToks t;
  final List<Import> imports = new ArrayList<>();
  final List<ReExport> reexports = new ArrayList<>();
  final Map<String, List<String>> exports = new LinkedHashMap<>();
  final List<Func> funcs = new ArrayList<>();
  final List<Cls> classes = new ArrayList<>();
  final Map<String, String> consts = new HashMap<>();
  final List<int[]> moduleCode = new ArrayList<>();
  final Map<String, Integer> level = new LinkedHashMap<>();
  final List<String> defaultIdents = new ArrayList<>();

  JsDeclParser(SourceFile file, List<JsToken> tokens) {
    this.file = file;
    this.t = new JsToks(tokens);
  }

  /** 문장 끝 자리 다음: {@code ;} 면 넘기고, 줄바꿈으로 끝났으면 그 자리(다음 문장 머리)부터. */
  final int after(int end) {
    return t.is(end, ";") ? end + 1 : end;
  }

  final int skipBlock(int i) {
    for (int k = i; k < t.size(); k++) {
      if (t.is(k, "{")) {
        return t.close(k) + 1;
      }
      if (t.is(k, ";")) {
        return k + 1;
      }
    }
    return t.size();
  }

  final int function(int i, boolean exported, boolean isDefault) {
    int k = i + 1;
    if (t.is(k, "*")) {
      k++;
    }
    String name = "default";
    if (t.at(k) != null && t.at(k).ident() && !t.is(k, "(")) {
      name = t.at(k).text();
      k++;
    }
    k = t.skipAngles(k);
    if (!t.is(k, "(")) {
      return after(t.stmtEnd(i, t.size()));
    }
    int pc = t.close(k);
    List<String> params = params(k, pc);
    int body = bodyStart(pc + 1);
    if (body < 0) {
      return pc + 1; // 오버로드 선언
    }
    int bc = t.close(body);
    funcs.add(
        func(new Decl(name, null, t.at(i).line(), exported, isDefault), params, body, bc + 1));
    exportName(name, exported, isDefault);
    return bc + 1;
  }

  /** 반환 타입을 건너뛰고 본문 {@code {} 자리. 본문이 없으면 -1. */
  final int bodyStart(int k) {
    if (t.is(k, "{")) {
      return k;
    }
    if (!t.is(k, ":")) {
      return -1;
    }
    int d = 0;
    for (int j = k + 1; j < t.size(); j++) {
      JsToken x = t.at(j);
      if (x.is("{")) {
        if (d <= 0 && !TYPE_BEFORE_BRACE.contains(t.at(j - 1).text())) {
          return j;
        }
        j = t.close(j);
      } else if (typeEnd(x, d)) {
        return -1;
      } else {
        d = depth(x, d);
      }
    }
    return -1;
  }

  /** 반환 타입 안에서 {@code {} 앞에 오면 객체 타입이다. */
  private static final Set<String> TYPE_BEFORE_BRACE = Set.of(":", "|", "&", "<", ",");

  private static final Set<String> STATEMENT_WORDS =
      Set.of("function", "export", "const", "let", "import");

  private static boolean typeEnd(JsToken x, int d) {
    return x.is(";") || x.nl() && d <= 0 && x.ident() && STATEMENT_WORDS.contains(x.text());
  }

  private static int depth(JsToken x, int d) {
    if (x.kind() != Kind.PUNCT) {
      return d;
    }
    return switch (x.text()) {
      case "<", "(", "[" -> d + 1;
      case ">", ")", "]" -> d - 1;
      case ">>" -> d - 2;
      case "=>" -> Math.max(d, 0);
      default -> d;
    };
  }

  /** 선언 머리: 이름·소속·줄·내보냄. */
  record Decl(String name, String cls, int line, boolean exported, boolean isDefault) {}

  final Func func(Decl d, List<String> params, int from, int to) {
    Body b = JsBody.read(t, from, to, params, consts);
    int last =
        to - 1 < t.size() && to - 1 >= 0 ? t.at(Math.min(to, t.size()) - 1).line() : d.line();
    return new Func(
        d.name(),
        d.cls(),
        d.line(),
        d.exported(),
        d.isDefault(),
        params,
        b,
        Math.max(1, last - d.line() + 1));
  }

  /** 인자 이름. */
  final List<String> params(int open, int close) {
    List<String> out = new ArrayList<>();
    for (int[] s : t.split(open, close)) {
      int a = s[0];
      while (a < s[1] && (paramModifier(t.at(a)))) {
        a++;
      }
      if (t.is(a, "...")) {
        a++;
      }
      JsToken n = t.at(a);
      if (n != null && n.ident() && !n.is("this")) {
        out.add(n.text());
      } else if (n != null && !n.is("this")) {
        out.add("?");
      }
    }
    return out;
  }

  private static boolean paramModifier(JsToken x) {
    return x.ident() && MODIFIERS.contains(x.text()) || x.text().startsWith("@");
  }

  /** [a, b) 가 함수 값인가(화살표·function·JSX 를 담는다). */
  final boolean functionish(int a, int b) {
    for (int k = a; k < b; k++) {
      JsToken x = t.at(k);
      if (x.is("=>") || x.is("function") || x.kind() == Kind.JSX_OPEN) {
        return true;
      }
    }
    return false;
  }

  /** 변수에 담긴 함수: 인자는 첫 화살표 앞 괄호(또는 낱말 하나). */
  final Func arrowFunc(Decl d, int a, int b) {
    List<String> params = List.of();
    for (int k = a; k < b; k++) {
      if (t.is(k, "=>")) {
        params = k > a ? arrowParams(a, k) : List.of();
        break;
      }
      if (t.is(k, "function")) {
        int o = t.find(k + 1, b, "(");
        params = o >= 0 ? params(o, t.close(o)) : List.of();
        break;
      }
    }
    return func(d, params, a, b);
  }

  private List<String> arrowParams(int a, int arrow) {
    int p = arrow - 1;
    if (t.is(p, ")")) {
      int d = 0;
      for (int k = p; k >= a; k--) {
        if (t.is(k, ")")) {
          d++;
        } else if (t.is(k, "(") && --d == 0) {
          return params(k, p);
        }
      }
      return List.of();
    }
    if (t.at(p).ident()) {
      return List.of(t.at(p).text());
    }
    // (a): T => … 의 반환 타입: 앞으로 가며 괄호를 찾는다
    int o = t.find(a, arrow, "(");
    return o >= 0 ? params(o, t.close(o)) : List.of();
  }

  /** 메서드를 담은 객체 상수. 메서드가 하나라도 있으면 참. */
  final boolean objectMethods(String name, int open, int line, boolean exported) {
    int close = t.close(open);
    List<Func> found = new ArrayList<>();
    for (int[] s : t.split(open, close)) {
      int a = s[0];
      if (t.is(a, "async")) {
        a++;
      }
      JsToken k = t.at(a);
      if (k == null || !(k.ident() || k.kind() == Kind.STRING)) {
        continue;
      }
      if (t.is(a + 1, "(")) {
        int pc = t.close(a + 1);
        int body = bodyStart(pc + 1);
        if (body > 0) {
          found.add(
              func(
                  new Decl(k.text(), name, k.line(), exported, false),
                  params(a + 1, pc),
                  body,
                  t.close(body) + 1));
        }
      } else if (t.is(a + 1, ":") && functionish(a + 2, s[1])) {
        found.add(arrowFunc(new Decl(k.text(), name, k.line(), exported, false), a + 2, s[1]));
      }
    }
    if (found.isEmpty()) {
      return false;
    }
    classes.add(new Cls(name, line, exported, false, null, true));
    funcs.addAll(found);
    return true;
  }

  final int cls(int i, boolean exported, boolean isDefault) {
    return cls(i, exported, isDefault, null);
  }

  final int cls(int i, boolean exported, boolean isDefault, String alias) {
    int k = i + 1;
    String name = alias;
    if (className(k)) {
      name = name == null ? t.at(k).text() : name;
      k++;
    }
    name = name == null ? "default" : name;
    k = t.skipAngles(k);
    String base = null;
    while (k < t.size() && !t.is(k, "{")) {
      if (t.is(k, "extends") && t.at(k + 1) != null && t.at(k + 1).ident()) {
        base = dotted(k + 1);
      }
      k++;
    }
    if (k >= t.size()) {
      return k;
    }
    int close = t.close(k);
    classes.add(new Cls(name, t.at(i).line(), exported, isDefault, base, false));
    exportName(name, exported, isDefault);
    members(name, k, close, exported);
    return close + 1;
  }

  private boolean className(int k) {
    return t.at(k) != null && t.at(k).ident() && !t.is(k, "extends") && !t.is(k, "implements");
  }

  private void exportName(String name, boolean exported, boolean isDefault) {
    if (exported && !isDefault) {
      exports.computeIfAbsent(name, z -> new ArrayList<>()).add(name);
    }
    if (isDefault && !name.equals("default")) {
      exports.computeIfAbsent(name, z -> new ArrayList<>()).add("default");
    }
  }

  /** {@code a.b.c} 이름. */
  private String dotted(int k) {
    StringBuilder sb = new StringBuilder(t.at(k).text());
    int j = k + 1;
    while (t.is(j, ".") && t.at(j + 1) != null) {
      sb.append('.').append(t.at(j + 1).text());
      j += 2;
    }
    return sb.toString();
  }

  /** 클래스 본문의 메서드·화살표 속성. */
  final void members(String cls, int open, int close, boolean exported) {
    int k = open + 1;
    while (k < close) {
      JsToken x = t.at(k);
      if (x.is(";") || x.is(",")) {
        k++;
      } else if (x.ident() && x.text().startsWith("@")) {
        k = t.is(k + 1, "(") ? t.close(k + 1) + 1 : k + 1;
      } else {
        int next = member(cls, k, close, exported);
        if (next < 0) {
          return;
        }
        k = next;
      }
    }
  }

  /** 멤버 하나를 읽고 다음 자리(-1 이면 끝). */
  private int member(String cls, int k, int close, boolean exported) {
    int a = k;
    while (a < close && modifier(a)) {
      a++;
    }
    if (t.is(a, "*")) {
      a++;
    }
    JsToken n = t.at(a);
    if (n == null) {
      return -1;
    }
    int nameEnd = nameEnd(a, n);
    int p = t.skipAngles(nameEnd);
    Decl d = new Decl(n.is("[") ? "computed" : n.text(), cls, n.line(), exported, false);
    if (t.is(p, "(")) {
      int pc = t.close(p);
      int body = bodyStart(pc + 1);
      if (body < 0) {
        return pc + 1;
      }
      int bc = t.close(body);
      funcs.add(func(d, params(p, pc), body, bc + 1));
      return bc + 1;
    }
    int end = t.stmtEnd(nameEnd, close);
    int eq = t.find(nameEnd, end, "=");
    if (eq > 0 && functionish(eq + 1, end)) {
      funcs.add(arrowFunc(d, eq + 1, end));
    }
    return Math.max(end, k + 1);
  }

  /** 멤버 이름 다음 자리({@code [계산]}·{@code ?}·{@code !} 포함). */
  private int nameEnd(int a, JsToken n) {
    int e = n.is("[") ? t.close(a) + 1 : a + 1;
    return t.is(e, "?") || t.is(e, "!") ? e + 1 : e;
  }

  /** 멤버 앞 꾸밈말({@code static}·{@code async}·{@code private}…). 그 이름의 멤버 자체는 아니다. */
  private boolean modifier(int a) {
    return t.at(a).ident()
        && MODIFIERS.contains(t.at(a).text())
        && !(t.is(a + 1, "(") || t.is(a + 1, "=") || t.is(a + 1, ":") || t.is(a + 1, ";"));
  }
}
