package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyFile.PySyntax;
import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Line;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import java.util.List;

/**
 * 파일 하나의 문법 수준 근거(D-107). Python 2 문법({@code print "x"}·{@code except E, e:}·{@code <>}·역따옴표)이 하나라도
 * 있으면 2.x, 아니면 쓰인 가장 새 문법(f-문자열 3.6 · {@code :=} 3.8 · {@code match} 3.10). Java 의 문법 수준(D-082)과 같은
 * 생각이다.
 */
final class PySyntaxScan {

  private int level;
  private int line;

  void scan(Line l) {
    List<Tok> t = l.toks();
    if (level == 20) {
      return;
    }
    if (py2(t)) {
      level = 20;
      line = l.line();
      return;
    }
    int found = newest(t);
    if (found > level) {
      level = found;
      line = l.line();
    }
  }

  /** 이 줄에 쓰인 가장 새 문법 수준(없으면 0). */
  private static int newest(List<Tok> t) {
    int found = 0;
    for (Tok k : t) {
      if (k.fstring()) {
        found = Math.max(found, 36);
      } else if (k.is(":=")) {
        found = Math.max(found, 38);
      }
    }
    if (t.get(0).is("except")
        && !t.get(1).is("(")
        && t.stream().anyMatch(k -> k.is(","))
        && t.stream().noneMatch(k -> k.is("as"))) {
      found = 314;
    }
    if (t.size() > 2
        && t.get(0).is("match")
        && t.get(1).kind() != Kind.OP
        && t.get(t.size() - 1).is(":")) {
      found = 310;
    }
    return found;
  }

  private static boolean py2(List<Tok> t) {
    Tok first = t.get(0);
    if (t.size() > 1 && (first.is("print") || first.is("exec"))) {
      Tok second = t.get(1);
      return second.kind() == Kind.STRING || second.kind() == Kind.NAME || second.is(">>");
    }
    if (first.is("except") && t.size() == 5 && t.get(2).is(",") && t.get(3).name()) {
      // except E, e: (Python 2) — 3.14 의 괄호 없는 except A, B: (PEP 758) 와는 뒤 이름이 소문자 변수인 것으로 가른다
      return Character.isLowerCase(t.get(3).text().charAt(0));
    }
    return t.stream().anyMatch(k -> k.is("<>") || k.is("`"));
  }

  PySyntax result(String[] text) {
    if (level == 0) {
      return null;
    }
    String snippet = line - 1 < text.length ? text[line - 1].strip() : "";
    String version =
        switch (level) {
          case 20 -> "2.x";
          case 36 -> "3.6";
          case 38 -> "3.8";
          case 310 -> "3.10";
          default -> "3.14";
        };
    return new PySyntax(level, version, line, snippet);
  }
}
