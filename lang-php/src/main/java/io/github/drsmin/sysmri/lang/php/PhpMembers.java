package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpLexer.Kind;
import io.github.drsmin.sysmri.lang.php.PhpLexer.Tok;
import io.github.drsmin.sysmri.lang.php.PhpModel.Attr;
import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import io.github.drsmin.sysmri.lang.php.PhpModel.Str;
import io.github.drsmin.sysmri.lang.php.PhpToks.Names;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 클래스 선언·몸체(속성·메서드·트레이트)와 함수 머리(인자·타입)를 읽는다(D-142). */
final class PhpMembers {

  private static final Set<String> MODIFIERS =
      Set.of("public", "protected", "private", "static", "abstract", "final", "readonly", "var");
  private static final Pattern DOC_VAR = Pattern.compile("@var\\s+([\\\\\\w|?\\[\\]]+)");
  private static final Pattern DOC_PARAM =
      Pattern.compile("@param\\s+([\\\\\\w|?\\[\\]]+)\\s+\\$(\\w+)");

  private final List<Tok> t;
  private final Names names;
  private final String path;
  private Cls cls;

  /**
   * 함수 하나를 읽은 결과.
   *
   * @param func 함수
   * @param end 다음 위치
   */
  record Method(Func func, int end) {}

  PhpMembers(List<Tok> t, Names names, String path) {
    this.t = t;
    this.names = names;
    this.path = path;
  }

  Cls cls() {
    return cls;
  }

  /** {@code class X extends Y implements Z { ... }} — 메서드는 funcs 에 더한다. 다음 위치를 돌려준다. */
  int parse(int k, int to, List<Attr> attrs, List<Func> funcs) {
    String kind = t.get(k).text().toLowerCase(Locale.ROOT);
    String fqn = names.resolve(t.get(k + 1).text());
    List<String> supers = new ArrayList<>();
    List<String> ifaces = new ArrayList<>();
    int j = header(k + 2, to, kind.equals("interface"), supers, ifaces);
    String parent = supers.isEmpty() ? null : supers.get(0);
    int close = j < to ? PhpToks.close(t, j) : to - 1;
    Body b = new Body(fqn);
    b.read(j + 1, Math.min(close, to), funcs);
    Map<String, String> props = new HashMap<>(b.props);
    for (Func f : funcs) {
      if (fqn.equals(f.cls())) {
        f.propTypes().forEach(props::putIfAbsent);
      }
    }
    cls = new Cls(fqn, kind, parent, ifaces, b.traits, attrs, t.get(k).line(), props, b.strProps);
    return close + 1;
  }

  /** extends·implements 를 읽고 여는 {@code {} 위치를 돌려준다. */
  private int header(int from, int to, boolean iface, List<String> supers, List<String> ifaces) {
    int j = from;
    while (j < to && !t.get(j).is("{")) {
      Tok x = t.get(j);
      if (x.word("extends") || x.word("implements")) {
        boolean ext = x.word("extends") && !iface;
        j = superNames(j + 1, to, ext && supers.isEmpty() ? supers : ifaces);
      } else {
        j++;
      }
    }
    return j;
  }

  private int superNames(int from, int to, List<String> first) {
    int j = from;
    List<String> into = first;
    while (j < to && (t.get(j).name() || t.get(j).is(","))) {
      if (t.get(j).name()) {
        into.add(names.resolve(t.get(j).text()));
      }
      j++;
    }
    return j;
  }

  /** 클래스 몸체 읽기. */
  private final class Body {
    private final String fqn;
    private final Map<String, String> props = new HashMap<>();
    private final Map<String, String> strProps = new HashMap<>();
    private final List<String> traits = new ArrayList<>();
    private final List<Attr> attrs = new ArrayList<>();
    private Tok doc;
    private String visibility = "public";
    private int typeFrom = -1;

    Body(String fqn) {
      this.fqn = fqn;
    }

    void read(int from, int to, List<Func> funcs) {
      int k = from;
      while (k < to) {
        k = member(k, to, funcs);
      }
    }

