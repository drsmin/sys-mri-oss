package io.github.drsmin.sysmri.mcp;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 외부 라이브러리 없는 최소 JSON(D-020). 쓰기는 문자열·수·불·null·Map·Collection, 읽기는 객체 → {@link LinkedHashMap}, 배열 →
 * {@link List}, 수 → {@link Long} 또는 {@link Double}. 키 순서는 넘긴(읽은) 순서.
 */
public final class Json {

  private Json() {}

  /** 값을 한 줄 JSON 으로 쓴다. */
  public static String write(Object value) {
    StringBuilder out = new StringBuilder();
    write(out, value);
    return out.toString();
  }

  /**
   * JSON 한 개를 읽는다.
   *
   * @throws IllegalArgumentException 형식이 틀렸다
   */
  public static Object parse(String text) {
    Reader r = new Reader(text);
    r.ws();
    Object v = r.value();
    r.ws();
    if (r.pos != text.length()) {
      throw r.error("값 뒤에 남은 문자");
    }
    return v;
  }

  private static void write(StringBuilder out, Object v) {
    if (v == null) {
      out.append("null");
    } else if (v instanceof Number || v instanceof Boolean) {
      out.append(v);
    } else if (v instanceof Map<?, ?> m) {
      out.append('{');
      boolean first = true;
      for (Map.Entry<?, ?> e : m.entrySet()) {
        out.append(first ? "" : ",");
        first = false;
        string(out, String.valueOf(e.getKey()));
        out.append(':');
        write(out, e.getValue());
      }
      out.append('}');
    } else if (v instanceof Collection<?> c) {
      out.append('[');
      boolean first = true;
      for (Object o : c) {
        out.append(first ? "" : ",");
        first = false;
        write(out, o);
      }
      out.append(']');
    } else {
      string(out, v.toString());
    }
  }

  private static void string(StringBuilder out, String s) {
    out.append('"');
    for (char c : s.toCharArray()) {
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    out.append('"');
  }

  /** 재귀 하강 읽기. */
  private static final class Reader {
    private final String s;
    private int pos;

    Reader(String s) {
      this.s = s;
    }

    IllegalArgumentException error(String what) {
      return new IllegalArgumentException("JSON 오류(" + pos + "번째 문자): " + what);
    }

    void ws() {
      while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
        pos++;
      }
    }

    char peek() {
      if (pos >= s.length()) {
        throw error("예상치 못한 끝");
      }
      return s.charAt(pos);
    }

    void expect(String word) {
      if (!s.startsWith(word, pos)) {
        throw error(word + " 이(가) 와야 한다");
      }
      pos += word.length();
    }

    Object value() {
      char c = peek();
      return switch (c) {
        case '{' -> object();
        case '[' -> array();
        case '"' -> string();
        case 't' -> literal("true", Boolean.TRUE);
        case 'f' -> literal("false", Boolean.FALSE);
        case 'n' -> literal("null", null);
        default -> number();
      };
    }

    Object literal(String word, Object v) {
      expect(word);
      return v;
    }

    Map<String, Object> object() {
      expect("{");
      Map<String, Object> m = new LinkedHashMap<>();
      ws();
      if (peek() == '}') {
        pos++;
        return m;
      }
      while (true) {
        ws();
        String key = string();
        ws();
        expect(":");
        ws();
        m.put(key, value());
        ws();
        if (peek() == ',') {
          pos++;
        } else {
          expect("}");
          return m;
        }
      }
    }

    List<Object> array() {
      expect("[");
      List<Object> list = new ArrayList<>();
      ws();
      if (peek() == ']') {
        pos++;
        return list;
      }
      while (true) {
        ws();
        list.add(value());
        ws();
        if (peek() == ',') {
          pos++;
        } else {
          expect("]");
          return list;
        }
      }
    }

    String string() {
      expect("\"");
      StringBuilder out = new StringBuilder();
      while (true) {
        char c = peek();
        pos++;
        if (c == '"') {
          return out.toString();
        }
        if (c == '\\') {
          out.append(escape());
        } else {
          out.append(c);
        }
      }
    }

    char escape() {
      char e = peek();
      pos++;
      return switch (e) {
        case 'n' -> '\n';
        case 'r' -> '\r';
        case 't' -> '\t';
        case 'b' -> '\b';
        case 'f' -> '\f';
        case 'u' -> unicode();
        case '"', '\\', '/' -> e;
        default -> throw error("모르는 이스케이프 \\" + e);
      };
    }

    char unicode() {
      if (pos + 4 > s.length()) {
        throw error("\\u 뒤 16진수 4자리");
      }
      try {
        char c = (char) Integer.parseInt(s.substring(pos, pos + 4), 16);
        pos += 4;
        return c;
      } catch (NumberFormatException ex) {
        throw error("\\u 뒤 16진수 4자리");
      }
    }

    Number number() {
      int start = pos;
      while (pos < s.length() && "+-0123456789.eE".indexOf(s.charAt(pos)) >= 0) {
        pos++;
      }
      String t = s.substring(start, pos);
      if (t.isEmpty()) {
        throw error("값이 와야 한다");
      }
      try {
        if (t.contains(".") || t.contains("e") || t.contains("E")) {
          return Double.parseDouble(t);
        }
        return Long.parseLong(t);
      } catch (NumberFormatException ex) {
        throw error("수 형식: " + t);
      }
    }
  }
}
