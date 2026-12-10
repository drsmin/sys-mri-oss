package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * JavaScript·TypeScript·JSX 토크나이저(D-111). 외부 Node 없이 Java 로 읽는다. 주석은 버리고, 문자열·템플릿 문자열·정규식은 한 토큰으로,
 * JSX 는 태그 이름·속성 이름·{@code { 식 }} 만 남기고 글자 내용은 버린다. 정규식과 나눗셈, JSX 와 비교·제네릭은 앞 토큰으로 가른다 (식 자리면
 * 정규식·JSX). {@code .ts} 는 JSX 를 쓰지 않는다({@code <T>x} 형 변환과 겹친다).
 *
 * <p>어떤 입력에도 예외를 내지 않는다 — 문법이 깨진 파일은 읽은 데까지 토큰을 낸다(레거시 화면 JS 가 분석 실패로 쌓이지 않게).
 */
final class JsLexer {

  /** 이 낱말 뒤는 식 자리(정규식·JSX 가 올 수 있다). */
  private static final Set<String> EXPR_KEYWORDS =
      Set.of(
          "return",
          "typeof",
          "case",
          "do",
          "else",
          "in",
          "of",
          "new",
          "delete",
          "void",
          "throw",
          "yield",
          "await",
          "instanceof",
          "export",
          "default",
          "extends");

  private static final String[] PUNCTS = {
    ">>>=", "...", "===", "!==", "**=", "<<=", ">>=", ">>>", "&&=", "||=", "??=", "=>", "==", "!=",
    "<=", ">=", "&&", "||", "??", "?.", "++", "--", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=",
    "**", "<<", ">>"
  };

  private final String src;
  private final boolean jsx;
  private final List<JsToken> out = new ArrayList<>();
  private int pos;
  private int line = 1;
  private int lastLine;

  private JsLexer(String src, boolean jsx) {
    this.src = src;
    this.jsx = jsx;
  }

  /** 파일 전체 토큰. {@code jsx} 가 거짓이면 JSX 를 읽지 않는다({@code .ts}). */
  static List<JsToken> lex(String src, boolean jsx) {
    JsLexer l = new JsLexer(src, jsx);
    try {
      l.code(false);
    } catch (RuntimeException e) {
      // 깨진 입력: 읽은 데까지만 쓴다
    }
    return l.out;
  }

  private void add(Kind kind, String text, int at) {
    out.add(new JsToken(kind, text, at, at != lastLine && !out.isEmpty()));
    lastLine = at;
  }

  private char peek(int ahead) {
    int i = pos + ahead;
    return i < src.length() ? src.charAt(i) : '\0';
  }

  private boolean more() {
    return pos < src.length();
  }

  private void advance() {
    if (src.charAt(pos) == '\n') {
      line++;
    }
    pos++;
  }

  /** 일반 코드. {@code stopAtBrace} 면 짝이 안 맞는 {@code }} 앞에서 멈춘다(템플릿 {@code ${}}·JSX {@code {}} 안). */
  private void code(boolean stopAtBrace) {
    int depth = 0;
    while (more()) {
      char c = src.charAt(pos);
      if (c == '{') {
        depth++;
        punct("{");
      } else if (c == '}') {
        if (stopAtBrace && depth == 0) {
          return;
        }
        depth--;
        punct("}");
      } else if (!skip(c)) {
        token(c);
      }
    }
  }

  /** 공백·주석·#! 줄을 건너뛰었으면 true. */
  private boolean skip(char c) {
    if (SPACE.indexOf(c) >= 0) {
      advance();
    } else if (lineComment(c)) {
      while (more() && src.charAt(pos) != '\n') {
        pos++;
      }
    } else if (c == '/' && peek(1) == '*') {
      pos += 2;
      while (more() && !(src.charAt(pos) == '*' && peek(1) == '/')) {
        advance();
      }
      pos = Math.min(src.length(), pos + 2);
    } else {
      return false;
    }
    return true;
  }

  private boolean lineComment(char c) {
    return c == '/' && peek(1) == '/' || c == '#' && pos == 0 && peek(1) == '!';
  }

  private static final String SPACE = "\n \t\r\f\u00a0\ufeff";

  private void token(char c) {
    if (c == '"' || c == '\'') {
      string(c);
    } else if (c == '`') {
      template();
    } else if (Character.isDigit(c) || (c == '.' && Character.isDigit(peek(1)))) {
      number();
    } else if (Character.isJavaIdentifierStart(c) || c == '#' || c == '@') {
      ident();
    } else {
      other(c);
    }
  }

