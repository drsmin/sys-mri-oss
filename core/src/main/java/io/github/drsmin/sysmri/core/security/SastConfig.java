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

  /**
   * 외부 도구 규칙 id 를 sys-mri 규칙에 대응(D-144, {@code sast.map.<도구 규칙 id> = <규칙 id>|off}). 없으면 null. 키는 규칙
   * id 전체이거나 점(.)으로 나눈 마지막 조각(Semgrep {@code java.lang.security…no-scriptlets} → {@code
   * no-scriptlets}). {@code off} 면 그 규칙 결과를 버린다({@link #ignored}).
   */
  public SastRule mapped(String toolRule) {
    String v = mapValue(toolRule);
    return v == null || v.trim().equals("off") ? null : SastRule.of(v.trim());
  }

  /** {@code sast.map.<도구 규칙 id> = off} 인가. */
  public boolean ignored(String toolRule) {
    String v = mapValue(toolRule);
    return v != null && v.trim().equals("off");
  }

  private String mapValue(String toolRule) {
    if (toolRule == null || toolRule.isEmpty()) {
      return null;
    }
    String v = values.get("map." + toolRule);
    if (v == null && toolRule.contains(".")) {
      v = values.get("map." + toolRule.substring(toolRule.lastIndexOf('.') + 1));
    }
    return v;
  }

  public boolean off(SastRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }
}
