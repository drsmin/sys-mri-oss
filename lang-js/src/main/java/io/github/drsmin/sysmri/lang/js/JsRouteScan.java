package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Route;
import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * 파일 하나의 화면 라우트 선언(D-111): React Router JSX {@code <Route path="x" element={<X/>}>}(v6)·{@code
 * component={X}}(v3~5), 객체 라우트 {@code { path: 'x', element: <X/>, children: [...] }}·{@code
 * Component}·{@code component}·{@code lazy}(React Router 데이터 라우터·Vue Router·TanStack {@code
 * createRoute}), TanStack 파일 라우트 {@code createFileRoute('/x')({ component: X })}. 중첩 라우트는 부모 경로를
 * 잇는다.
 */
final class JsRouteScan {

  private static final Set<String> COMPONENT_KEYS =
      Set.of("element", "component", "Component", "render");

  private final JsToks t;
  private final String path;
  private final List<Route> out = new ArrayList<>();

  JsRouteScan(JsToks t, String path) {
    this.t = t;
    this.path = path;
  }

  /** 자리 하나: 객체 리터럴 또는 JSX 요소. */
  private static final class Frame {
    final boolean jsx;
    final String tag;
    String route;
    boolean index;
    String comp;
    String lazy;
    int line;

    Frame(boolean jsx, String tag) {
      this.jsx = jsx;
      this.tag = tag;
    }
  }

  List<Route> scan() {
    Deque<Frame> stack = new ArrayDeque<>();
    for (int k = 0; k < t.size(); k++) {
      JsToken x = t.at(k);
      if (t.callWithString(k, "createFileRoute") || t.callWithString(k, "createLazyFileRoute")) {
        fileRoute(k);
      }
      step(stack, x, k);
    }
    return out;
  }

  private void step(Deque<Frame> stack, JsToken x, int k) {
    switch (x.kind()) {
      case JSX_OPEN -> stack.push(new Frame(true, x.text()));
      case JSX_END -> pop(stack, true);
      case JSX_ATTR -> jsxAttr(stack.peek(), k);
      case PUNCT -> {
        if (x.text().equals("{")) {
          stack.push(new Frame(false, null));
        } else if (x.text().equals("}")) {
          pop(stack, false);
        }
      }
      case IDENT -> objectKey(stack.peek(), k);
      default -> {}
    }
  }

  private void jsxAttr(Frame f, int k) {
    if (f == null || !f.jsx) {
      return;
    }
    String a = t.at(k).text();
    if (a.equals("path") && t.str(k + 1)) {
      f.route = t.at(k + 1).text();
      f.line = t.at(k).line();
    } else if (a.equals("index")) {
      f.index = true;
      f.line = t.at(k).line();
    } else if (COMPONENT_KEYS.contains(a) && t.is(k + 1, "{")) {
      component(f, k + 2, t.close(k + 1));
    }
  }

  private void objectKey(Frame f, int k) {
    if (f == null || f.jsx || !t.is(k + 1, ":") || !(t.is(k - 1, "{") || t.is(k - 1, ","))) {
      return;
    }
    objectValue(f, t.at(k).text(), k);
  }

  private void objectValue(Frame f, String key, int k) {
    JsToken v = t.at(k + 2);
    if (key.equals("path") && t.str(k + 2)) {
      f.route = v.text();
      f.line = v.line();
    } else if (key.equals("index") && t.is(k + 2, "true")) {
      f.index = true;
    } else if (COMPONENT_KEYS.contains(key) || key.equals("lazy")) {
      int end = t.stmtEnd(k + 2, t.size());
      int comma = t.find(k + 2, end, ",");
      component(f, k + 2, comma > 0 ? comma : end);
    }
  }

  /** 값 [a, b) 에서 컴포넌트 이름·지연 로딩 모듈. */
  private void component(Frame f, int a, int b) {
    for (int k = a; k < b; k++) {
      if (t.callWithString(k, "import")) {
        f.lazy = t.at(k + 2).text();
        return;
      }
    }
    if (bareName(a)) {
      f.comp = t.at(a).text();
      return;
    }
    firstJsxComponent(f, a, b);
  }

