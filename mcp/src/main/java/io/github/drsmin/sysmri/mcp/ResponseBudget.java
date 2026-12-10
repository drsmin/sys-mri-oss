package io.github.drsmin.sysmri.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 응답 크기 상한(FR-43, AC-7). 결과 JSON 이 상한을 넘으면 가장 큰 목록의 뒤쪽(덜 중요한 것 — 질의 결과는 신뢰도·가까운 순)을 줄이고 {@code
 * truncated:true} 와 {@code trimmed}(무엇을 몇 개 남겼나, 어떻게 좁히나)를 단다.
 */
public final class ResponseBudget {

  /** 기본 상한: 약 4,000 토큰 상당. id·경로는 대부분 ASCII 라 토큰당 3~4자로 본다. */
  public static final int DEFAULT_MAX_CHARS = 12_000;

  private final int maxChars;

  public ResponseBudget(int maxChars) {
    if (maxChars < 500) {
      throw new IllegalArgumentException("응답 상한은 500자 이상: " + maxChars);
    }
    this.maxChars = maxChars;
  }

  public int maxChars() {
    return maxChars;
  }

  /** 상한 안에 들어오는 JSON 문자열. */
  public String fit(Map<String, Object> result) {
    String text = Json.write(result);
    if (text.length() <= maxChars) {
      return text;
    }
    Map<String, Object> m = copy(result);
    Map<String, Object> trimmed = new LinkedHashMap<>();
    while (text.length() > maxChars) {
      Found biggest = biggest(m, "", null);
      if (biggest == null || biggest.list.isEmpty()) {
        Map<String, Object> fallback = new LinkedHashMap<>();
        fallback.put("truncated", true);
        fallback.put("error", "응답이 상한(" + maxChars + "자)을 넘고 줄일 목록이 없다. 인자를 좁혀 다시 부른다.");
        return Json.write(fallback);
      }
      int keep = biggest.list.size() / 2;
      biggest.list.subList(keep, biggest.list.size()).clear();
      trimmed.put(biggest.path, keep);
      m.put("truncated", true);
      m.put(
          "trimmed",
          Map.of(
              "reason",
              "응답 상한 " + maxChars + "자",
              "kept",
              trimmed,
              "hint",
              "limit 을 줄이거나 kinds·min_confidence 로 좁혀 다시 부른다"));
      text = Json.write(m);
    }
    return text;
  }

  private record Found(String path, List<Object> list, int size) {}

  /** 직렬화 크기가 가장 큰 목록. */
  @SuppressWarnings("unchecked")
  private static Found biggest(Object v, String path, Found best) {
    Found current = best;
    if (v instanceof List<?> list) {
      int size = Json.write(list).length();
      if (!list.isEmpty() && (current == null || size > current.size)) {
        current = new Found(path, (List<Object>) list, size);
      }
      for (Object o : list) {
        current = biggest(o, path + "[]", current);
      }
    } else if (v instanceof Map<?, ?> map) {
      for (Map.Entry<?, ?> e : map.entrySet()) {
        String p = path.isEmpty() ? String.valueOf(e.getKey()) : path + "." + e.getKey();
        current = biggest(e.getValue(), p, current);
      }
    }
    return current;
  }

  /** 줄일 수 있게 Map·List 를 깊이 복사한다. */
  @SuppressWarnings("unchecked")
  private static <T> T copy(T v) {
    if (v instanceof Map<?, ?> map) {
      Map<String, Object> out = new LinkedHashMap<>();
      map.forEach((k, x) -> out.put(String.valueOf(k), copy(x)));
      return (T) out;
    }
    if (v instanceof List<?> list) {
      List<Object> out = new ArrayList<>();
      list.forEach(x -> out.add(copy(x)));
      return (T) out;
    }
    return v;
  }
}
