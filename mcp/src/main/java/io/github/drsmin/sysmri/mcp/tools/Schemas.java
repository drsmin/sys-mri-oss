package io.github.drsmin.sysmri.mcp.tools;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 도구 입력 스키마·공통 인자·노드 요약 모양. */
final class Schemas {

  static final String KINDS_DESC =
      "노드 종류로 거른다: ENTRYPOINT(화면·URL), FUNCTION(메서드), TYPE, QUERY(SQL), TABLE, CONTAINER(파일)";

  private Schemas() {}

  /** object 스키마. {@code props} 는 이름·스키마 쌍을 번갈아 넘긴다. */
  static Map<String, Object> object(List<String> required, Object... props) {
    Map<String, Object> p = new LinkedHashMap<>();
    for (int i = 0; i < props.length; i += 2) {
      p.put((String) props[i], props[i + 1]);
    }
    Map<String, Object> s = new LinkedHashMap<>();
    s.put("type", "object");
    s.put("properties", p);
    if (!required.isEmpty()) {
      s.put("required", required);
    }
    s.put("additionalProperties", false);
    return s;
  }

  static Map<String, Object> str(String description) {
    return Map.of("type", "string", "description", description);
  }

  static Map<String, Object> integer(String description, int fallback, int max) {
    return Map.of(
        "type",
        "integer",
        "description",
        description,
        "default",
        fallback,
        "minimum",
        1,
        "maximum",
        max);
  }

  static Map<String, Object> strings(String description) {
    return Map.of("type", "array", "items", Map.of("type", "string"), "description", description);
  }

  static Map<String, Object> choice(String description, String fallback, String... values) {
    return Map.of(
        "type", "string", "description", description, "enum", List.of(values), "default", fallback);
  }

  static Map<String, Object> minConfidence() {
    return choice(
        "이보다 약한 연결은 따라가지 않는다. low = 후보(근거 없이 이은 구현)까지 포함 — 빠짐없이 볼 때. high = 소스·설정에 근거가 있는 것만",
        "low",
        "low",
        "medium",
        "high");
  }

  static Confidence confidence(ToolArgs a) {
    String v = a.string("min_confidence", "low");
    try {
      return Confidence.parse(v);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("min_confidence 는 low·medium·high 중 하나: " + v, e);
    }
  }

  /** 종류 목록. 비면 {@code fallback}, {@code all} 이면 제한 없음(빈 집합). */
  static Set<NodeKind> kinds(ToolArgs a, String key, Set<NodeKind> fallback) {
    List<String> v = a.strings(key);
    if (v.isEmpty()) {
      return fallback;
    }
    if (v.size() == 1 && v.get(0).equalsIgnoreCase("all")) {
      return Set.of();
    }
    return v.stream().map(Schemas::kind).collect(Collectors.toSet());
  }

  static NodeKind kind(String s) {
    try {
      return NodeKind.valueOf(s.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(
          "모르는 노드 종류: " + s + ". 있는 것: " + Arrays.toString(NodeKind.values()), e);
    }
  }

  /** 노드 요약(id·kind·name·location). */
  static Map<String, Object> summary(CodeNode n) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", n.id());
    m.put("kind", n.kind().name());
    m.put("name", n.name());
    m.put("location", n.location());
    return m;
  }

  /** 다음에 부를 만한 도구. */
  static Map<String, Object> next(String tool, String why, Object... args) {
    Map<String, Object> a = new LinkedHashMap<>();
    for (int i = 0; i < args.length; i += 2) {
      a.put((String) args[i], args[i + 1]);
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("tool", tool);
    m.put("args", a);
    m.put("why", why);
    return m;
  }

  /** 노드 없음 오류에 다음 할 일을 붙인다. */
  static IllegalArgumentException notFound(IllegalArgumentException e) {
    return new IllegalArgumentException(
        e.getMessage() + " — id 를 모르면 find_nodes(이름) 나 search(낱말)로 먼저 찾는다", e);
  }
}
