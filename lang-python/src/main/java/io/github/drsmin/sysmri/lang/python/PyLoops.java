package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 목록과 반복문으로 부른 호출을 펼친다(D-126).
 *
 * <p>{@code names = ["a", "b"]} · {@code for name, fn in zip(names, [fa, fb]): g.add_node(name,
 * fn)} · {@code for a, b in itertools.pairwise(names): g.add_edge(a, b)} · {@code g.add_edge(START,
 * names[0])} 처럼 그래프를 목록으로 등록하면 인자가 변수라 노드 이름을 모른다. 같은 파일의 리스트·튜플 리터럴을 따라가 반복마다 인자를 바꿔 끼운 호출로 돌려준다.
 * 모르는 꼴이면 원래 호출 하나.
 */
final class PyLoops {

  private PyLoops() {}

  /** 호출 {@code c} 를 반복·목록 첨자를 풀어 펼친다. */
  static List<Call> expand(PyFile f, Call c) {
    if (f == null || f.heads().isEmpty()) {
      return List.of(c);
    }
    List<Map<String, List<Tok>>> rounds = rounds(f, c);
    if (rounds.isEmpty()) {
      rounds = List.of(Map.of());
    }
    List<Call> out = new ArrayList<>();
    for (Map<String, List<Tok>> r : rounds) {
      Call x = substitute(f, c, r);
      out.add(x == null ? c : x);
    }
    return out;
  }

  /** 반복 한 번마다 변수 → 값 토큰. 반복 밖이거나 풀 수 없으면 빈 목록. */
  private static List<Map<String, List<Tok>>> rounds(PyFile f, Call c) {
    List<Tok> h = loopHead(f, c);
    int in = h == null ? -1 : inAt(h);
    if (in < 0) {
      return List.of();
    }
    List<String> vars = vars(h.subList(h.get(0).is("async") ? 2 : 1, in));
    if (vars.isEmpty()) {
      return List.of();
    }
    int line = h.get(0).line();
    List<Map<String, List<Tok>>> out = new ArrayList<>();
    for (List<List<Tok>> row : table(f, h.subList(in + 1, h.size() - 1), line, vars.size())) {
      if (row.size() != vars.size()) {
        return List.of();
      }
      Map<String, List<Tok>> m = new TreeMap<>();
      for (int i = 0; i < vars.size(); i++) {
        m.put(vars.get(i), row.get(i));
      }
      out.add(m);
    }
    return out;
  }