    private int member(int k, int to, List<Func> funcs) {
      Tok x = t.get(k);
      if (x.kind() == Kind.DOC) {
        doc = x;
        return k + 1;
      }
      if (x.is("#[")) {
        int c = PhpToks.close(t, k);
        attrs.addAll(PhpAttrs.attrs(t, k, c, names));
        return c + 1;
      }
      String w = x.name() ? x.text().toLowerCase(Locale.ROOT) : "";
      int kw = keyword(w, k, to, funcs);
      if (kw >= 0) {
        return kw;
      }
      if (x.kind() == Kind.VAR) {
        return reset(property(k, to));
      }
      if (typeFrom < 0 && (x.name() || x.is("?"))) {
        typeFrom = k;
      }
      return k + 1;
    }

    /** 키워드로 시작하는 멤버면 다음 위치, 아니면 -1. */
    private int keyword(String w, int k, int to, List<Func> funcs) {
      if (MODIFIERS.contains(w)) {
        if (Set.of("public", "protected", "private").contains(w)) {
          visibility = w;
        }
        return k + 1;
      }
      return switch (w) {
        case "use" -> uses(k, to);
        case "const", "case" -> reset(PhpToks.stmtEnd(t, k, to) + 1);
        case "function" -> function(k, to, funcs);
        default -> -1;
      };
    }

    private int function(int k, int to, List<Func> funcs) {
      int n = k + 1 < to && t.get(k + 1).is("&") ? k + 2 : k + 1;
      List<Attr> a = new ArrayList<>(attrs);
      if (doc != null) {
        a.addAll(PhpAttrs.doc(doc, names));
      }
      Method m = method(n, to, fqn, visibility, a, doc);
      funcs.add(m.func());
      m.func().params().forEach((p, type) -> promotedParam(m.func(), p, type));
      return reset(m.end());
    }

    private void promotedParam(Func f, String p, String type) {
      if (f.name().equals("__construct") && promoted.contains(p) && !type.isEmpty()) {
        props.put(p, type);
      }
    }

    private int reset(int next) {
      attrs.clear();
      doc = null;
      visibility = "public";
      typeFrom = -1;
      return next;
    }

    private int uses(int k, int to) {
      int end = PhpToks.stmtEnd(t, k + 1, to);
      int stop = end;
      for (int q = k + 1; q < end; q++) {
        if (t.get(q).is("{")) {
          stop = q;
          end = PhpToks.close(t, q);
          break;
        }
      }
      for (int q = k + 1; q < stop; q++) {
        if (t.get(q).name()) {
          traits.add(names.resolve(t.get(q).text()));
        }
      }
      return reset(end + 1);
    }

    /** {@code [type] $a [= v], $b;} */
    private int property(int k, int to) {
      int end = PhpToks.stmtEnd(t, k, to);
      String type = typeFrom >= 0 ? typeOf(typeFrom, k) : null;
      if (type == null && doc != null) {
        Matcher m = DOC_VAR.matcher(doc.text());
        type = m.find() ? firstClass(m.group(1)) : null;
      }
      for (int[] r : PhpToks.split(t, k, end)) {
        if (r[0] >= r[1] || t.get(r[0]).kind() != Kind.VAR) {
          continue;
        }
        String name = t.get(r[0]).text();
        if (type != null) {
          props.put(name, type);
        }
        defaultString(name, r);
      }
      return end + 1;
    }

    private void defaultString(String name, int[] r) {
      if (r[1] - r[0] >= 3 && t.get(r[0] + 1).is("=")) {
        Str v = PhpToks.value(t.subList(r[0] + 2, r[1]), Map.of());
        if (v != null && !v.dynamic()) {
          strProps.put(name, v.text());
        }
      }
    }
  }

  private final Set<String> promoted = new java.util.HashSet<>();