  private void other(char c) {
    if (c == '/' && exprPosition()) {
      regex();
    } else if (c == '<' && jsx && exprPosition() && jsxStart()) {
      element();
    } else {
      operator();
    }
  }

  private void punct(String p) {
    add(Kind.PUNCT, p, line);
    pos += p.length();
  }

  private void operator() {
    for (String p : PUNCTS) {
      if (src.startsWith(p, pos)) {
        if (p.equals("?.") && Character.isDigit(peek(2))) {
          break; // a?.5:b
        }
        punct(p);
        return;
      }
    }
    punct(String.valueOf(src.charAt(pos)));
  }

  /** 앞 토큰으로 보아 식이 올 자리인가. */
  private boolean exprPosition() {
    if (out.isEmpty()) {
      return true;
    }
    JsToken t = out.get(out.size() - 1);
    return switch (t.kind()) {
      case IDENT -> EXPR_KEYWORDS.contains(t.text());
      case STRING, TEMPLATE, NUMBER, REGEX -> false;
      case JSX_OPEN, JSX_ATTR, JSX_END -> false;
      case PUNCT ->
          !(t.text().equals(")")
              || t.text().equals("]")
              || t.text().equals("}")
              || t.text().equals("++")
              || t.text().equals("--"));
    };
  }

  /**
   * {@code <} 뒤가 JSX 요소인가({@code <Foo}·{@code <div}·{@code <>}). 제네릭 화살표 {@code <T,>}·{@code <T
   * extends X>} 는 아니다.
   */
  private boolean jsxStart() {
    char n = peek(1);
    if (n == '>') {
      return true;
    }
    if (!Character.isJavaIdentifierStart(n)) {
      return false;
    }
    int i = pos + 1;
    while (i < src.length()
        && (Character.isJavaIdentifierPart(src.charAt(i)) || ".-:".indexOf(src.charAt(i)) >= 0)) {
      i++;
    }
    while (i < src.length() && Character.isWhitespace(src.charAt(i))) {
      i++;
    }
    return !(i < src.length() && src.charAt(i) == ',') && !src.startsWith("extends ", i);
  }

  private void string(char q) {
    int at = line;
    pos++;
    StringBuilder sb = new StringBuilder();
    while (more() && src.charAt(pos) != q) {
      char c = src.charAt(pos);
      if (c == '\\' && pos + 1 < src.length()) {
        char e = src.charAt(pos + 1);
        sb.append(e == 'n' ? '\n' : e == 't' ? '\t' : e);
        if (e == '\n') {
          line++;
        }
        pos += 2;
        continue;
      }
      if (c == '\n') {
        break; // 닫히지 않은 문자열
      }
      sb.append(c);
      pos++;
    }
    pos = Math.min(src.length(), pos + 1);
    add(Kind.STRING, sb.toString(), at);
  }

  /** 템플릿 문자열: 값은 {@code ${식}} 을 {@code {식}} 으로. 식 안 토큰은 템플릿 토큰 뒤에 이어 낸다(호출을 놓치지 않게). */
  private void template() {
    int at = line;
    int slot = out.size();
    boolean nl = at != lastLine && slot > 0;
    pos++;
    StringBuilder sb = new StringBuilder();
    List<JsToken> inner = new ArrayList<>();
    while (more() && src.charAt(pos) != '`') {
      char c = src.charAt(pos);
      if (c == '\\' && pos + 1 < src.length()) {
        sb.append(src.charAt(pos + 1));
        pos += 2;
        continue;
      }
      if (c == '$' && peek(1) == '{') {
        pos += 2;
        int start = pos;
        int before = out.size();
        code(true);
        sb.append('{')
            .append(src.substring(start, Math.min(pos, src.length())).strip())
            .append('}');
        inner.addAll(out.subList(before, out.size()));
        out.subList(before, out.size()).clear();
        pos = Math.min(src.length(), pos + 1);
        continue;
      }
      advance();
      sb.append(c);
    }
    pos = Math.min(src.length(), pos + 1);
    out.add(slot, new JsToken(Kind.TEMPLATE, sb.toString(), at, nl));
    lastLine = line;
    if (!inner.isEmpty()) {
      // 식 토큰은 괄호로 감싸 앞뒤 토큰과 섞이지 않게 한다(인자 자리 계산을 흐트리지 않도록 템플릿 뒤 한 덩어리)
      out.add(new JsToken(Kind.PUNCT, "${", at, false));
      out.addAll(inner);
      out.add(new JsToken(Kind.PUNCT, "}$", at, false));
    }
  }

