package io.github.drsmin.sysmri.lang.php;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 작은 JSON 읽개(D-111 사본, D-142). composer.json·composer.lock 용 — 주석·끝 쉼표를 받아 준다(tsconfig 는 JSONC). 값의
 * 줄 번호가 필요한 곳을 위해 객체 키의 줄을 {@link #lines} 에 남긴다(경로 {@code a/b/c} → 줄).
 */
final class PhpJson {

  private final String s;
  private int pos;
  private int line = 1;
  final Map<String, Integer> lines = new LinkedHashMap<>();
  private final boolean keepLines;

  private PhpJson(String s, boolean keepLines) {
    this.s = s;
    this.keepLines = keepLines;
  }

  /** 읽은 값(깨진 입력이면 null). */
  static Object parse(String text) {
    try {
      return new PhpJson(text, false).value("");
    } catch (RuntimeException e) {
      return null;
    }
  }

  /** 값과 키 줄 번호. */
  static PhpJson withLines(String text) {
    PhpJson j = new PhpJson(text, true);
    try {
      j.root = j.value("");
    } catch (RuntimeException e) {
      j.root = null;
    }
    return j;
  }

  Object root;

  @SuppressWarnings("unchecked")
  static Map<String, Object> obj(Object o) {
    return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  static String str(Object o) {
    return o instanceof String x ? x : null;
  }

  private void ws() {
    while (pos < s.length()) {
      char c = s.charAt(pos);
      if (c == '\n') {
        line++;
        pos++;
      } else if (Character.isWhitespace(c) || c == '\ufeff') {
        pos++;
      } else if (!comment(c)) {
        return;
      }
    }
  }

  /** {@code //}·{@code /* *}{@code /} 주석을 건너뛰었으면 참. */
  private boolean comment(char c) {
    char n = pos + 1 < s.length() ? s.charAt(pos + 1) : '\0';
    if (c != '/' || n != '/' && n != '*') {
      return false;
    }
    int e = n == '/' ? s.indexOf('\n', pos) : s.indexOf("*/", pos + 2);
    int end = e < 0 ? s.length() : n == '/' ? e : e + 2;
    for (int i = pos; i < end; i++) {
      if (s.charAt(i) == '\n') {
        line++;
      }
    }
    pos = end;
    return true;
  }

  private Object value(String at) {
    ws();
    char c = s.charAt(pos);
    if (c == '{') {
      pos++;
      return object(at);
    }
    if (c == '[') {
      pos++;
      return array(at);
    }
    if (c == '"') {
      return string();
    }
    int start = pos;
    while (pos < s.length() && ",}] \t\r\n".indexOf(s.charAt(pos)) < 0) {
      pos++;
    }
    String w = s.substring(start, pos);
    return switch (w) {
      case "true" -> Boolean.TRUE;
      case "false" -> Boolean.FALSE;
      case "null" -> null;
      default -> w;
    };
  }

  private Map<String, Object> object(String at) {
    Map<String, Object> m = new LinkedHashMap<>();
    while (true) {
      ws();
      if (s.charAt(pos) == '}') {
        pos++;
        return m;
      }
      int keyLine = line;
      String k = string();
      ws();
      pos++; // :
      String path = at.isEmpty() ? k : at + "/" + k;
      if (keepLines) {
        lines.putIfAbsent(path, keyLine);
      }
      m.put(k, value(path));
      comma();
    }
  }

  private List<Object> array(String at) {
    List<Object> l = new ArrayList<>();
    while (true) {
      ws();
      if (s.charAt(pos) == ']') {
        pos++;
        return l;
      }
      l.add(value(at + "/" + l.size())); // 배열 원소도 경로로 줄을 남긴다(composer.lock packages/3/name, D-142)
      comma();
    }
  }

  private void comma() {
    ws();
    if (s.charAt(pos) == ',') {
      pos++;
    }
  }

  private String string() {
    if (s.charAt(pos) != '"') {
      throw new IllegalStateException("문자열 아님");
    }
    pos++;
    StringBuilder sb = new StringBuilder();
    while (s.charAt(pos) != '"') {
      char c = s.charAt(pos);
      if (c == '\\') {
        char e = s.charAt(pos + 1);
        if (e == 'u') {
          sb.append((char) Integer.parseInt(s.substring(pos + 2, pos + 6), 16));
          pos += 6;
          continue;
        }
        sb.append(e == 'n' ? '\n' : e == 't' ? '\t' : e);
        pos += 2;
        continue;
      }
      sb.append(c);
      pos++;
    }
    pos++;
    return sb.toString();
  }
}
