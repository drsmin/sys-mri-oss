package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Import;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 논리 줄 토큰에서 호출·인자·import·대입을 읽는 도우미(D-107). 상태가 없다. */
final class PyCalls {

  private static final Set<String> KEYWORDS =
      Set.of(
          "if",
          "elif",
          "else",
          "while",
          "for",
          "in",
          "not",
          "and",
          "or",
          "is",
          "return",
          "yield",
          "lambda",
          "assert",
          "del",
          "except",
          "with",
          "as",
          "raise",
          "import",
          "from",
          "class",
          "def",
          "global",
          "nonlocal",
          "pass",
          "await",
          "async",
          "None",
          "True",
          "False",
          "try",
          "finally",
          "break",
          "continue",
          "print",
          "exec");

  private PyCalls() {}

  /** {@code t[open]} 의 짝 괄호 위치. 없으면 마지막 토큰 다음({@code t.size()}). */
  static int close(List<Tok> t, int open) {
    int depth = 0;
    for (int i = open; i < t.size(); i++) {
      Tok k = t.get(i);
      if (k.kind() == Kind.OP && "([{".contains(k.text())) {
        depth++;
      } else if (k.kind() == Kind.OP && ")]}".contains(k.text()) && --depth == 0) {
        return i;
      }
    }
    return t.size();
  }

  /** {@code t(open, close)} 를 맨 바깥 쉼표로 가른 인자들. */
  static List<Arg> args(List<Tok> t, int open, int close) {
    List<Arg> out = new ArrayList<>();
    int depth = 0;
    int start = open + 1;
    int end = Math.min(close, t.size());
    for (int i = open + 1; i <= end; i++) {
      Tok k = i < end ? t.get(i) : null;
      if (k != null && k.kind() == Kind.OP && "([{".contains(k.text())) {
        depth++;
      } else if (k != null && k.kind() == Kind.OP && ")]}".contains(k.text())) {
        depth--;
      } else if (k == null || (depth == 0 && k.is(","))) {
        arg(t.subList(start, i), out);
        start = i + 1;
      }
    }
    return out;
  }

  private static void arg(List<Tok> part, List<Arg> out) {
    if (part.isEmpty()) {
      return;
    }
    if (part.size() > 2 && part.get(0).name() && part.get(1).is("=")) {
      out.add(new Arg(part.get(0).text(), part.subList(2, part.size())));
    } else {
      out.add(new Arg(null, part));
    }
  }

  /** {@code @a.b(...)} 의 {@code a.b(...)}(인자 없으면 빈 인자). */
  static Call decorator(List<Tok> t, int from, int line) {
    int j = chainEnd(t, from, t.size());
    String target = j < 0 ? "?" : PyFileParser.dotted(t, from, j);
    if (target == null) {
      target = "?";
    }
    List<Arg> args = List.of();
    if (j >= 0 && j < t.size() && t.get(j).is("(")) {
      args = args(t, j, close(t, j));
    }
    return new Call(target, line, null, args);
  }

  /** {@code t[from]} 에서 시작하는 {@code a.b.c} 다음 위치(이름이 아니면 -1). */
  static int chainEnd(List<Tok> t, int from, int to) {
    if (from >= to || !t.get(from).name()) {
      return -1;
    }
    int j = from + 1;
    while (j + 1 < to && t.get(j).is(".") && t.get(j + 1).name()) {
      j += 2;
    }
    return j;
  }

  /** {@code import a.b as c, d} · {@code from ..m import (x as y, z)}. */
  static void imports(List<Tok> t, int line, List<Import> out) {
    if (t.get(0).is("import")) {
      plainImports(t, line, out);
    } else {
      fromImports(t, line, out);
    }
  }

  private static void plainImports(List<Tok> t, int line, List<Import> out) {
    for (List<Tok> part : split(t.subList(1, t.size()))) {
      int end = chainEnd(part, 0, part.size());
      if (end < 0) {
        continue;
      }
      String module = PyFileParser.dotted(part, 0, end);
      String alias =
          end + 1 < part.size() && part.get(end).is("as") ? part.get(end + 1).text() : module;
      out.add(new Import(module, null, alias, line));
    }
  }

