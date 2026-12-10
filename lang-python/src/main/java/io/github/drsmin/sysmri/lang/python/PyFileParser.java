package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.python.PyFile.PySyntax;
import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Line;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Cls;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModel.Import;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * {@code .py} 파일 하나 → {@link PyFile}(D-107). 논리 줄({@link PyLexer})을 들여쓰기로 블록에 넣는다: {@code
 * class}·{@code def}·반복문·{@code if __name__ == "__main__"} 만 틀로 쌓고, 나머지 줄은 지금 틀(함수·클래스·모듈)의 문장으로
 * 읽는다. 함수 몸체에서 호출·지역 타입·SQL 실행을 모으는 일은 {@link PyBody} 가 한다.
 */
final class PyFileParser {

  private enum Frame {
    CLASS,
    FUNC,
    LOOP
  }

  /** 열린 틀 하나. */
  private record Open(int indent, Frame frame, Object builder, String loop) {}

  private final SourceFile file;
  private final String[] text;
  private final Deque<Open> stack = new ArrayDeque<>();
  private final List<Call> pendingDecos = new ArrayList<>();
  private final List<Import> imports = new ArrayList<>();
  private final List<Cls> classes = new ArrayList<>();
  private final List<Func> funcs = new ArrayList<>();
  private final List<Assign> assigns = new ArrayList<>();
  private final List<Call> calls = new ArrayList<>();
  private final PySyntaxScan syntax = new PySyntaxScan();
  private final java.util.Map<String, Integer> marks = new java.util.HashMap<>();
  private final List<PyMarks.Secret> secrets = new ArrayList<>();
  private final java.util.Map<Integer, List<Tok>> heads = new java.util.HashMap<>();

  private PyFileParser(SourceFile file) {
    this.file = file;
    this.text = file.content().split("\n", -1);
  }

  static PyFile parse(SourceFile file) {
    PyFileParser p = new PyFileParser(file);
    for (Line l : PyLexer.lines(file.content())) {
      p.line(l);
    }
    while (!p.stack.isEmpty()) {
      p.close(p.stack.pop());
    }
    PySyntax s = p.syntax.result(p.text);
    return new PyFile(
        file.path(),
        p.imports,
        p.classes,
        p.funcs,
        p.assigns,
        p.calls,
        s,
        p.marks,
        p.secrets,
        p.heads);
  }

  private void line(Line l) {
    while (!stack.isEmpty() && stack.peek().indent() >= l.indent()) {
      close(stack.pop());
    }
    syntax.scan(l);
    List<Tok> t = l.toks();
    marks(t);
    Tok first = t.get(0);
    if (first.is("@")) {
      pendingDecos.add(PyCalls.decorator(t, 1, l.line()));
      return;
    }
    int start = first.is("async") && t.size() > 1 ? 1 : 0;
    Tok head = t.get(start);
    if (head.is("class")) {
      openClass(l);
    } else if (head.is("def")) {
      openFunc(l, start);
    } else if (head.is("import") || head.is("from")) {
      PyCalls.imports(t, l.line(), imports);
      pendingDecos.clear();
    } else if (mainGuard(t) && stack.isEmpty()) {
      PyBody b = new PyBody("__main__", null, l.line(), List.of(), file.path());
      stack.push(new Open(l.indent(), Frame.FUNC, b, null));
    } else {
      statement(l, start);
    }
  }

  /** {@code for} 머리·{@code x = [..]}·{@code return "..."} 줄만 토큰째 남긴다(D-126). */
  private static boolean keepHead(List<Tok> t, int start) {
    Tok head = t.get(start);
    if (head.is("for")) {
      return true;
    }
    if (head.is("return")) {
      return t.size() > start + 1 && t.get(start + 1).kind() == PyLexer.Kind.STRING;
    }
    return t.size() > 2
        && head.name()
        && t.get(1).is("=")
        && (t.get(2).is("[") || t.get(2).is("("));
  }

  /** 튜닝 표지·비밀 값(D-108). */
  private void marks(List<Tok> t) {
    if (keepHead(t, t.get(0).is("async") && t.size() > 1 ? 1 : 0)) {
      heads.put(t.get(0).line(), t);
    }
    PyMarks.scan(t, marks);
    PyMarks.secrets(t, secrets);
    PyBody inner = body();
    if (inner != null) {
      inner.mark(t);
    }
  }

  private void statement(Line l, int start) {
    pendingDecos.clear();
    List<Tok> t = l.toks();
    PyBody body = body();
    if (body != null) {
      body.statement(t, l.line(), loop(), file.path());
    } else if (cls() != null) {
      cls().statement(t, stackClassParent());
    } else {
      moduleStatement(t, l.line());
    }
    Tok head = t.get(start);
    if ((head.is("for") || head.is("while")) && t.get(t.size() - 1).is(":")) {
      stack.push(new Open(l.indent(), Frame.LOOP, null, file.location(l.line())));
    }
  }

  private void moduleStatement(List<Tok> t, int line) {
    Assign a = PyCalls.assign(t, line, null);
    if (a != null) {
      assigns.add(a);
      if (a.call() != null) {
        return;
      }
    }
    calls.addAll(PyCalls.calls(t, 0, t.size(), line, null));
  }