  private void number() {
    int at = line;
    int start = pos;
    while (more()
        && (Character.isLetterOrDigit(src.charAt(pos))
            || src.charAt(pos) == '.'
            || src.charAt(pos) == '_')) {
      pos++;
    }
    add(Kind.NUMBER, src.substring(start, pos), at);
  }

  private void ident() {
    int at = line;
    int start = pos;
    pos++;
    while (more() && (Character.isJavaIdentifierPart(src.charAt(pos)))) {
      pos++;
    }
    add(Kind.IDENT, src.substring(start, pos), at);
  }

  private void regex() {
    int at = line;
    int start = pos;
    pos++;
    boolean klass = false;
    while (more()) {
      char c = src.charAt(pos);
      if (c == '\\') {
        pos += 2;
        continue;
      }
      if (c == '\n') {
        break;
      }
      if (c == '[') {
        klass = true;
      } else if (c == ']') {
        klass = false;
      } else if (c == '/' && !klass) {
        pos++;
        break;
      }
      pos++;
    }
    while (more() && Character.isLetter(src.charAt(pos))) {
      pos++;
    }
    add(Kind.REGEX, src.substring(start, Math.min(pos, src.length())), at);
  }

  // ---- JSX ----

  /** {@code <} 에서 요소 하나 끝까지. */
  private void element() {
    int at = line;
    pos++;
    if (peek(0) == '>') {
      pos++;
      add(Kind.JSX_OPEN, "", at);
      children();
      return;
    }
    add(Kind.JSX_OPEN, name("-:."), at);
    skipTypeArgs();
    while (more()) {
      skipSpace();
      char c = peek(0);
      if (c == '/' && peek(1) == '>') {
        pos += 2;
        add(Kind.JSX_END, "", line);
        return;
      }
      if (c == '>') {
        pos++;
        children();
        return;
      }
      attribute(c);
    }
  }

  /** 이름 글자({@code extra} 의 글자도 이름에 든다). */
  private String name(String extra) {
    int start = pos;
    while (more()
        && (Character.isJavaIdentifierPart(src.charAt(pos))
            || extra.indexOf(src.charAt(pos)) >= 0)) {
      pos++;
    }
    return src.substring(start, pos);
  }

  private void attribute(char c) {
    if (c == '{') {
      container();
    } else if (Character.isJavaIdentifierStart(c)) {
      add(Kind.JSX_ATTR, name("-:"), line);
      skipSpace();
      if (peek(0) == '=') {
        pos++;
        skipSpace();
        attrValue(peek(0));
      }
    } else if (!skip(c)) {
      advance(); // 깨진 속성: 한 글자씩 넘긴다
    }
  }

  private void attrValue(char v) {
    if (v == '"' || v == '\'') {
      jsxString(v);
    } else if (v == '{') {
      container();
    } else if (v == '<') {
      element();
    }
  }

  private void skipTypeArgs() {
    if (peek(0) == '<') {
      int d = 0;
      while (more()) {
        char c = src.charAt(pos);
        advance();
        if (c == '<') {
          d++;
        } else if (c == '>' && --d == 0) {
          return;
        }
      }
    }
  }

  /** JSX 속성 문자열(역슬래시 이스케이프 없음). */
  private void jsxString(char q) {
    int at = line;
    pos++;
    int start = pos;
    while (more() && src.charAt(pos) != q) {
      advance();
    }
    add(Kind.STRING, src.substring(start, Math.min(pos, src.length())), at);
    pos = Math.min(src.length(), pos + 1);
  }

  /** {@code { 식 }}. */
  private void container() {
    add(Kind.PUNCT, "{", line);
    pos++;
    code(true);
    if (more()) {
      add(Kind.PUNCT, "}", line);
      pos++;
    }
  }

  /** 자식: 글자는 버리고 요소·식만. 닫는 태그에서 끝. */
  private void children() {
    while (more()) {
      char c = src.charAt(pos);
      if (c == '<' && peek(1) == '/') {
        while (more() && src.charAt(pos) != '>') {
          advance();
        }
        pos = Math.min(src.length(), pos + 1);
        add(Kind.JSX_END, "", line);
        return;
      }
      if (c == '<') {
        element();
      } else if (c == '{') {
        container();
      } else {
        advance();
      }
    }
  }

  private void skipSpace() {
    while (more() && Character.isWhitespace(src.charAt(pos))) {
      advance();
    }
  }
}