  private static void fromImports(List<Tok> t, int line, List<Import> out) {
    int imp = indexOf(t, "import");
    if (imp < 0) {
      return;
    }
    StringBuilder module = new StringBuilder();
    for (int i = 1; i < imp; i++) {
      module.append(t.get(i).text());
    }
    List<Tok> names = new ArrayList<>();
    for (Tok k : t.subList(imp + 1, t.size())) {
      if (!k.is("(") && !k.is(")")) {
        names.add(k);
      }
    }
    for (List<Tok> part : split(names)) {
      if (part.isEmpty() || !(part.get(0).name() || part.get(0).is("*"))) {
        continue;
      }
      String name = part.get(0).text();
      String alias = part.size() > 2 && part.get(1).is("as") ? part.get(2).text() : name;
      out.add(new Import(module.toString(), name, alias, line));
    }
  }

  private static List<List<Tok>> split(List<Tok> t) {
    List<List<Tok>> out = new ArrayList<>();
    int start = 0;
    for (int i = 0; i <= t.size(); i++) {
      if (i == t.size() || t.get(i).is(",")) {
        out.add(t.subList(start, i));
        start = i + 1;
      }
    }
    return out;
  }

  private static int indexOf(List<Tok> t, String s) {
    for (int i = 0; i < t.size(); i++) {
      if (t.get(i).is(s)) {
        return i;
      }
    }
    return -1;
  }

  /** {@code t[from, to)} 안의 호출 전부(안쪽 호출 포함, 원문 순). */
  static List<Call> calls(List<Tok> t, int from, int to, int line, String loop) {
    List<Call> out = new ArrayList<>();
    for (int i = from; i < to; i++) {
      Tok k = t.get(i);
      if (!callHead(t, from, i)) {
        continue;
      }
      boolean afterDot = i > from && t.get(i - 1).is(".");
      int j = afterDot ? i + 1 : chainEnd(t, i, to);
      int p = afterDot ? j : generic(t, j, to);
      if (p < to && t.get(p).is("(")) {
        String target = afterDot ? "?." + k.text() : PyFileParser.dotted(t, i, j);
        out.add(new Call(target, k.line(), loop, args(t, p, Math.min(close(t, p), to))));
      }
      i = Math.max(i, j - 1);
    }
    return out;
  }

  /** {@code t[i]} 가 호출 대상의 첫 이름일 수 있는가(키워드·정의 이름·이름 뒤 점이 아니다). */
  private static boolean callHead(List<Tok> t, int from, int i) {
    Tok k = t.get(i);
    if (!k.name() || KEYWORDS.contains(k.text())) {
      return false;
    }
    if (i == from) {
      return true;
    }
    Tok prev = t.get(i - 1);
    if (prev.is("def") || prev.is("class")) {
      return false;
    }
    return !prev.is(".") || (i - 2 >= from && (t.get(i - 2).is(")") || t.get(i - 2).is("]")));
  }

  /** 대입 문장이면 그 내용, 아니면 null. */
  static Assign assign(List<Tok> t, int line, String loop) {
    int eq = topLevel(t);
    if (eq < 1) {
      return annotationOnly(t, line);
    }
    int colon = indexOf(t.subList(0, eq), ":");
    String name = PyFileParser.dotted(t, 0, colon < 0 ? eq : colon);
    if (name == null) {
      return null;
    }
    String type = colon < 0 ? null : PyTypes.annotation(t, colon + 1, eq);
    List<Tok> rhs = t.subList(eq + 1, t.size());
    if (rhs.size() > 1 && rhs.get(0).is("await")) {
      rhs = rhs.subList(1, rhs.size()); // x = await f(...)
    }
    Call call = singleCall(rhs, loop);
    if (type == null) {
      type = call == null ? aliasType(rhs) : createdType(call);
    }
    PyStrings.Value v = PyStrings.value(rhs);
    List<Call> list = listCalls(rhs, loop);
    return new Assign(
        name,
        type,
        call,
        v == null ? null : v.text(),
        v != null && v.dynamic(),
        line,
        list,
        listNames(rhs));
  }