  private void openClass(Line l) {
    List<Tok> t = l.toks();
    int at = t.get(0).is("class") ? 1 : 2;
    if (at >= t.size() || !t.get(at).name()) {
      return;
    }
    String name = t.get(at).text();
    String parent = qualPrefix();
    List<String> bases = new ArrayList<>();
    boolean sqlTable = false;
    if (at + 1 < t.size() && t.get(at + 1).is("(")) {
      int close = PyCalls.close(t, at + 1);
      for (Arg a : PyCalls.args(t, at + 1, close)) {
        String d = a.dotted();
        if (d != null && a.kw() == null) {
          bases.add(d);
        } else if ("table".equals(a.kw()) && "True".equals(d)) {
          sqlTable = true; // SQLModel: class Item(ItemBase, table=True) → 테이블 item
        }
      }
    }
    PyClassBuilder b = new PyClassBuilder(parent + name, bases, pendingDecos, l.line());
    if (sqlTable) {
      b.defaultTable(name.toLowerCase(java.util.Locale.ROOT));
    }
    pendingDecos.clear();
    stack.push(new Open(l.indent(), Frame.CLASS, b, null));
  }

  private void openFunc(Line l, int defAt) {
    List<Tok> t = l.toks();
    if (defAt + 1 >= t.size() || !t.get(defAt + 1).name()) {
      return;
    }
    String name = t.get(defAt + 1).text();
    PyClassBuilder owner = directClass();
    String qual = qualPrefix() + name;
    PyBody b =
        new PyBody(qual, owner == null ? null : owner.qual(), l.line(), pendingDecos, file.path());
    pendingDecos.clear();
    int open = defAt + 2;
    if (open < t.size() && t.get(open).is("(")) {
      int close = PyCalls.close(t, open);
      b.params(t, open, close);
      int colon = b.returns(t, close + 1);
      stack.push(new Open(l.indent(), Frame.FUNC, b, null));
      if (colon >= 0 && colon + 1 < t.size()) {
        b.statement(t.subList(colon + 1, t.size()), l.line(), loop(), file.path());
      }
    } else {
      stack.push(new Open(l.indent(), Frame.FUNC, b, null));
    }
  }

  private void close(Open o) {
    if (o.frame() == Frame.FUNC) {
      funcs.add(((PyBody) o.builder()).build());
    } else if (o.frame() == Frame.CLASS) {
      PyClassBuilder c = (PyClassBuilder) o.builder();
      if (!c.isMetaOf(cls())) {
        classes.add(c.build());
      }
    }
  }

  /** 지금 줄이 속한 가장 안쪽 함수(클래스 안 함수 정의 줄 앞이면 null). */
  private PyBody body() {
    for (Open o : stack) {
      if (o.frame() == Frame.FUNC) {
        return (PyBody) o.builder();
      }
      if (o.frame() == Frame.CLASS) {
        return null;
      }
    }
    return null;
  }

  /** 가장 안쪽 틀이 클래스면 그 클래스. */
  private PyClassBuilder cls() {
    for (Open o : stack) {
      if (o.frame() == Frame.CLASS) {
        return (PyClassBuilder) o.builder();
      }
      if (o.frame() == Frame.FUNC) {
        return null;
      }
    }
    return null;
  }

  /** 바로 바깥 틀이 클래스면 그 클래스(메서드 판정). */
  private PyClassBuilder directClass() {
    Open top = stack.peek();
    return top != null && top.frame() == Frame.CLASS ? (PyClassBuilder) top.builder() : null;
  }

  /** 가장 안쪽 클래스를 담은 클래스(Django {@code Meta} 가 바깥 클래스에 테이블 이름을 넘길 때). */
  private PyClassBuilder stackClassParent() {
    boolean seen = false;
    for (Open o : stack) {
      if (o.frame() == Frame.CLASS) {
        if (seen) {
          return (PyClassBuilder) o.builder();
        }
        seen = true;
      } else if (o.frame() == Frame.FUNC) {
        return null;
      }
    }
    return null;
  }

  /** 함수 안 가장 안쪽 반복문 위치. */
  private String loop() {
    for (Open o : stack) {
      if (o.frame() == Frame.LOOP) {
        return o.loop();
      }
      if (o.frame() != Frame.LOOP) {
        return null;
      }
    }
    return null;
  }

  private String qualPrefix() {
    Open top = stack.peek();
    if (top == null) {
      return "";
    }
    for (Open o : stack) {
      if (o.frame() == Frame.CLASS) {
        return ((PyClassBuilder) o.builder()).qual() + ".";
      }
      if (o.frame() == Frame.FUNC) {
        return ((PyBody) o.builder()).qual() + ".";
      }
    }
    return "";
  }

  private static boolean mainGuard(List<Tok> t) {
    if (t.size() < 5 || !t.get(0).is("if")) {
      return false;
    }
    boolean name = false;
    boolean main = false;
    for (Tok k : t) {
      name |= k.is("__name__");
      main |= k.kind() == Kind.STRING && k.text().equals("__main__");
    }
    return name && main;
  }

  /** {@code toks[from, to)} 가 {@code a.b.c} 꼴이면 그 이름. */
  static String dotted(List<Tok> toks, int from, int to) {
    if (from >= to || !toks.get(from).name()) {
      return null;
    }
    StringBuilder sb = new StringBuilder(toks.get(from).text());
    int i = from + 1;
    while (i + 1 < to && toks.get(i).is(".") && toks.get(i + 1).name()) {
      sb.append('.').append(toks.get(i + 1).text());
      i += 2;
    }
    return i == to ? sb.toString() : null;
  }
}
