package io.github.drsmin.sysmri.core.vuln;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** OSV JSON 읽기 전용 최소 파서(core 는 외부 라이브러리 없음 — mcp {@code Json} 의 읽기 부분과 같다). */
final class OsvJson {

  private OsvJson() {}

  static Object parse(String text) {
    Reader r = new Reader(text);
    r.ws();
    Object v = r.value();
    r.ws();
    if (r.pos != text.length()) {
      throw r.error("값 뒤에 남은 글자");
    }
    return v;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> object(Object o) {
    return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  @SuppressWarnings("unchecked")
  static List<Object> array(Object o) {
    return o instanceof List<?> l ? (List<Object>) l : List.of();
  }

  static String text(Object o) {
    return o instanceof String s ? s : "";
  }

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
