package io.github.drsmin.sysmri.lang.python;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Python 소스 → 논리 줄(D-107). 괄호 안 줄바꿈·역슬래시 잇기를 한 줄로 합치고, 주석을 버리고, 문자열(따옴표 셋 포함·접두 r/b/u/f)을 한 토큰으로
 * 읽는다. 들여쓰기는 줄마다 첫 토큰의 칸 수로 남긴다 — 블록 구조는 {@link PyFileParser} 가 이 값으로 푼다. 문법 오류에 관대하다: 닫히지 않은
 * 괄호·문자열은 파일 끝에서 끊는다(Python 2 소스도 읽는다).
 */
final class PyLexer {

  /** 토큰 종류. */
  enum Kind {
    NAME,
    NUMBER,
    STRING,
    OP
  }

  /**
   * 토큰 하나.
   *
   * @param kind 종류
   * @param text 원문(문자열이면 따옴표 안 내용)
   * @param line 줄(1부터)
   * @param fstring f-문자열인가(문자열만)
   */
  record Tok(Kind kind, String text, int line, boolean fstring) {
    boolean is(String s) {
      return text.equals(s) && kind != Kind.STRING;
    }

    boolean name() {
      return kind == Kind.NAME;
    }
  }

  /**
   * 논리 줄 하나.
   *
   * @param indent 첫 토큰의 들여쓰기 칸(탭 = 8)
   * @param line 시작 줄
   * @param toks 토큰
   */
  record Line(int indent, int line, List<Tok> toks) {
    Line {
      toks = List.copyOf(toks);
    }
  }

  private static final Set<String> OPS3 = Set.of("...", "**=", "//=", ">>=", "<<=");
  private static final Set<String> OPS2 =
      Set.of(
          "->", ":=", "==", "!=", "<=", ">=", "**", "//", "+=", "-=", "*=", "/=", "%=", "|=", "&=",
          "^=", ">>", "<<", "<>", "@=");

  private final String s;
  private int i;
  private int line = 1;
  private int depth;
  private final List<Line> out = new ArrayList<>();
  private List<Tok> cur = new ArrayList<>();
  private int curIndent;
  private int curLine;

  private PyLexer(String s) {
    this.s = s;
  }

  static List<Line> lines(String src) {
    PyLexer lx = new PyLexer(src.startsWith("﻿") ? src.substring(1) : src);
    lx.run();
    return List.copyOf(lx.out);
  }

  private void run() {
    boolean atStart = true;
    while (i < s.length()) {
      if (atStart && depth == 0 && cur.isEmpty()) {
        curIndent = indent();
        curLine = line;
        atStart = false;
        continue;
      }
      char c = s.charAt(i);
      if (c == '\n') {
        newline();
        atStart = depth == 0;
      } else if (c == '#') {
        skipComment();
      } else if (continuation()) {
        i += s.charAt(i + 1) == '\r' ? 3 : 2;
        line++;
      } else if (Character.isWhitespace(c)) {
        i++;
      } else {
        token(c);
      }
    }
    flush();
  }

  private boolean continuation() {
    return s.charAt(i) == '\\' && i + 1 < s.length() && (s.charAt(i + 1) == '\n' || cr(i + 1));
  }

  private boolean cr(int at) {
    return s.charAt(at) == '\r' && at + 1 < s.length() && s.charAt(at + 1) == '\n';
  }

  private void newline() {
    i++;
    line++;
    if (depth == 0) {
      flush();
    }
  }

  private void flush() {
    if (!cur.isEmpty()) {
      out.add(new Line(curIndent, curLine, cur));
      cur = new ArrayList<>();
    }
    depth = 0;
  }

  private int indent() {
    int col = 0;
    while (i < s.length()) {
      char c = s.charAt(i);
      if (c == ' ') {
        col++;
      } else if (c == '\t') {
        col = (col / 8 + 1) * 8;
      } else if (c != '\f' && c != '\r') {
        break;
      }
      i++;
    }
    return col;
  }

  private void skipComment() {
    while (i < s.length() && s.charAt(i) != '\n') {
      i++;
    }
  }

  private void token(char c) {
    if (Character.isLetter(c) || c == '_' || c > 127) {
      word();
    } else if (Character.isDigit(c)
        || (c == '.' && i + 1 < s.length() && Character.isDigit(s.charAt(i + 1)))) {
      int start = i;
      while (i < s.length() && numberChar(s.charAt(i))) {
        i++;
      }
      add(Kind.NUMBER, s.substring(start, i), line);
    } else if (quote(c)) {
      string(false, false);
    } else {
      op(c);
    }
  }

  private static boolean numberChar(char c) {
    return Character.isLetterOrDigit(c) || c == '.' || c == '_';
  }

  /** 이름, 또는 접두({@code f}·{@code r}·{@code b}…)가 붙은 문자열. */
  private void word() {
    int start = i;
    while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) {
      i++;
    }
    String word = s.substring(start, i);
    if (i < s.length() && quote(s.charAt(i)) && prefix(word)) {
      string(
          word.toLowerCase(java.util.Locale.ROOT).contains("f"),
          word.contains("r") || word.contains("R"));
      return;
    }
    add(Kind.NAME, word, line);
  }

  private static boolean quote(char c) {
    return c == '\'' || c == '"';
  }

  private static boolean prefix(String w) {
    return w.length() <= 2 && w.chars().allMatch(ch -> "rRbBuUfF".indexOf(ch) >= 0);
  }

  private void op(char c) {
    String three = i + 3 <= s.length() ? s.substring(i, i + 3) : "";
    String two = i + 2 <= s.length() ? s.substring(i, i + 2) : "";
    String t = OPS3.contains(three) ? three : OPS2.contains(two) ? two : String.valueOf(c);
    if ("([{".contains(t)) {
      depth++;
    } else if (")]}".contains(t) && depth > 0) {
      depth--;
    }
    i += t.length();
    add(Kind.OP, t, line);
  }

  private void string(boolean fstring, boolean raw) {
    char q = s.charAt(i);
    boolean triple = tripleAt(i, q);
    int startLine = line;
    i += triple ? 3 : 1;
    StringBuilder sb = new StringBuilder();
    while (i < s.length()) {
      char c = s.charAt(i);
      if (c == '\\' && i + 1 < s.length()) {
        escaped(sb, raw);
      } else if (c == q && (!triple || tripleAt(i, q))) {
        i += triple ? 3 : 1;
        break;
      } else if (c == '\n' && !triple) {
        break; // 닫히지 않은 한 줄 문자열: 줄 끝에서 끊는다
      } else {
        line += c == '\n' ? 1 : 0;
        sb.append(c);
        i++;
      }
    }
    add(Kind.STRING, sb.toString(), startLine, fstring);
  }

  private boolean tripleAt(int at, char q) {
    return at + 2 < s.length() && s.charAt(at + 1) == q && s.charAt(at + 2) == q;
  }

  private void escaped(StringBuilder sb, boolean raw) {
    char n = s.charAt(i + 1);
    if (n == '\n') {
      line++;
    }
    sb.append(raw ? "\\" + n : escape(n));
    i += 2;
  }

  private static String escape(char n) {
    return switch (n) {
      case 'n' -> "\n";
      case 't' -> "\t";
      case '\n' -> "";
      default -> String.valueOf(n);
    };
  }

  private void add(Kind kind, String text, int at) {
    add(kind, text, at, false);
  }

  private void add(Kind kind, String text, int at, boolean fstring) {
    if (cur.isEmpty()) {
      curLine = at;
    }
    cur.add(new Tok(kind, text, at, fstring));
  }
}
