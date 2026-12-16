package io.github.drsmin.sysmri.core.text;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/**
 * 소견 규칙 문구의 영어 판(D-147). 규칙 enum 의 한국어 제목·근거·조치(개인정보는 법령도)와 확인 수준 설명을 {@code rules-en.properties}
 * 에서 찾아 바꾼다. 답 모양·규칙 id·중요도·확인 수준 값(한국어 열쇠)은 그대로 둔다 — 화면이 그 값으로 거르기 때문이다. 영어가 없는 문구는 한국어 그대로 남는다.
 * MCP·CLI·결과서는 부르지 않는다(한국어가 원문).
 */
public final class EnglishTexts {

  /** 바꿀 소견 칸. */
  private static final List<String> FIELDS = List.of("title", "why", "advice", "law");

  private static final Properties EN = load();

  private EnglishTexts() {}

  private static Properties load() {
    Properties p = new Properties();
    try (InputStream in = EnglishTexts.class.getResourceAsStream("rules-en.properties")) {
      if (in != null) {
        p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return p;
  }

  /** {@code <영역>.<규칙 id>.<칸>} 또는 {@code <영역>.certaintyNote}. */
  public static Optional<String> get(String key) {
    return Optional.ofNullable(EN.getProperty(key));
  }

  /** 요청 말: {@code lang} 인자가 먼저, 없으면 Accept-Language 첫 말. 영어면 true, 그 밖(빈 값 포함)은 한국어. */
  public static boolean wantsEnglish(String lang, String acceptLanguage) {
    String l = lang != null && !lang.isBlank() ? lang : acceptLanguage;
    if (l == null || l.isBlank()) {
      return false;
    }
    return l.strip().toLowerCase(Locale.ROOT).startsWith("en");
  }

  /**
   * 답을 훑어 영어로 바꾼 사본. {@code rule} 이 있는 맵의 제목·근거·조치·법령과 어디서든 {@code certaintyNote} 를 바꾼다. 원본은 건드리지
   * 않는다(캐시된 답일 수 있다).
   */
  public static Map<String, Object> localize(String area, Map<String, Object> answer) {
    return map(area, answer);
  }

  private static Map<String, Object> map(String area, Map<?, ?> in) {
    Map<String, Object> out = new LinkedHashMap<>();
    Object rule = in.get("rule");
    for (Map.Entry<?, ?> e : in.entrySet()) {
      String k = String.valueOf(e.getKey());
      Object v = e.getValue();
      if (v instanceof String s) {
        if (rule instanceof String r && FIELDS.contains(k)) {
          v = get(area + "." + r + "." + k).orElse(s);
        } else if (k.equals("certaintyNote")) {
          v = get(area + ".certaintyNote").orElse(s);
        }
      } else {
        v = value(area, v);
      }
      out.put(k, v);
    }
    return out;
  }

  private static Object value(String area, Object v) {
    if (v instanceof Map<?, ?> m) {
      return map(area, m);
    }
    if (v instanceof List<?> l) {
      List<Object> out = new ArrayList<>(l.size());
      for (Object x : l) {
        out.add(value(area, x));
      }
      return out;
    }
    return v;
  }
}
