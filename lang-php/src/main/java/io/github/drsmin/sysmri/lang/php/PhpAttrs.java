package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpLexer.Tok;
import io.github.drsmin.sysmri.lang.php.PhpModel.Arg;
import io.github.drsmin.sysmri.lang.php.PhpModel.Attr;
import io.github.drsmin.sysmri.lang.php.PhpToks.Names;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PHP 8 속성 {@code #[A(...), B]} 과 문서 주석 표식 {@code @Route("/x",
 * methods={"GET"})}·{@code @ORM\Table(name="t")} → {@link Attr}(D-142). 문서 주석 인자는 {@code
 * key=value}·{@code key: value} 를 이름 붙은 인자로 읽는다.
 */
final class PhpAttrs {

  private static final Pattern DOC_TAG = Pattern.compile("@([A-Z][\\w\\\\]*)\\s*\\(");

  private PhpAttrs() {}

  /** {@code #[} 위치 open 부터 짝 {@code ]} 위치 close 까지. */
  static List<Attr> attrs(List<Tok> t, int open, int close, Names names) {
    List<Attr> out = new ArrayList<>();
    for (int[] r : PhpToks.split(t, open + 1, close)) {
      if (r[0] >= r[1] || !t.get(r[0]).name()) {
        continue;
      }
      String name = names.resolve(t.get(r[0]).text());
      List<Arg> args = List.of();
      int p = r[0] + 1;
      if (p < r[1] && t.get(p).is("(")) {
        args = args(t, p, PhpToks.close(t, p), names);
      }
      out.add(new Attr(name == null ? t.get(r[0]).text() : name, args, t.get(r[0]).line()));
    }
    return out;
  }

  /** 괄호 안 인자({@code name: v}·{@code name=v}·위치 인자). */
  static List<Arg> args(List<Tok> t, int open, int close, Names names) {
    List<Arg> out = new ArrayList<>();
    for (int[] r : PhpToks.split(t, open + 1, close)) {
      int s = r[0];
      String name = null;
      if (r[1] - s >= 2
          && (t.get(s).name() || t.get(s).kind() == PhpLexer.Kind.STRING)
          && (t.get(s + 1).is(":") || t.get(s + 1).is("="))) {
        name = t.get(s).text();
        s += 2;
      }
      List<String> classes = new ArrayList<>();
      for (int k = s; k + 2 < r[1]; k++) {
        if (t.get(k).name() && t.get(k + 1).is("::") && t.get(k + 2).word("class")) {
          classes.add(names.resolve(t.get(k).text()));
        }
      }
      // 문서 주석의 repositoryClass="App\Repository\X" 처럼 문자열로 적은 클래스
      List<Tok> toks = t.subList(s, Math.max(s, r[1]));
      out.add(new Arg(name, toks, classes));
    }
    return out;
  }

  /** 문서 주석 안 표식들. */
  static List<Attr> doc(Tok doc, Names names) {
    List<Attr> out = new ArrayList<>();
    String text = doc.text();
    Matcher m = DOC_TAG.matcher(text);
    while (m.find()) {
      int open = m.end() - 1;
      int close = balanced(text, open);
      String inner = text.substring(open + 1, close).replaceAll("(?m)^\\s*\\*", " ");
      List<Tok> toks = PhpLexer.tokens("<?php (" + brackets(inner) + ")");
      List<Arg> args = toks.isEmpty() ? List.of() : args(toks, 0, PhpToks.close(toks, 0), names);
      String name = names.resolve(m.group(1));
      int line =
          doc.line() + (int) text.substring(0, m.start()).chars().filter(c -> c == '\n').count();
      out.add(new Attr(name == null ? m.group(1) : name, args, line));
      m.region(close, text.length());
    }
    return out;
  }

  /** 주석 배열 {@code {"GET"}} → {@code ["GET"]}(따옴표 안은 그대로). */
  private static String brackets(String s) {
    StringBuilder sb = new StringBuilder(s.length());
    boolean quote = false;
    for (char c : s.toCharArray()) {
      if (c == '"') {
        quote = !quote;
      }
      sb.append(quote ? c : c == '{' ? '[' : c == '}' ? ']' : c);
    }
    return sb.toString();
  }

  private static int balanced(String s, int open) {
    int depth = 0;
    boolean quote = false;
    for (int k = open; k < s.length(); k++) {
      char c = s.charAt(k);
      if (c == '"') {
        quote = !quote;
      } else if (!quote && c == '(') {
        depth++;
      } else if (!quote && c == ')' && --depth == 0) {
        return k;
      }
    }
    return s.length();
  }
}
