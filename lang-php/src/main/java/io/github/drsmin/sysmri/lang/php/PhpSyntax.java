package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpFile.Syntax;
import io.github.drsmin.sysmri.lang.php.PhpLexer.Tok;
import java.util.List;

/**
 * PHP 문법 수준 근거(D-142). 새 문법(8.1 {@code enum}·{@code readonly}, 8.0 {@code match}·속성·{@code ?->},
 * 7.4 {@code fn}·{@code ??=})은 "이 판 이상"을, PHP 7 에서 빠진 함수({@code mysql_*}·{@code ereg}·{@code
 * split}) 는 "PHP 5 코드"를 가리킨다. 파일마다 가장 강한 근거 하나.
 */
final class PhpSyntax {

  /** PHP 5 에서만 도는 함수(7.0 에서 빠짐). */
  private static final List<String> PHP5 =
      List.of(
          "mysql_query",
          "mysql_connect",
          "mysql_fetch_array",
          "mysql_fetch_assoc",
          "ereg",
          "eregi",
          "split",
          "mysql_real_escape_string");

  private PhpSyntax() {}

  static Syntax detect(List<Tok> t, String content) {
    Syntax best = null;
    for (int k = 0; k < t.size(); k++) {
      Syntax s = at(t, k);
      if (s != null && (best == null || rank(s) > rank(best))) {
        best = s;
      }
    }
    return best;
  }

  /** PHP 5 코드가 가장 앞, 그다음 새 문법 순. */
  static int rank(Syntax s) {
    return s.level() == 50 ? 1000 : s.level();
  }

  private static Syntax at(List<Tok> t, int k) {
    Tok x = t.get(k);
    boolean callNext = k + 1 < t.size() && t.get(k + 1).is("(");
    boolean member = k > 0 && (t.get(k - 1).is("->") || t.get(k - 1).is("::"));
    if (member) {
      return null;
    }
    if (x.name() && callNext && PHP5.contains(x.text().toLowerCase(java.util.Locale.ROOT))) {
      return new Syntax(50, "5.x", x.line(), x.text() + "() — PHP 7 에서 빠진 함수");
    }
    boolean nameNext = k + 1 < t.size() && t.get(k + 1).name();
    return modern(x, callNext, nameNext);
  }

  private static Syntax modern(Tok x, boolean callNext, boolean nameNext) {
    if (x.word("enum") && nameNext || x.word("readonly")) {
      return new Syntax(81, "8.1+", x.line(), x.text());
    }
    if (x.word("match") && callNext) {
      return new Syntax(80, "8.0+", x.line(), "match");
    }
    if (x.is("#[") || x.is("?->")) {
      return new Syntax(80, "8.0+", x.line(), x.is("#[") ? "속성 #[...]" : "?->");
    }
    if (x.word("fn") && callNext || x.is("??=")) {
      return new Syntax(74, "7.4+", x.line(), x.text());
    }
    return null;
  }
}