  /** {@code x = Cls(...)}·{@code Cls.from_x(...)}·{@code session.get(Model, id)} 이 만드는 타입. */
  private static String createdType(Call call) {
    if (Character.isUpperCase(call.last().charAt(0))) {
      return call.target();
    }
    if (PyBody.camel(call.receiver().isEmpty() ? "x" : call.receiver())) {
      return call.receiver(); // Cls.from_x(...)·Cls.model_validate(...) 같은 만드는 클래스 메서드
    }
    if (call.last().equals("get")
        && call.receiver().toLowerCase(java.util.Locale.ROOT).contains("session")) {
      Arg m0 = call.positional(0);
      String d = m0 == null ? null : m0.dotted();
      return d != null && PyBody.camel(d) ? d : null; // x = session.get(Model, id)
    }
    return null;
  }

  /** 타입 별칭 {@code X = Annotated[Model, Depends(...)]}. */
  private static String aliasType(List<Tok> rhs) {
    if (rhs.size() > 1 && rhs.get(0).name() && rhs.get(1).is("[")) {
      return PyTypes.annotation(rhs, 0, rhs.size());
    }
    return null;
  }

  private static Assign annotationOnly(List<Tok> t, int line) {
    if (t.size() < 3 || !t.get(0).name() || !t.get(1).is(":")) {
      return null;
    }
    String type = PyTypes.annotation(t, 2, t.size());
    return type == null
        ? null
        : new Assign(t.get(0).text(), type, null, null, false, line, List.of(), List.of());
  }

  /** 맨 바깥 {@code =}·{@code +=} 위치(없으면 -1). */
  private static int topLevel(List<Tok> t) {
    int depth = 0;
    for (int i = 0; i < t.size(); i++) {
      Tok k = t.get(i);
      if (k.kind() != Kind.OP) {
        continue;
      }
      if ("([{".contains(k.text())) {
        depth++;
      } else if (")]}".contains(k.text())) {
        depth--;
      } else if (depth == 0 && (k.is("=") || k.is("+="))) {
        return i;
      }
    }
    return -1;
  }

  private static Call singleCall(List<Tok> rhs, String loop) {
    int j = chainEnd(rhs, 0, rhs.size());
    int p = generic(rhs, j, rhs.size());
    if (j < 0 || p >= rhs.size() || !rhs.get(p).is("(") || close(rhs, p) != rhs.size() - 1) {
      return null;
    }
    return new Call(
        PyFileParser.dotted(rhs, 0, j), rhs.get(0).line(), loop, args(rhs, p, rhs.size() - 1));
  }

  /**
   * 제네릭 클래스 호출 {@code Agent[Ctx](...)}: 대문자 이름 뒤 {@code [...]} 바로 다음 {@code (} 위치. 아니면 {@code j}
   * 그대로.
   */
  static int generic(List<Tok> t, int j, int to) {
    if (j <= 0
        || j >= to
        || !t.get(j).is("[")
        || !Character.isUpperCase(t.get(j - 1).text().charAt(0))) {
      return j;
    }
    int k = close(t, j);
    return k + 1 < to && t.get(k + 1).is("(") ? k + 1 : j;
  }

  /** {@code [a, b.c]} 바로 안의 이름들(리스트·튜플이 아니거나 이름이 없으면 빈 목록). */
  static List<String> listNames(List<Tok> rhs) {
    if (rhs.isEmpty() || !(rhs.get(0).is("[") || rhs.get(0).is("("))) {
      return List.of();
    }
    int close = close(rhs, 0);
    if (close != rhs.size() - 1) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (Arg a : args(rhs, 0, close)) {
      String d = a.kw() == null ? a.dotted() : null;
      if (d != null) {
        out.add(d);
      }
    }
    return out;
  }

  /** {@code [a(...), b(...)]} 바로 안의 호출들. */
  private static List<Call> listCalls(List<Tok> rhs, String loop) {
    if (rhs.isEmpty() || !(rhs.get(0).is("[") || rhs.get(0).is("("))) {
      return List.of();
    }
    List<Call> out = new ArrayList<>();
    for (Arg a : args(rhs, 0, close(rhs, 0))) {
      Call c = singleCall(a.toks(), loop);
      if (c != null) {
        out.add(c);
      }
    }
    return out;
  }
}
