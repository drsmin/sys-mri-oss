package io.github.drsmin.sysmri.lang.java;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 소스 문법으로 추정한 최소 Java 버전(FR-91). 주석·문자열을 지운 뒤 버전마다 처음 생긴 문법을 찾는다: 5(제네릭·어노테이션·향상된 for),
 * 7(다이아몬드·try-with-resources·멀티 catch), 8(람다·메서드 참조), 10(var), 14(switch 화살표), 15(텍스트 블록),
 * 16(record· instanceof 패턴), 17(sealed). 추정이라 빌드 설정(source/target)과 함께 본다 — 빌드보다 높으면 빌드 설정이 틀렸거나
 * 문법이 섞인 것이다.
 *
 * @param level 버전(예 {@code 8})
 * @param line 그 문법이 처음 나온 줄
 * @param snippet 그 줄 원문
 */
record JavaSyntax(int level, int line, String snippet) {

  private record Feature(int level, Pattern pattern) {}

  private static final List<Feature> FEATURES =
      List.of(
          new Feature(
              17,
              Pattern.compile(
                  "\\b(?:sealed|non-sealed)\\s+(?:abstract\\s+)?(?:class|interface)\\b")),
          new Feature(16, Pattern.compile("\\brecord\\s+[A-Z]\\w*\\s*[(<]")),
          new Feature(
              16, Pattern.compile("\\binstanceof\\s+[\\w.]+(?:<[^>]*>)?\\s+[a-z]\\w*\\s*[)&|]")),
          new Feature(14, Pattern.compile("\\bcase\\s+[^:;]+->")),
          new Feature(10, Pattern.compile("(?:^|[;{(]\\s*)var\\s+[a-z]\\w*\\s*[=:]")),
          new Feature(8, Pattern.compile("->|\\w::\\w")),
          new Feature(7, Pattern.compile("<>\\s*\\(|\\btry\\s*\\(|\\bcatch\\s*\\([\\w.]+\\s*\\|")),
          new Feature(
              5,
              Pattern.compile(
                  "@[A-Z]\\w*|<[A-Z]\\w*(?:\\s*,\\s*[A-Z]\\w*)*>|\\bfor\\s*\\([^;)]+:[^;)]+\\)|\\benum\\s+\\w+\\s*\\{")));

  /** 파일 하나. 아무 문법도 없으면 null. */
  static JavaSyntax of(String source) {
    String[] original = source.split("\n", -1);
    int textBlock = textBlockLine(source);
    String[] code = strip(source).split("\n", -1);
    JavaSyntax best = textBlock > 0 ? new JavaSyntax(15, textBlock, original[textBlock - 1]) : null;
    for (Feature f : FEATURES) {
      if (best != null && best.level() >= f.level()) {
        break;
      }
      for (int i = 0; i < code.length; i++) {
        if (f.pattern().matcher(code[i]).find()) {
          best = new JavaSyntax(f.level(), i + 1, original[i]);
          break;
        }
      }
    }
    return best;
  }

  /** 버전 표기(1.5 처럼 옛 표기가 익숙한 5~8 도 정수로 둔다). */
  String version() {
    return String.valueOf(level);
  }

  private static int textBlockLine(String s) {
    int i = s.indexOf("\"\"\"");
    if (i < 0) {
      return 0;
    }
    return (int) s.substring(0, i).chars().filter(c -> c == '\n').count() + 1;
  }

  /** 주석·문자열·문자 리터럴을 공백으로(줄바꿈은 남긴다). */
  static String strip(String s) {
    StringBuilder out = new StringBuilder(s.length());
    int n = s.length();
    int i = 0;
    while (i < n) {
      char c = s.charAt(i);
      char next = i + 1 < n ? s.charAt(i + 1) : '\0';
      if (c == '/' && next == '/') {
        i = blankUntil(s, i, out, "\n", false);
      } else if (c == '/' && next == '*') {
        i = blankUntil(s, i + 2, out.append("  "), "*/", true);
      } else if (c == '"' || c == '\'') {
        out.append(' ');
        i = literal(s, i + 1, c, out);
      } else {
        out.append(c);
        i++;
      }
    }
    return out.toString();
  }

  /** {@code end} 까지 공백으로. {@code consumeEnd} 면 끝 표시도 지운다. */
  private static int blankUntil(
      String s, int from, StringBuilder out, String end, boolean consumeEnd) {
    int stop = s.indexOf(end, from);
    int last = stop < 0 ? s.length() : (consumeEnd ? stop + end.length() : stop);
    for (int k = from; k < last; k++) {
      out.append(s.charAt(k) == '\n' ? '\n' : ' ');
    }
    return last;
  }

  private static int literal(String s, int from, char quote, StringBuilder out) {
    int i = from;
    while (i < s.length()) {
      char c = s.charAt(i);
      if (c == '\\') {
        out.append("  ");
        i += 2;
        continue;
      }
      if (c == quote || c == '\n') {
        out.append(c == '\n' ? '\n' : ' ');
        return i + 1;
      }
      out.append(' ');
      i++;
    }
    return i;
  }
}
