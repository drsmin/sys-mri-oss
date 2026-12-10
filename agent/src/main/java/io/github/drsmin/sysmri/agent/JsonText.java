package io.github.drsmin.sysmri.agent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 에이전트가 쓴 JSON({@link AgentJson})을 다시 읽는다 — 모은 프로젝트의 특성 테스트 기대값에서 외부 연동 호출을 꺼낼 때(D-044). 객체는 키 순서를
 * 지킨 Map, 숫자는 BigDecimal({@link Canonical} 과 같은 모양). AS-IS(Java 8) 회귀 테스트가 기대값을 읽을 때도 그대로
 * 실린다(D-098) — Java 8 문법만 쓴다.
 */
final class JsonText {

  private final String s;
  private int i;

  private JsonText(String s) {
    this.s = s;
  }

  static Object parse(String text) {
    JsonText p = new JsonText(text);
    Object v = p.value();
    p.ws();
    if (p.i != p.s.length()) {
      throw p.error("값 뒤에 글자가 남았다");
    }
    return v;
  }

  private Object value() {
    ws();
    if (i >= s.length()) {
      throw error("값이 없다");
    }
    char c = s.charAt(i);
    switch (c) {
      case '{':
        return object();
      case '[':
        return array();
      case '"':
        return string();
      case 't':
        return word("true", Boolean.TRUE);
      case 'f':
        return word("false", Boolean.FALSE);
      case 'n':
        return word("null", null);
      default:
        return number();
    }
  }

  private Map<String, Object> object() {
    Map<String, Object> m = new LinkedHashMap<>();
    i++;
    ws();
    if (peek('}')) {
      return m;
    }
    do {
      ws();
      String k = string();
      ws();
      expect(':');
      m.put(k, value());
      ws();
    } while (next(','));
    expect('}');
    return m;
  }

  private List<Object> array() {
    List<Object> l = new ArrayList<>();
    i++;
    ws();
    if (peek(']')) {
      return l;
    }
    do {
      l.add(value());
      ws();
    } while (next(','));
    expect(']');
    return l;
  }

  private String string() {
    expect('"');
    StringBuilder sb = new StringBuilder();
    while (i < s.length()) {
      char c = s.charAt(i++);
      if (c == '"') {
        return sb.toString();
      }
      if (c != '\\') {
        sb.append(c);
        continue;
      }
      char e = s.charAt(i++);
      if (e == 'n') {
        sb.append('\n');
      } else if (e == 'r') {
        sb.append('\r');
      } else if (e == 't') {
        sb.append('\t');
      } else if (e == 'b') {
        sb.append('\b');
      } else if (e == 'f') {
        sb.append('\f');
      } else if (e == 'u') {
        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
        i += 4;
      } else {
        sb.append(e);
      }
    }
    throw error("문자열이 닫히지 않았다");
  }

  private Object number() {
    int start = i;
    while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
      i++;
    }
    if (start == i) {
      throw error("모르는 글자 '" + s.charAt(i) + "'");
    }
    return new BigDecimal(s.substring(start, i));
  }

  private Object word(String w, Object v) {
    if (!s.startsWith(w, i)) {
      throw error(w + " 가 아니다");
    }
    i += w.length();
    return v;
  }

  private void ws() {
    while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
      i++;
    }
  }

  private boolean peek(char c) {
    if (i < s.length() && s.charAt(i) == c) {
      i++;
      return true;
    }
    return false;
  }

  private boolean next(char c) {
    ws();
    return peek(c);
  }

  private void expect(char c) {
    if (!peek(c)) {
      throw error("'" + c + "' 가 와야 한다");
    }
  }

  private IllegalArgumentException error(String why) {
    return new IllegalArgumentException("JSON 을 못 읽는다(" + i + "번째 글자): " + why);
  }
}
