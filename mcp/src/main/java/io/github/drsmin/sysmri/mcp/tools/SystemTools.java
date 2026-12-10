package io.github.drsmin.sysmri.mcp.tools;

import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.mcp.Tool;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 여러 시스템을 띄운 서버의 도구(D-091). 도구마다 인자 {@code system}(생략하면 기본 시스템)을 더하고 그 시스템 문맥의 같은 도구로 보낸다 — 답 모양은
 * 그대로이고 맨 앞에 {@code system} 을 밝힌다. {@code list_systems} 로 고를 수 있는 시스템을 본다. 시스템이 하나면 지금까지와 똑같은 도구
 * 목록이다.
 */
final class SystemTools {

  static final String ARG = "system";

  private SystemTools() {}

  static List<Tool> all(SnapshotSystems systems) {
    List<Tool> base = SysmriTools.all(systems.defaultContext());
    if (!systems.multiple()) {
      return base;
    }
    Map<String, Map<String, Tool>> per = new ConcurrentHashMap<>();
    per.put(systems.defaultId(), index(base));
    List<Tool> tools = new ArrayList<>();
    tools.add(listSystems(systems));
    for (Tool t : base) {
      tools.add(routed(t, systems, per));
    }
    return tools;
  }

  private static Map<String, Tool> index(List<Tool> tools) {
    Map<String, Tool> m = new LinkedHashMap<>();
    tools.forEach(t -> m.put(t.name(), t));
    return m;
  }

  private static Tool listSystems(SnapshotSystems systems) {
    return new Tool(
        "list_systems",
        "이 서버가 고를 수 있는 시스템(스냅샷 DB) 목록. 다른 도구는 인자 system 으로 시스템을 고른다(생략하면 default:true 인 시스템)."
            + " 어느 시스템 이야기인지 모르겠으면 먼저 이것을 부른다.",
        Schemas.object(List.of()),
        a -> {
          List<Object> l = new ArrayList<>();
          for (String id : systems.ids()) {
            l.add(systems.describe(id));
          }
          Map<String, Object> m = new LinkedHashMap<>();
          m.put("default", systems.defaultId());
          m.put("systems", l);
          return m;
        });
  }

  @SuppressWarnings("unchecked")
  private static Tool routed(Tool t, SnapshotSystems systems, Map<String, Map<String, Tool>> per) {
    Map<String, Object> schema = new LinkedHashMap<>(t.inputSchema());
    Map<String, Object> props =
        new LinkedHashMap<>((Map<String, Object>) schema.getOrDefault("properties", Map.of()));
    props.put(
        ARG,
        Map.of(
            "type",
            "string",
            "enum",
            systems.ids(),
            "description",
            "시스템 id(list_systems). 생략하면 " + systems.defaultId()));
    schema.put("properties", props);
    return new Tool(
        t.name(),
        t.description(),
        schema,
        a -> {
          String id = a.string(ARG, systems.defaultId());
          if (!systems.has(id)) {
            throw new IllegalArgumentException("모르는 시스템: " + id + ". 있는 것: " + systems.ids());
          }
          Tool target =
              per.computeIfAbsent(id, k -> index(SysmriTools.all(systems.get(k)))).get(t.name());
          Map<String, Object> answer = target.handler().call(a);
          Map<String, Object> m = new LinkedHashMap<>();
          m.put(ARG, id);
          m.putAll(answer);
          return m;
        });
  }
}