  /** 호출이 든 {@code for} 머리 토큰(없으면 null). */
  private static List<Tok> loopHead(PyFile f, Call c) {
    if (c.loop() == null) {
      return null;
    }
    try {
      List<Tok> h =
          f.heads().get(Integer.parseInt(c.loop().substring(c.loop().lastIndexOf(':') + 1)));
      return h != null && h.get(h.size() - 1).is(":") ? h : null;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** 괄호 밖 {@code in} 자리(없으면 -1). */
  private static int inAt(List<Tok> h) {
    int depth = 0;
    for (int i = 1; i < h.size(); i++) {
      Tok t = h.get(i);
      depth += open(t) ? 1 : close(t) ? -1 : 0;
      if (depth == 0 && t.is("in")) {
        return i;
      }
    }
    return -1;
  }

  /** {@code a, b} · {@code (a, b)} 의 이름들. 다른 꼴이면 빈 목록. */
  private static List<String> vars(List<Tok> t) {
    List<String> vars = new ArrayList<>();
    for (Tok k : t) {
      if (k.name()) {
        vars.add(k.text());
      } else if (!k.is(",") && !k.is("(") && !k.is(")")) {
        return List.of();
      }
    }
    return vars;
  }

  /** 반복 대상 → 반복마다 값들. {@code zip(..)}·{@code pairwise(..)}·리스트 하나(튜플 원소면 나눔). */
  private static List<List<List<Tok>>> table(PyFile f, List<Tok> it, int line, int width) {
    String fn = callee(it);
    if (fn == null) {
      return plain(f, it, line, width);
    }
    List<Arg> args =
        PyCalls.args(it, paren(it), it.size() - 1).stream().filter(a -> a.kw() == null).toList();
    String last = fn.substring(fn.lastIndexOf('.') + 1);
    if (last.equals("zip")) {
      return zip(f, args, line);
    }
    if (last.equals("pairwise") && args.size() == 1) {
      List<List<Tok>> col = elements(f, args.get(0).toks(), line, 0);
      List<List<List<Tok>>> out = new ArrayList<>();
      for (int i = 0; col != null && i + 1 < col.size(); i++) {
        out.add(List.of(col.get(i), col.get(i + 1)));
      }
      return out;
    }
    return List.of();
  }

  private static List<List<List<Tok>>> zip(PyFile f, List<Arg> args, int line) {
    List<List<List<Tok>>> cols = new ArrayList<>();
    for (Arg a : args) {
      List<List<Tok>> col = elements(f, a.toks(), line, 0);
      if (col == null) {
        return List.of();
      }
      cols.add(col);
    }
    int n = cols.stream().mapToInt(List::size).min().orElse(0);
    List<List<List<Tok>>> out = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      int at = i;
      out.add(cols.stream().map(col -> col.get(at)).toList());
    }
    return out;
  }

  private static List<List<List<Tok>>> plain(PyFile f, List<Tok> it, int line, int width) {
    List<List<Tok>> col = elements(f, it, line, 0);
    List<List<List<Tok>>> out = new ArrayList<>();
    for (List<Tok> e : col == null ? List.<List<Tok>>of() : col) {
      List<List<Tok>> parts = width == 1 ? List.of(e) : elements(f, e, line, 3);
      if (parts == null) {
        return List.of();
      }
      out.add(parts);
    }
    return out;
  }

  /** {@code a.b(..)} 전체가 호출 하나면 그 이름. */
  private static String callee(List<Tok> it) {
    int p = paren(it);
    if (p <= 0 || PyCalls.close(it, p) != it.size() - 1) {
      return null;
    }
    return PyFileParser.dotted(it, 0, p);
  }

  private static int paren(List<Tok> it) {
    for (int i = 0; i < it.size(); i++) {
      if (it.get(i).is("(")) {
        return i;
      }
      if (!it.get(i).name() && !it.get(i).is(".")) {
        return -1;
      }
    }
    return -1;
  }

  /**
   * 리스트·튜플 리터럴(또는 그것을 담은 이름·그 이름의 {@code [i:]} 조각)의 원소 토큰들. 모르면 null.
   *
   * @param depth 이름을 따라간 깊이(이름은 2 넘으면 멈춤, 리터럴은 3까지)
   */
  static List<List<Tok>> elements(PyFile f, List<Tok> t, int before, int depth) {
    if (t.isEmpty() || depth > 3) {
      return null;
    }
    if ((t.get(0).is("[") || t.get(0).is("(")) && PyCalls.close(t, 0) == t.size() - 1) {
      return PyCalls.args(t, 0, t.size() - 1).stream()
          .map(Arg::toks)
          .filter(x -> !x.isEmpty())
          .toList();
    }
    if (!t.get(0).name() || depth > 2) {
      return null;
    }
    List<Tok> rhs = listOf(f, t.get(0).text(), before);
    List<List<Tok>> all = rhs == null ? null : elements(f, rhs, before, depth + 1);
    if (all == null || t.size() == 1) {
      return all;
    }
    return slice(all, t);
  }

  /** {@code names[1:]} · {@code names[:-1]} 조각. 다른 꼴이면 null. */
  private static List<List<Tok>> slice(List<List<Tok>> all, List<Tok> t) {
    if (t.size() < 4 || !t.get(1).is("[") || !t.get(t.size() - 1).is("]")) {
      return null;
    }
    List<Tok> in = t.subList(2, t.size() - 1);
    int colon = -1;
    for (int i = 0; i < in.size(); i++) {
      colon = in.get(i).is(":") ? i : colon;
    }
    if (colon < 0) {
      return null;
    }
    Integer from = num(in.subList(0, colon), all.size(), 0);
    Integer to = num(in.subList(colon + 1, in.size()), all.size(), all.size());
    return from != null && to != null && from <= to ? all.subList(from, to) : null;
  }

  /** 같은 파일에서 {@code before} 줄 앞의 가장 가까운 {@code name = [..]} 오른쪽. */
  private static List<Tok> listOf(PyFile f, String name, int before) {
    List<Tok> best = null;
    for (List<Tok> h : new TreeMap<>(f.heads()).headMap(before).values()) {
      if (h.size() > 2 && h.get(0).name() && h.get(0).text().equals(name) && h.get(1).is("=")) {
        best = h.subList(2, h.size());
      }
    }
    return best;
  }

  /** 첨자 값({@code 0}·{@code -1}·빈 값=기본). 범위를 벗어나면 null. */
  private static Integer num(List<Tok> t, int size, int dflt) {
    if (t.isEmpty()) {
      return dflt;
    }
    boolean neg = t.get(0).is("-");
    List<Tok> d = neg ? t.subList(1, t.size()) : t;
    if (d.size() != 1 || d.get(0).kind() != Kind.NUMBER || !d.get(0).text().matches("\\d{1,6}")) {
      return null;
    }
    int v = Integer.parseInt(d.get(0).text());
    v = neg ? size - v : v;
    return v < 0 || v > size ? null : v;
  }

  /** 인자 안의 반복 변수·{@code names[i]} 를 값 토큰으로 바꾼다. 바꾼 게 없으면 null. */
  private static Call substitute(PyFile f, Call c, Map<String, List<Tok>> vars) {
    boolean changed = false;
    List<Arg> args = new ArrayList<>();
    for (Arg a : c.args()) {
      List<Tok> out = new ArrayList<>();
      changed |= substitute(f, c.line(), a.toks(), vars, out);
      args.add(new Arg(a.kw(), out));
    }
    return changed ? new Call(c.target(), c.line(), c.loop(), args) : null;
  }

  private static boolean substitute(
      PyFile f, int line, List<Tok> t, Map<String, List<Tok>> vars, List<Tok> out) {
    boolean changed = false;
    for (int i = 0; i < t.size(); i++) {
      Tok k = t.get(i);
      boolean bare = k.name() && (i == 0 || !t.get(i - 1).is("."));
      if (bare && vars.containsKey(k.text())) {
        out.addAll(vars.get(k.text()));
        changed = true;
        continue;
      }
      int end = bare && i + 2 < t.size() && t.get(i + 1).is("[") ? PyCalls.close(t, i + 1) : -1;
      List<Tok> item =
          end > i + 1 && end < t.size() ? item(f, line, k, t.subList(i + 2, end)) : null;
      if (item != null) {
        out.addAll(item);
        changed = true;
        i = end;
        continue;
      }
      out.add(k);
    }
    return changed;
  }

  /** {@code names[i]} 의 원소(모르면 null). */
  private static List<Tok> item(PyFile f, int line, Tok name, List<Tok> index) {
    List<List<Tok>> all = elements(f, List.of(name), line, 0);
    Integer at = all == null ? null : num(index, all.size(), -1);
    return at != null && at >= 0 && at < all.size() ? all.get(at) : null;
  }

  private static boolean open(Tok t) {
    return t.is("(") || t.is("[") || t.is("{");
  }

  private static boolean close(Tok t) {
    return t.is(")") || t.is("]") || t.is("}");
  }
}