  /** {@code component: X} — 호출·화살표가 아닌 이름 하나. */
  private boolean bareName(int a) {
    JsToken x = t.at(a);
    return x != null
        && x.ident()
        && !JsBody.KEYWORDS.contains(x.text())
        && !t.is(a + 1, "(")
        && !t.is(a + 1, "=>");
  }

  private void firstJsxComponent(Frame f, int a, int b) {
    for (int k = a; k < b; k++) {
      JsToken j = t.at(k); // render={(props) => <X …/>}·element={<Guard><X/></Guard>}: 첫 컴포넌트
      if (j.kind() == Kind.JSX_OPEN
          && !j.text().isEmpty()
          && Character.isUpperCase(j.text().charAt(0))) {
        f.comp = j.text();
        return;
      }
    }
  }

  private void pop(Deque<Frame> stack, boolean jsx) {
    Iterator<Frame> it = stack.iterator();
    while (it.hasNext()) {
      Frame f = it.next();
      if (f.jsx == jsx) {
        if ((f.route != null || f.index) && (f.comp != null || f.lazy != null)) {
          emit(stack, f);
        }
        it.remove();
        return;
      }
    }
  }

  private void emit(Deque<Frame> stack, Frame f) {
    List<String> chain = new ArrayList<>();
    Iterator<Frame> down = stack.descendingIterator();
    while (down.hasNext()) {
      Frame g = down.next();
      if (g != f && g.route != null) {
        chain.add(g.route);
      }
    }
    chain.add(f.route == null ? "" : f.route);
    StringBuilder sb = new StringBuilder();
    for (String c : chain) {
      if (c.startsWith("/")) {
        sb.setLength(0);
        sb.append(c);
      } else if (!c.isEmpty()) {
        sb.append('/').append(c);
      }
    }
    String p = normalize(sb.toString());
    String via = f.jsx ? "jsx:" + f.tag : "object";
    out.add(new Route(p, f.comp, f.lazy, f.line, via));
  }

  /** TanStack {@code createFileRoute("/_layout/items/$id")({ component: X })}. */
  private void fileRoute(int k) {
    String raw = t.at(k + 2).text();
    String[] parts = raw.split("/");
    String lastSeg = parts.length == 0 ? "" : parts[parts.length - 1];
    if (!raw.endsWith("/") && lastSeg.startsWith("_")) {
      return; // 경로 없는 레이아웃(/_layout)·__root 는 화면이 아니다
    }
    int c1 = t.close(k + 1);
    if (!t.is(c1 + 1, "(") || !t.is(c1 + 2, "{")) {
      return;
    }
    int oc = t.close(c1 + 2);
    for (int[] s : t.split(c1 + 2, oc)) {
      JsToken key = t.at(s[0]);
      if (key != null && key.is("component") && t.is(s[0] + 1, ":")) {
        Frame f = new Frame(false, null);
        component(f, s[0] + 2, s[1]);
        if (f.comp != null) {
          out.add(new Route(tanstack(raw), f.comp, null, t.at(k).line(), "createFileRoute"));
        }
      }
    }
  }

  /**
   * TanStack 파일 경로 → 경로: {@code _} 로 시작하는 조각(경로 없는 레이아웃)·{@code (묶음)} 은 빼고 {@code $id} → {@code
   * {id}}.
   */
  static String tanstack(String raw) {
    StringBuilder sb = new StringBuilder();
    for (String seg : raw.split("/")) {
      if (seg.isEmpty() || seg.startsWith("_") || seg.startsWith("(") || seg.equals("index")) {
        continue;
      }
      sb.append('/')
          .append(
              seg.equals("$") ? "{*}" : seg.startsWith("$") ? "{" + seg.substring(1) + "}" : seg);
    }
    return sb.length() == 0 ? "/" : sb.toString();
  }

  /** {@code :id} → {@code {id}}, {@code *} → {@code {*}}, 끝 빗금 없앰. */
  static String normalize(String p) {
    StringBuilder sb = new StringBuilder();
    for (String seg : p.split("/")) {
      if (seg.isEmpty()) {
        continue;
      }
      String s =
          seg.startsWith(":")
              ? "{" + seg.substring(1).replace("?", "") + "}"
              : seg.equals("*") ? "{*}" : seg;
      sb.append('/').append(s);
    }
    return sb.length() == 0 ? "/" : sb.toString();
  }

  String file() {
    return path;
  }
}
