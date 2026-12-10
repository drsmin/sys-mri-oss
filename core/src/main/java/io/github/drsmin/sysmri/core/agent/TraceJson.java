package io.github.drsmin.sysmri.core.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 트레이스 JSON 최소 파서·쓰기(core 는 외부 라이브러리 없음 — vuln {@code OsvJson} 과 같다). 코드 에이전트 작업 지시서(D-125) JSON 도
 * 이것으로 쓰고 읽는다.
 */
public final class TraceJson {

  private TraceJson() {}

  public static Object parse(String text) {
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
  public static Map<String, Object> object(Object o) {
    return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  @SuppressWarnings("unchecked")
  public static List<Object> array(Object o) {
    return o instanceof List<?> l ? (List<Object>) l : List.of();
  }

  public static String text(Object o) {
    return o instanceof String s ? s : "";
  }

  /** 사람이 고칠 수 있게 들여 쓴 JSON(평가 세트 파일, D-116). Map·List·String·Number·Boolean·null 만. */
  public static String write(Object o) {
    StringBuilder sb = new StringBuilder();
    write(o, "", sb);
    return sb.append('\n').toString();
  }

  private static void write(Object o, String indent, StringBuilder sb) {
    if (o instanceof Map<?, ?> m) {
      writeMap(m, indent, sb);
    } else if (o instanceof List<?> l) {
      writeList(l, indent, sb);
    } else if (o instanceof String s) {
      quote(s, sb);
    } else if (o instanceof Double d && d == Math.rint(d) && !d.isInfinite()) {
      sb.append(d.longValue());
    } else {
      sb.append(o == null ? "null" : String.valueOf(o));
    }
  }

  private static void writeMap(Map<?, ?> m, String indent, StringBuilder sb) {
    if (m.isEmpty()) {
      sb.append("{}");
      return;
    }
    String in = indent + "  ";
    sb.append("{\n");
    int i = 0;
    for (Map.Entry<?, ?> e : m.entrySet()) {
      sb.append(in);
      quote(String.valueOf(e.getKey()), sb);
      sb.append(": ");
      write(e.getValue(), in, sb);
      sb.append(++i < m.size() ? ",\n" : "\n");
    }
    sb.append(indent).append('}');
  }

  /** 값만 든 목록은 한 줄, 객체·목록이 든 목록은 줄마다. */
  private static void writeList(List<?> l, String indent, StringBuilder sb) {
    if (l.isEmpty()) {
      sb.append("[]");
      return;
    }
    String in = indent + "  ";
    boolean flat = l.stream().noneMatch(x -> x instanceof Map<?, ?> || x instanceof List<?>);
    sb.append(flat ? "[" : "[\n");
    for (int i = 0; i < l.size(); i++) {
      if (!flat) {
        sb.append(in);
      }
      write(l.get(i), in, sb);
      if (i + 1 < l.size()) {
        sb.append(flat ? ", " : ",\n");
      }
    }
    sb.append(flat ? "]" : "\n" + indent + "]");
  }

  private static void quote(String s, StringBuilder sb) {
    sb.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      String esc =
          switch (c) {
            case '"' -> "\\\"";
            case '\\' -> "\\\\";
            case '\n' -> "\\n";
            case '\r' -> "\\r";
            case '\t' -> "\\t";
            default -> c < 0x20 ? String.format("\\u%04x", (int) c) : null;
          };
      if (esc == null) {
        sb.append(c);
      } else {
        sb.append(esc);
      }
    }
    sb.append('"');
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
