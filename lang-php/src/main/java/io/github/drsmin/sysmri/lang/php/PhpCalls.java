package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpIndex.Hit;
import io.github.drsmin.sysmri.lang.php.PhpModel.Chain;
import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import io.github.drsmin.sysmri.lang.php.PhpModel.RootKind;
import io.github.drsmin.sysmri.lang.php.PhpModel.Seg;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 식 하나를 따라가며 마디마다 받는 쪽 타입과 부르는 함수를 푼다(D-142). 신뢰도: {@code $this}·클래스 이름·{@code new}·함수 이름으로 풀면 높음,
 * 인자·지역·속성 타입으로 풀면 {@code medium}, 받는 쪽을 모르고 프로젝트에 하나뿐인 메서드 이름으로 이으면 {@code low}(후보).
 */
final class PhpCalls {

  /** 이름만으로 잇지 않는 흔한 메서드 이름. */
  private static final Set<String> COMMON =
      Set.of(
          "get",
          "set",
          "add",
          "save",
          "update",
          "delete",
          "create",
          "remove",
          "run",
          "close",
          "open",
          "read",
          "write",
          "load",
          "find",
          "first",
          "all",
          "count",
          "where",
          "with",
          "execute",
          "query",
          "prepare",
          "fetch",
          "fetchall",
          "handle",
          "render",
          "make",
          "has",
          "toarray",
          "tojson",
          "json",
          "view",
          "input",
          "user",
          "validate",
          "only",
          "except",
          "push",
          "pluck",
          "map",
          "filter",
          "each",
          "send",
          "flush",
          "persist",
          "redirect",
          "response",
          "fill",
          "paginate",
          "orderby",
          "latest",
          "attach",
          "detach",
          "sync",
          "process",
          "index",
          "show",
          "store",
          "destroy",
          "edit",
          "__construct",
          "__invoke");

  /**
   * 부르는 함수 하나.
   *
   * @param hit 함수
   * @param confidence high·medium·low
   * @param how 푼 방법
   * @param line 줄
   */
  record Target(Hit hit, String confidence, String how, int line) {}

  /**
   * 식을 따라간 결과.
   *
   * @param recv 마디 i 의 받는 쪽 타입 FQN(모르면 null) — 크기는 마디 수
   * @param targets 부르는 함수들
   * @param result 식 전체의 타입(모르면 null)
   */
  record Walk(List<String> recv, List<Target> targets, String result) {}

  private final PhpIndex idx;

  /** 이 함수에서 식을 담은 지역 변수의 타입({@code $user = auth()->user()}) — 함수마다 {@link #begin} 으로 비운다. */
  private final java.util.Map<String, String> locals = new java.util.HashMap<>();

  PhpCalls(PhpIndex idx) {
    this.idx = idx;
  }

  void begin() {
    locals.clear();
  }

  /** 지역 변수 타입: 함수가 아는 타입 → 앞 식에서 얻은 타입. */
  String local(Func fn, String var) {
    String t = fn.types().get(var);
    return t != null ? t : locals.get(var);
  }

  Walk walk(PhpFile f, Func fn, Chain c) {
    State st = new State();
    switch (c.root()) {
      case VAR -> variable(fn, c, st);
      case NEW -> construct(c, st);
      case FUNC -> function(f, c, st);
      case STATIC -> statics(fn, c, st);
      default -> {}
    }
    for (int i = st.from; i < c.segs().size(); i++) {
      segment(c, i, st);
    }
    if (c.assign() != null && st.cur != null && !fn.types().containsKey(c.assign())) {
      locals.put(c.assign(), st.cur);
    }
    return new Walk(st.recv, st.out, st.cur);
  }

  /** 식을 따라가는 동안의 상태: 받는 쪽 타입·확신도. */
  private static final class State {
    final List<String> recv = new ArrayList<>();
    final List<Target> out = new ArrayList<>();
    String cur;
    String conf = "high";
    int from;
  }