  /** {@code name(params) [: type] { body }} — name 위치 n. 몸체가 없으면({@code ;}) 빈 함수. */
  Method method(int n, int to, String clsFqn, String visibility, List<Attr> attrs, Tok doc) {
    String name = t.get(n).text();
    int open = n + 1;
    int close = PhpToks.close(t, open);
    Map<String, String> params = params(open, close, doc);
    int j = close + 1;
    while (j < to && !t.get(j).is("{") && !t.get(j).is(";")) {
      j++;
    }
    String returns = returns(close, j, clsFqn);
    PhpBody body = new PhpBody(t, names, path, clsFqn, params);
    int end = j;
    if (j < to && t.get(j).is("{")) {
      end = PhpToks.close(t, j);
      body.scan(j + 1, end, -1);
    }
    Func f =
        new Func(
            name,
            clsFqn,
            t.get(n).line(),
            attrs,
            params,
            body.types(),
            body.strs(),
            body.chains(),
            body.propTypes(),
            visibility,
            returns);
    return new Method(f, end + 1);
  }

  /** {@code ): Type} 반환 타입. self·static 은 그 클래스. */
  private String returns(int close, int j, String clsFqn) {
    if (close + 2 >= j || !t.get(close + 1).is(":")) {
      return null;
    }
    String type = typeOf(close + 2, j);
    if (type != null) {
      return type;
    }
    String raw = t.get(close + 2).text().toLowerCase(Locale.ROOT);
    return raw.equals("self") || raw.equals("static") ? clsFqn : null;
  }

  private Map<String, String> params(int open, int close, Tok doc) {
    Map<String, String> out = new LinkedHashMap<>();
    Map<String, String> docTypes = doc == null ? Map.of() : docParams(doc.text());
    for (int[] r : PhpToks.split(t, open + 1, close)) {
      int s = r[0];
      boolean promote = false;
      while (s < r[1] && (t.get(s).is("#[") || modifier(t.get(s)))) {
        promote |= !t.get(s).is("#[");
        s = t.get(s).is("#[") ? PhpToks.close(t, s) + 1 : s + 1;
      }
      param(s, r[1], docTypes, out, promote);
    }
    return out;
  }

  /** 수식어 뒤 {@code [Type] $name}. */
  private void param(
      int s, int end, Map<String, String> docTypes, Map<String, String> out, boolean promote) {
    int v = s;
    while (v < end && t.get(v).kind() != Kind.VAR) {
      v++;
    }
    if (v >= end) {
      return;
    }
    String name = t.get(v).text();
    String type = s < v ? typeOf(s, v) : null;
    out.put(name, type == null ? docTypes.getOrDefault(name, "") : type);
    if (promote) {
      promoted.add(name);
    }
  }

  private static boolean modifier(Tok x) {
    return x.name() && MODIFIERS.contains(x.text().toLowerCase(Locale.ROOT));
  }

  /** 문서 주석 {@code @param X $x} 로 타입 없는 인자를 채운다. */
  private Map<String, String> docParams(String doc) {
    Map<String, String> out = new HashMap<>();
    Matcher m = DOC_PARAM.matcher(doc);
    while (m.find()) {
      String type = firstClass(m.group(1));
      if (type != null) {
        out.put(m.group(2), type);
      }
    }
    return out;
  }

  /** 토큰 [from, to) 의 타입 표기({@code ?A}·{@code A|B}) → 첫 클래스 FQN. */
  private String typeOf(int from, int to) {
    StringBuilder sb = new StringBuilder();
    for (int k = from; k < to; k++) {
      Tok x = t.get(k);
      if (x.name() || x.is("|") || x.is("&") || x.is("?")) {
        sb.append(x.text());
      }
    }
    return firstClass(sb.toString());
  }

  private String firstClass(String union) {
    for (String p : union.split("[|&]")) {
      String q = p.strip();
      if (q.isEmpty() || q.endsWith("[]") || q.equals("&")) {
        continue;
      }
      String r = names.resolve(q);
      if (r != null && !r.equals("self") && !r.equals("parent")) {
        return r;
      }
    }
    return null;
  }
}
