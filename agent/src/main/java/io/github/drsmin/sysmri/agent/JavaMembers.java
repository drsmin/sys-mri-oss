package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Java 원문에서 클래스 본문·메서드 원문을 잘라 낸다(직렬화 쌍둥이가 원본 직렬화 메서드를 그대로 옮길 때, D-052). 파서가 아니라 주석·문자열·문자 리터럴을 건너뛰며
 * 중괄호 깊이를 세는 정도 — 클래스 본문 바로 아래(깊이 1)의 메서드 머리만 본다.
 */
final class JavaMembers {

  private JavaMembers() {}

  /** 중괄호 깊이(주석·리터럴 안은 -1). {@code depth[i]} 는 i 번째 글자 앞의 깊이. */
  static int[] depths(String s) {
    int[] d = new int[s.length() + 1];
    int depth = 0;
    int i = 0;
    while (i < s.length()) {
      char c = s.charAt(i);
      int skip = skip(s, i);
      if (skip > i) {
        for (int k = i; k < skip; k++) {
          d[k] = -1;
        }
        i = skip;
        continue;
      }
      d[i] = depth;
      if (c == '{') {
        depth++;
      } else if (c == '}') {
        depth--;
      }
      i++;
    }
    d[s.length()] = depth;
    return d;
  }

  /** i 에서 주석·문자열·문자 리터럴이 시작하면 그 끝 다음 위치, 아니면 i. */
  private static int skip(String s, int i) {
    if (s.startsWith("//", i)) {
      int e = s.indexOf('\n', i);
      return e < 0 ? s.length() : e;
    }
    if (s.startsWith("/*", i)) {
      int e = s.indexOf("*/", i + 2);
      return e < 0 ? s.length() : e + 2;
    }
    if (s.startsWith("\"\"\"", i)) {
      int e = s.indexOf("\"\"\"", i + 3);
      return e < 0 ? s.length() : e + 3;
    }
    char c = s.charAt(i);
    if (c == '"' || c == '\'') {
      int k = i + 1;
      while (k < s.length() && s.charAt(k) != c) {
        k += s.charAt(k) == '\\' ? 2 : 1;
      }
      return Math.min(k + 1, s.length());
    }
    return i;
  }

  /** {@code class 이름} 본문의 [여는 중괄호 다음, 닫는 중괄호) 범위. 없으면 null. */
  static int[] classBody(String s, String simple) {
    int[] d = depths(s);
    Matcher m = Pattern.compile("\\b(class|enum)\\s+" + Pattern.quote(simple) + "\\b").matcher(s);
    while (m.find()) {
      if (d[m.start()] < 0) {
        continue;
      }
      int open = m.end();
      while (open < s.length() && (s.charAt(open) != '{' || d[open] < 0)) {
        open++;
      }
      if (open >= s.length()) {
        return null;
      }
      int close = match(s, d, open);
      return close < 0 ? null : new int[] {open + 1, close};
    }
    return null;
  }

  private static int match(String s, int[] d, int open) {
    int want = d[open];
    for (int k = open + 1; k < s.length(); k++) {
      if (s.charAt(k) == '}' && d[k] == want + 1) {
        return k;
      }
    }
    return -1;
  }

  /** 클래스 본문 바로 아래에 선언된, 이름이 {@code names} 중 하나인 메서드 원문(앞 애너테이션 포함, 원문 순서). */
  static List<String> methods(String s, String simple, List<String> names) {
    int[] body = classBody(s, simple);
    List<String> out = new ArrayList<>();
    if (body == null || names.isEmpty()) {
      return out; // 이름이 없으면 빈 대안 정규식이 모든 메서드에 맞는다
    }
    int[] d = depths(s);
    int level = d[body[0]];
    String alt = String.join("|", names.stream().map(Pattern::quote).toList());
    Matcher m =
        Pattern.compile(
                "(?m)^[ \\t]*((?:@[\\w.]+(?:\\([^)]*\\))?\\s+)*)[\\w\\s<>\\[\\],.?]*?\\b("
                    + alt
                    + ")\\s*\\(")
            .matcher(s);
    m.region(body[0], body[1]);
    while (m.find()) {
      if (d[m.start(2)] != level) {
        continue;
      }
      int open = m.end();
      while (open < body[1] && (d[open] < 0 || (s.charAt(open) != '{' && s.charAt(open) != ';'))) {
        open++;
      }
      if (open >= body[1] || s.charAt(open) == ';') {
        continue;
      }
      int close = match(s, d, open);
      if (close < 0) {
        continue;
      }
      out.add(s.substring(m.start(), close + 1).strip());
      m.region(close + 1, body[1]);
    }
    return out;
  }

  private static final Pattern CALL = Pattern.compile("(?<![\\w.])([a-zA-Z_$][\\w$]*)\\s*\\(");
  private static final Pattern STATIC_FIELD =
      Pattern.compile(
          "(?m)^[ \\t]*((?:(?:private|protected|public|static|final)\\s+)+)[\\w<>\\[\\],.?\\s]+?\\s([a-zA-Z_$][\\w$]*)\\s*=");
  private static final Set<String> NOT_CALLS =
      Set.of(
          "if",
          "for",
          "while",
          "switch",
          "catch",
          "return",
          "new",
          "synchronized",
          "super",
          "this");

  /**
   * {@code roots} 메서드 원문이 부르는 같은 클래스 메서드를 따라가 모은다(D-053: 직렬화 메서드의 도우미). 원문 순서, {@code roots} 는 빼고.
   * 이름으로만 찾으니 같은 이름의 다른 클래스 메서드도 끌려올 수 있다 — 쌍둥이 컴파일·바이트 확인이 거른다.
   */
  static List<String> helpers(String s, String simple, List<String> roots) {
    Set<String> names = new java.util.LinkedHashSet<>();
    List<String> found = new ArrayList<>();
    List<String> frontier = new ArrayList<>(roots);
    while (!frontier.isEmpty()) {
      Set<String> called = new java.util.LinkedHashSet<>();
      for (String m : frontier) {
        Matcher c = CALL.matcher(m);
        while (c.find()) {
          String n = c.group(1);
          if (!NOT_CALLS.contains(n) && names.add(n)) {
            called.add(n);
          }
        }
      }
      frontier = new ArrayList<>();
      for (String m : methods(s, simple, List.copyOf(called))) {
        if (!roots.contains(m) && !found.contains(m)) {
          found.add(m);
          frontier.add(m);
        }
      }
    }
    List<String> ordered = new ArrayList<>(methods(s, simple, List.copyOf(names)));
    ordered.removeIf(m -> !found.contains(m));
    return ordered;
  }

  /** 클래스 본문 바로 아래의 정적 필드 선언 원문 중 {@code code} 가 이름을 쓰는 것({@code serialVersionUID} 는 빼고, 원문 순서). */
  static List<String> staticFieldsUsed(String s, String simple, String code) {
    int[] body = classBody(s, simple);
    List<String> out = new ArrayList<>();
    if (body == null) {
      return out;
    }
    int[] d = depths(s);
    int level = d[body[0]];
    Matcher m = STATIC_FIELD.matcher(s);
    m.region(body[0], body[1]);
    while (m.find()) {
      String name = m.group(2);
      if (d[m.start(2)] != level
          || !m.group(1).contains("static")
          || name.equals("serialVersionUID")
          || !Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(code).find()) {
        continue;
      }
      int end = m.end();
      while (end < body[1] && (s.charAt(end) != ';' || d[end] != level)) {
        end++;
      }
      if (end < body[1]) {
        out.add(s.substring(m.start(), end + 1).strip());
      }
    }
    return out;
  }
}
