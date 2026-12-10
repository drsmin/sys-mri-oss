package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotMaps;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 웹 응답에만 붙이는 {@code nodes}: 결과에 나온 노드 id 의 요약(화면이 그래프를 그릴 재료). MCP 응답에는 없다. */
final class NodeSummaries {

  private NodeSummaries() {}

  /** 결과 안의 노드 id(경로의 from·to, 영향 id, 끝점 테이블, 테이블 없는 SQL 과 그것을 부른 곳)를 모아 요약을 {@code nodes} 로 붙인다. */
  static Map<String, Object> attach(SnapshotContext ctx, Map<String, Object> result) {
    Set<String> ids = new LinkedHashSet<>();
    collect(result, ids);
    Map<String, Object> nodes = new LinkedHashMap<>();
    for (String id : ids) {
      CodeNode n = ctx.graph().nodes().get(id);
      if (n != null) {
        nodes.put(id, SnapshotMaps.summary(n));
      }
    }
    Map<String, Object> out = new LinkedHashMap<>(result);
    out.put("nodes", nodes);
    return out;
  }

  private static void collect(Object v, Set<String> ids) {
    if (v instanceof Map<?, ?> m) {
      for (Map.Entry<?, ?> e : m.entrySet()) {
        String k = String.valueOf(e.getKey());
        boolean idKey =
            Set.of("from", "to", "id", "table", "target", "entry", "sql", "via").contains(k);
        if (idKey && e.getValue() instanceof String s) {
          ids.add(s);
        } else {
          collect(e.getValue(), ids);
        }
      }
    } else if (v instanceof List<?> l) {
      l.forEach(x -> collect(x, ids));
    }
  }
}
