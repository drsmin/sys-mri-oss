package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.security.SastText;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 중괄호 언어(Java·JS·TS) 파일 하나의 클래스·함수 범위(D-123). 주석·문자열을 지운 줄({@link SastText#masked})에서 {@code {} 마다 앞
 * 머리(직전 {@code ;}·{@code {}·{@code }} 뒤 글)를 보고 클래스·함수·그 밖 블록을 가른다. 익명 함수·람다는 감싼 함수 몫이다.
 */
final class QualityCurly {

  private static final Set<String> KEYWORDS =
      Set.of(
          "if",
          "for",
          "while",
          "switch",
          "catch",
          "synchronized",
          "try",
          "else",
          "do",
          "return",
          "new",
          "finally",
          "function",
          "with",
          "await",
          "typeof",
          "throw",
          "super",
          "this");

  private static final Set<String> MODIFIERS =
      Set.of(
          "async",
          "static",
          "get",
          "set",
          "public",
          "private",
          "protected",
          "readonly",
          "override",
          "abstract",
          "*");

  private static final Pattern TYPE =
      Pattern.compile("(?:^|[\\s;@])(?:class|interface|enum|record)\\s+([A-Za-z_$][\\w$]*)");

  private static final Pattern THROWS = Pattern.compile("\\)\\s*throws\\s+[\\w.$,\\s<>?\\[\\]]+$");

  private static final Pattern TS_RETURN =
      Pattern.compile("\\)\\s*:\\s*[\\w.$<>\\[\\]|,\\s?{}:]+$");

  private static final Pattern JS_FUNCTION =
      Pattern.compile("(?:^|[^\\w$.])function\\s*\\*?\\s*([\\w$]+)\\s*(?:<[^>]*>)?\\s*\\(");

  private static final Pattern JS_ASSIGN_FUNCTION =
      Pattern.compile(
          "([\\w$]+)\\s*(?::\\s*[\\w.$<>\\[\\]]+\\s*)?[=:]\\s*(?:async\\s+)?function\\b");

  /** 분기 낱말·연산자(순환 복잡도 + 1). {@code ?.}·{@code ??}·제네릭 {@code <?>}·TS {@code ?:} 는 빼고 센다. */
  static final Pattern BRANCH =
      Pattern.compile(
          "\\b(?:if|for|while|case|catch)\\b|&&|\\|\\||\\?\\?|(?<![<?])\\?(?![.?>,:)\\]])");

  private final String code;
  private final int[] starts;
  private final boolean java;
  private final List<QualityFact.Type> types = new ArrayList<>();
  private final List<QualityFact.Function> functions = new ArrayList<>();

  /** 열린 중괄호 하나. kind 0 블록 · 1 클래스 · 2 함수. */
  private static final class Frame {
    final int kind;
    final String name;
    final int line;
    final int params;
    int methods;

    Frame(int kind, String name, int line, int params) {
      this.kind = kind;
      this.name = name;
      this.line = line;
      this.params = params;
    }
  }

  /** 함수 머리 판정 결과. */
  private record Head(String name, int nameAt, int params) {}

  private QualityCurly(SastText t, boolean java) {
    StringBuilder b = new StringBuilder();
    starts = new int[t.lines()];
    for (int i = 0; i < t.lines(); i++) {
      starts[i] = b.length();
      b.append(t.masked(i)).append('\n');
    }
    this.code = b.toString();
    this.java = java;
  }

  record Result(List<QualityFact.Type> types, List<QualityFact.Function> functions) {}

  static Result scan(SastText t, boolean java) {
    QualityCurly q = new QualityCurly(t, java);
    q.run();
    q.complexity(t);
    return new Result(List.copyOf(q.types), List.copyOf(q.functions));
  }

  private int line(int index) {
    int i = Arrays.binarySearch(starts, index);
    return (i >= 0 ? i : -i - 2) + 1;
  }

  private void run() {
    Deque<Frame> stack = new ArrayDeque<>();
    int boundary = -1;
    for (int i = 0; i < code.length(); i++) {
      char c = code.charAt(i);
      if (c == '{') {
        stack.push(open(code.substring(boundary + 1, i), boundary + 1, stack));
        boundary = i;
      } else if (c == '}') {
        if (!stack.isEmpty()) {
          close(stack.pop(), line(i), stack);
        }
        boundary = i;
      } else if (c == ';') {
        boundary = i;
      }
    }
    int last = Math.max(1, starts.length);
    while (!stack.isEmpty()) {
      close(stack.pop(), last, stack);
    }
  }

  private Frame open(String header, int offset, Deque<Frame> stack) {
    Frame parent = stack.peek();
    boolean inType = parent != null && parent.kind == 1;
    Matcher t = TYPE.matcher(header);
    String typeName = null;
    while (t.find()) {
      typeName = t.group(1);
    }
    String h = header.strip();
    if (typeName != null && !h.endsWith(")") && !h.endsWith("=>")) {
      return new Frame(1, typeName, line(offset + header.lastIndexOf(typeName)), 0);
    }
    Head f = java ? (inType ? callHead(header) : null) : jsHead(header, inType);
    if (f == null) {
      return new Frame(0, "", 0, 0);
    }
    return new Frame(2, f.name, line(offset + f.nameAt), f.params);
  }

  private void close(Frame f, int end, Deque<Frame> stack) {
    if (f.kind == 1) {
      types.add(new QualityFact.Type(f.name, f.line, end, f.methods));
    } else if (f.kind == 2) {
      String owner = "";
      for (Frame p : stack) {
        if (p.kind == 1) {
          owner = p.name + ".";
          if (p == stack.peek()) {
            p.methods++;
          }
          break;
        }
      }
      functions.add(new QualityFact.Function(owner + f.name, f.line, end, 1, f.params));
    }
  }

  /** {@code 이름(…)}(+ throws·TS 반환 타입)로 끝나는 머리 → 함수. 앞이 비었거나 꾸밈말·타입이어야 한다. */
  private Head callHead(String header) {
    String h = stripTail(header);
    int close = h.length() - 1;
    int open = h.endsWith(")") ? matchOpen(h, close) : -1;
    if (open < 0) {
      return null;
    }
    int e = nameEnd(h, open);
    int s = e;
    while (s > 0 && isIdent(h.charAt(s - 1))) {
      s--;
    }
    String name = h.substring(s, e);
    if (!goodName(name) || !goodPrefix(h.substring(0, s).strip())) {
      return null;
    }
    return new Head(name, s, params(h.substring(open + 1, close)));
  }

  /** 여는 괄호 앞 이름 끝(공백·제네릭 건너뜀). */
  private static int nameEnd(String h, int open) {
    int e = open;
    while (e > 0 && Character.isWhitespace(h.charAt(e - 1))) {
      e--;
    }
    return e > 0 && h.charAt(e - 1) == '>' ? skipGenerics(h, e - 1) : e;
  }

  private static boolean goodName(String name) {
    return !name.isEmpty() && !KEYWORDS.contains(name) && !Character.isDigit(name.charAt(0));
  }

  private boolean goodPrefix(String before) {
    if (before.endsWith("new") || before.endsWith(".") || before.endsWith("=")) {
      return false;
    }
    return java || jsMethodPrefix(before);
  }

  /** JS 메서드 단축(앞이 비었거나 쉼표·꾸밈말·데코레이터·접근자). */
  private static boolean jsMethodPrefix(String before) {
    if (before.isEmpty() || before.endsWith(",")) {
      return true;
    }
    String[] words = before.split("\\s+");
    String lastWord = words[words.length - 1];
    return MODIFIERS.contains(lastWord) || lastWord.endsWith(")") || lastWord.startsWith("@");
  }

  /** 끝의 throws·TS 반환 타입을 뗀다(앞 공백은 남겨 글자 위치를 머리와 맞춘다). */
  private static String stripTail(String header) {
    String h = header.stripTrailing();
    Matcher m = THROWS.matcher(h);
    if (m.find()) {
      return h.substring(0, m.start() + 1);
    }
    m = TS_RETURN.matcher(h);
    if (m.find() && m.start() + 1 < h.length() - 1) {
      return h.substring(0, m.start() + 1);
    }
    return h;
  }

  private Head jsHead(String header, boolean inType) {
    Matcher m = JS_FUNCTION.matcher(header);
    Head named = null;
    while (m.find()) {
      int open = m.end() - 1;
      int close = matchClose(header, open);
      named =
          new Head(
              m.group(1), m.start(1), close < 0 ? 0 : params(header.substring(open + 1, close)));
    }
    if (named != null) {
      return named;
    }
    m = JS_ASSIGN_FUNCTION.matcher(header);
    if (m.find()) {
      int open = header.indexOf('(', m.end());
      int close = open < 0 ? -1 : matchClose(header, open);
      return new Head(
          m.group(1), m.start(1), close < 0 ? 0 : params(header.substring(open + 1, close)));
    }
    String h = header.strip();
    if (h.endsWith("=>")) {
      return arrowHead(header);
    }
    return inType || h.endsWith(")") ? callHead(header) : null;
  }

  /** {@code 이름 = (async) (…) =>} 또는 {@code 이름: x =>}. 이름 없는 화살표는 감싼 함수 몫. */
  private static Head arrowHead(String header) {
    String h = header.substring(0, header.lastIndexOf("=>")).stripTrailing();
    int params;
    int e;
    if (h.endsWith(")")) {
      int open = matchOpen(h, h.length() - 1);
      if (open < 0) {
        return null;
      }
      params = params(h.substring(open + 1, h.length() - 1));
      e = open;
    } else {
      e = h.length();
      while (e > 0 && isIdent(h.charAt(e - 1))) {
        e--;
      }
      params = 1;
    }
    String before = h.substring(0, e).stripTrailing();
    if (before.endsWith("async")) {
      before = before.substring(0, before.length() - 5).stripTrailing();
    }
    if (!before.endsWith("=") && !before.endsWith(":")) {
      return null;
    }
    before = before.substring(0, before.length() - 1).stripTrailing();
    int ne = before.length();
    int ns = ne;
    while (ns > 0 && isIdent(before.charAt(ns - 1))) {
      ns--;
    }
    String name = before.substring(ns, ne);
    if (name.isEmpty() || KEYWORDS.contains(name)) {
      return null;
    }
    return new Head(name, ns, params);
  }

  private static int skipGenerics(String h, int gt) {
    int depth = 0;
    for (int i = gt; i >= 0; i--) {
      char c = h.charAt(i);
      if (c == '>') {
        depth++;
      } else if (c == '<' && --depth == 0) {
        return i;
      }
    }
    return gt + 1;
  }

  static int matchOpen(String s, int close) {
    int depth = 0;
    for (int i = close; i >= 0; i--) {
      char c = s.charAt(i);
      if (c == ')') {
        depth++;
      } else if (c == '(' && --depth == 0) {
        return i;
      }
    }
    return -1;
  }

  static int matchClose(String s, int open) {
    int depth = 0;
    for (int i = open; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')' && --depth == 0) {
        return i;
      }
    }
    return -1;
  }

  /** 맨 위 쉼표로 나눈 매개변수 수(비면 0). */
  static int params(String inside) {
    if (inside.isBlank()) {
      return 0;
    }
    int n = 1;
    int depth = 0;
    for (char c : inside.toCharArray()) {
      depth += OPENERS.indexOf(c) >= 0 ? 1 : CLOSERS.indexOf(c) >= 0 ? -1 : 0;
      if (c == ',' && depth == 0) {
        n++;
      }
    }
    return n;
  }

  private static final String OPENERS = "(<[{";
  private static final String CLOSERS = ")>]}";

  private static boolean isIdent(char c) {
    return Character.isLetterOrDigit(c) || c == '_' || c == '$';
  }

  private void complexity(SastText t) {
    List<QualityFact.Function> own =
        QualityFact.Function.own(functions, (a, b) -> branches(t, a, b));
    functions.clear();
    functions.addAll(own);
  }

  /** 줄 범위(1부터, 끝 포함)의 분기 수. */
  static int branches(SastText t, int from, int to) {
    int n = 0;
    for (int i = Math.max(0, from - 1); i < Math.min(t.lines(), to); i++) {
      Matcher m = BRANCH.matcher(t.masked(i));
      while (m.find()) {
        n++;
      }
    }
    return n;
  }
}
