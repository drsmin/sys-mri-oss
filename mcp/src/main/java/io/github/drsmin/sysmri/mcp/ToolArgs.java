package io.github.drsmin.sysmri.mcp;

import java.util.List;
import java.util.Map;

/** 도구 인자 읽기. 틀린 입력은 무엇이 틀렸는지 말하는 {@link IllegalArgumentException}. */
public final class ToolArgs {

  private final Map<String, Object> values;

  public ToolArgs(Map<String, Object> values) {
    this.values = Map.copyOf(values);
  }

  /** 있으면 참. */
  public boolean has(String key) {
    Object v = values.get(key);
    return v != null && !(v instanceof String s && s.isBlank());
  }

  /** 반드시 있어야 하는 문자열. */
  public String string(String key) {
    if (!has(key)) {
      throw new IllegalArgumentException("인자 '" + key + "' 이(가) 필요하다");
    }
    return String.valueOf(values.get(key)).trim();
  }

  /** 없으면 {@code fallback}. */
  public String string(String key, String fallback) {
    return has(key) ? string(key) : fallback;
  }

  /** 정수. 없으면 {@code fallback}, {@code 1..max} 밖이면 잘라 맞춘다. */
  public int integer(String key, int fallback, int max) {
    if (!has(key)) {
      return fallback;
    }
    Object v = values.get(key);
    long n;
    if (v instanceof Number num) {
      n = num.longValue();
    } else {
      try {
        n = Long.parseLong(String.valueOf(v).trim());
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException("인자 '" + key + "' 는 정수여야 한다: " + v, e);
      }
    }
    return (int) Math.max(1, Math.min(max, n));
  }

  /** 문자열 목록. 문자열 하나면 쉼표로 나눈다. 없으면 빈 목록. */
  public List<String> strings(String key) {
    Object v = values.get(key);
    if (v == null) {
      return List.of();
    }
    if (v instanceof List<?> list) {
      return list.stream()
          .map(String::valueOf)
          .map(String::trim)
          .filter(s -> !s.isEmpty())
          .toList();
    }
    return List.of(String.valueOf(v).split(",")).stream()
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .toList();
  }
}