  private void variable(Func fn, Chain c, State st) {
    if (c.text().equals("this") && fn.cls() != null) {
      st.cur = fn.cls();
    } else {
      st.cur = local(fn, c.text());
      st.conf = "medium";
    }
  }

  private void construct(Chain c, State st) {
    st.cur = c.text();
    Hit init = idx.method(st.cur, "__construct");
    if (init != null) {
      st.out.add(new Target(init, "high", "new", c.line()));
    }
  }

  private void function(PhpFile f, Chain c, State st) {
    Hit h = idx.function(f.ns(), c.text());
    if (h != null) {
      st.out.add(new Target(h, "high", "function", c.line()));
      st.cur = h.func().returns();
    }
  }

  private void statics(Func fn, Chain c, State st) {
    st.cur = staticOwner(fn, c.text());
    if (c.first() != null && c.first().call()) {
      st.from = 1;
      st.recv.add(st.cur);
      String next = member(c.first(), st.cur, "high", "static", st.out);
      st.cur = next == null && authUser(c, 0, c.first()) ? idx.authUser() : next;
      st.conf = "medium";
    }
  }

  private void segment(Chain c, int i, State st) {
    Seg s = c.segs().get(i);
    st.recv.add(st.cur);
    if (!s.call()) {
      st.cur = st.cur == null ? null : idx.prop(st.cur, s.name());
      st.conf = "medium";
      return;
    }
    String how = st.cur == null ? "name-only" : st.conf.equals("high") ? "this" : "typed";
    String next = member(s, st.cur, st.conf, how, st.out);
    st.cur = next == null && authUser(c, i, s) ? idx.authUser() : next;
    st.conf = "medium";
  }

  /** {@code auth()->user()}·{@code Auth::user()}·{@code $request->user()} — 로그인 사용자 모델. */
  private static boolean authUser(Chain c, int i, Seg s) {
    if (!s.name().equalsIgnoreCase("user")) {
      return false;
    }
    return switch (c.root()) {
      case FUNC -> i == 0 && c.text().equalsIgnoreCase("auth");
      case STATIC -> i == 0 && (c.text().equals("Auth") || c.text().endsWith("\\Auth"));
      case VAR -> i == 0 && c.text().equals("request");
      default -> false;
    };
  }

  /** {@code parent::}·{@code self::} 의 클래스. */
  private String staticOwner(Func fn, String text) {
    if (text.equals("parent") && fn.cls() != null) {
      Cls own = idx.cls(fn.cls());
      return own == null ? null : own.parent();
    }
    return text.equals("self") ? fn.cls() : text;
  }

  /** 마디 하나를 부른다. 다음 받는 쪽 타입(반환 타입)을 돌려준다. */
  private String member(Seg s, String type, String conf, String how, List<Target> out) {
    if (type != null) {
      Hit h = idx.method(type, s.name());
      String via = how;
      if (h == null) {
        Cls impl = idx.soleImplementor(type);
        h = impl == null ? null : idx.method(impl.fqn(), s.name());
        via = "implementor";
        conf = h == null ? conf : "medium";
      }
      if (h != null) {
        out.add(new Target(h, conf, via, s.line()));
        String r = h.func().returns();
        return r == null && s.name().equalsIgnoreCase("getRepository") ? null : r;
      }
      if (idx.cls(type) != null) {
        return null; // 알려진 클래스에 없는 메서드(프레임워크가 물려준 것)
      }
    }
    if (s.name().length() >= 4 && !COMMON.contains(PhpIndex.key(s.name()))) {
      Hit h = idx.uniqueMethod(s.name());
      if (h != null) {
        out.add(new Target(h, "low", "name-only", s.line()));
        return h.func().returns();
      }
    }
    return null;
  }

  /** 식의 뿌리가 함수를 그대로 가리키는가(시험용). */
  static boolean direct(Chain c) {
    return c.root() == RootKind.FUNC || c.root() == RootKind.NEW;
  }
}
