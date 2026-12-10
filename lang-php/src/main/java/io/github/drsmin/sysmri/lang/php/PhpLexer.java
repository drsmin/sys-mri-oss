package io.github.drsmin.sysmri.lang.php;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * PHP 소스 → 토큰(D-142). {@code <?php ... ?>} 밖의 HTML 은 버리고({@code <?=} 은 코드로), 주석은 버리되 문서 주석({@code
 * /**})은 남긴다(옛 Symfony {@code @Route} 주석). 문자열은 한 토큰이고, 큰따옴표·heredoc 안 변수 보간은 {@code :p} 로 바꾸고
 * {@code interp} 를 켠다. 문법 오류에 관대하다: 닫히지 않은 문자열·주석은 파일 끝에서 끊는다.
 */
final class PhpLexer {

  /** 토큰 종류. */
  enum Kind {
    NAME,
    VAR,
    NUMBER,
    STRING,
    OP,
    DOC
  }

  /**
   * 토큰 하나.
   *
   * @param kind 종류
   * @param text 원문(문자열이면 따옴표 안 내용, 변수면 {@code $} 뺀 이름)
   * @param line 줄(1부터)
   * @param interp 보간한 문자열인가(문자열만)
   */
  record Tok(Kind kind, String text, int line, boolean interp) {
    boolean is(String s) {
      return text.equals(s) && (kind == Kind.OP || kind == Kind.NAME);
    }

    boolean name() {
      return kind == Kind.NAME;
    }

    /** 대소문자 없이 같은 이름인가(PHP 낱말·함수 이름은 대소문자를 가리지 않는다). */
    boolean word(String s) {
      return kind == Kind.NAME && text.equalsIgnoreCase(s);
    }
  }

  private static final String[] OPS = {
    "<=>", "===", "!==", "??=", "?->", "...", "**=", "<<=", ">>=", "->", "::", "=>", "==", "!=",
    "<>", "<=", ">=", "&&", "||", "++", "--", ".=", "+=", "-=", "*=", "/=", "%=", "|=", "&=", "^=",
    "??", "**", "<<", ">>", "#["
  };

  /** 보간 자리: {@code {$...}}·{@code ${...}}·{@code $x->y}·{@code $x[...]}·{@code $x}. */
  private static final Pattern INTERP =
      Pattern.compile("\\{\\$[^}]*}|\\$\\{[^}]*}|\\$[A-Za-z_]\\w*(?:->[A-Za-z_]\\w*|\\[[^\\]]*])?");

  private final String s;
  private int i;
  private int line = 1;
  private final List<Tok> out = new ArrayList<>();

  private PhpLexer(String s) {
    this.s = s;
  }

  static List<Tok> tokens(String src) {
    PhpLexer lx = new PhpLexer(src.startsWith("﻿") ? src.substring(1) : src);
    lx.html();
    return List.copyOf(lx.out);
  }

  /** 코드 밖(HTML): 다음 {@code <?php}·{@code <?=}·{@code <?} 까지 건너뛴다. */
  private void html() {
    while (i < s.length()) {
      int open = s.indexOf("<?", i);
      if (open < 0) {
        count(i, s.length());
        return;
      }
      count(i, open);
      i = open + 2;
      if (s.regionMatches(true, i, "php", 0, 3)) {
        i += 3;
      } else if (i < s.length() && s.charAt(i) == '=') {
        i++;
        out.add(new Tok(Kind.NAME, "echo", line, false));
      }
      code();
    }
  }

  private void count(int from, int to) {
    for (int k = from; k < to; k++) {
      if (s.charAt(k) == '\n') {
        line++;
      }
    }
  }

  /** 코드 구간: {@code ?>} 나 파일 끝까지. */
  private void code() {
    while (i < s.length()) {
      char c = s.charAt(i);
      if (c == '\n') {
        line++;
        i++;
      } else if (Character.isWhitespace(c)) {
        i++;
      } else if (s.startsWith("?>", i)) {
        i += 2;
        out.add(new Tok(Kind.OP, ";", line, false));
        return;
      } else {
        token(c);
      }
    }
  }

  private void token(char c) {
    if (s.startsWith("//", i) || c == '#' && !s.startsWith("#[", i)) {
      lineComment();
    } else if (s.startsWith("/*", i)) {
      blockComment();
    } else if (c == '$' && startsIdent(i + 1)) {
      variable();
    } else {
      literal(c);
    }
  }

  private void literal(char c) {
    if (identStart(c) || c == '\\' && startsIdent(i + 1)) {
      name();
    } else if (Character.isDigit(c)) {
      number();
    } else if (c == '\'' || c == '"' || c == '`') {
      quoted(c);
    } else if (s.startsWith("<<<", i)) {
      heredoc();
    } else {
      op();
    }
  }

  private boolean startsIdent(int k) {
    return k < s.length() && identStart(s.charAt(k));
  }

  private void variable() {
    int st = ++i;
    while (i < s.length() && identPart(s.charAt(i))) {
      i++;
    }
    out.add(new Tok(Kind.VAR, s.substring(st, i), line, false));
  }

  private void number() {
    int st = i;
    while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '.')) {
      i++;
    }
    out.add(new Tok(Kind.NUMBER, s.substring(st, i), line, false));
  }

  private void lineComment() {
    while (i < s.length() && s.charAt(i) != '\n' && !s.startsWith("?>", i)) {
      i++;
    }
  }

  private void blockComment() {
    int end = s.indexOf("*/", i + 2);
    int stop = end < 0 ? s.length() : end + 2;
    int at = line;
    boolean doc = s.startsWith("/**", i) && !s.startsWith("/**/", i);
    String body = s.substring(i, stop);
    count(i, stop);
    i = stop;
    if (doc) {
      out.add(new Tok(Kind.DOC, body, at, false));
    }
  }

  private void name() {
    int st = i;
    i++;
    while (i < s.length()
        && (identPart(s.charAt(i))
            || s.charAt(i) == '\\' && i + 1 < s.length() && identStart(s.charAt(i + 1)))) {
      i++;
    }
    out.add(new Tok(Kind.NAME, s.substring(st, i), line, false));
  }

  private void op() {
    for (String o : OPS) {
      if (s.startsWith(o, i)) {
        out.add(new Tok(Kind.OP, o, line, false));
        i += o.length();
        return;
      }
    }
    out.add(new Tok(Kind.OP, String.valueOf(s.charAt(i)), line, false));
    i++;
  }

  private void quoted(char q) {
    int at = line;
    StringBuilder sb = new StringBuilder();
    i++;
    while (i < s.length() && s.charAt(i) != q) {
      char c = s.charAt(i);
      if (c == '\\' && i + 1 < s.length()) {
        char n = s.charAt(i + 1);
        sb.append(q == '\'' && n != '\'' && n != '\\' ? "\\" + n : String.valueOf(n));
        i += 2;
        continue;
      }
      if (c == '\n') {
        line++;
      }
      sb.append(c);
      i++;
    }
    i = Math.min(s.length(), i + 1);
    add(sb.toString(), q != '\'', at);
  }

  private void add(String text, boolean interpolates, int at) {
    if (!interpolates) {
      out.add(new Tok(Kind.STRING, text, at, false));
      return;
    }
    String replaced = INTERP.matcher(text).replaceAll(":p");
    out.add(new Tok(Kind.STRING, replaced, at, !replaced.equals(text)));
  }

  /** {@code <<<ID}·{@code <<<"ID"}(보간)·{@code <<<'ID'}(nowdoc). 닫는 줄은 들여쓰기 뒤 ID. */
  private void heredoc() {
    int at = line;
    int k = i + 3;
    while (k < s.length() && (s.charAt(k) == ' ' || s.charAt(k) == '\t')) {
      k++;
    }
    boolean nowdoc = k < s.length() && s.charAt(k) == '\'';
    int idStart = k < s.length() && (s.charAt(k) == '\'' || s.charAt(k) == '"') ? k + 1 : k;
    int idEnd = idStart;
    while (idEnd < s.length() && identPart(s.charAt(idEnd))) {
      idEnd++;
    }
    heredocBody(at, nowdoc, idStart, idEnd);
  }

  private void heredocBody(int at, boolean nowdoc, int idStart, int idEnd) {
    if (idEnd == idStart) {
      op();
      return;
    }
    String id = s.substring(idStart, idEnd);
    int bodyStart = s.indexOf('\n', idEnd);
    if (bodyStart < 0) {
      i = s.length();
      return;
    }
    Pattern close = Pattern.compile("(?m)^[ \\t]*" + Pattern.quote(id) + "\\b");
    java.util.regex.Matcher m = close.matcher(s);
    boolean found = m.find(bodyStart + 1);
    int end = found ? m.start() : s.length();
    String body = s.substring(Math.min(bodyStart + 1, end), end).stripTrailing();
    count(i, end);
    i = found ? m.end() : s.length();
    add(body, !nowdoc, at);
  }

  private static boolean identStart(char c) {
    return Character.isLetter(c) || c == '_' || c > 0x7f;
  }

  private static boolean identPart(char c) {
    return Character.isLetterOrDigit(c) || c == '_' || c > 0x7f;
  }
}
