package io.github.drsmin.sysmri.core.security;

import java.util.Map;
import java.util.TreeMap;

/**
 * 보안 규칙 중요도·끄기(D-119). 결과서 기준 파일의 {@code sast.*} 키에서 만든다(기본값은 core 자원 {@code default.criteria} 하나).
 *
 * @param values {@code sast.} 뒤 키 → 값({@code <규칙>.level}·{@code <규칙>.level.<갈래>}·{@code <규칙>.off})
 */
public record SastConfig(Map<String, String> values) {

  public SastConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  /** 규칙 중요도(갈래 값이 있으면 그것, 없으면 규칙 값). */
  public String level(SastRule rule, String variant) {
    if (variant != null && !variant.isEmpty()) {
      String v = values.get(rule.id() + ".level." + variant);
      if (v != null) {
        return v;
      }
    }
    String v = values.get(rule.id() + ".level");
    if (v == null) {
      throw new IllegalArgumentException("기준에 보안 규칙 중요도가 없다: sast." + rule.id() + ".level");
    }
    return v;
  }

  public boolean off(SastRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }
}
