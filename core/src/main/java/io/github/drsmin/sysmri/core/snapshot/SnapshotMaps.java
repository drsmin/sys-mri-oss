package io.github.drsmin.sysmri.core.snapshot;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.store.Limited;
import io.github.drsmin.sysmri.core.store.SearchFields;
import io.github.drsmin.sysmri.core.store.SearchHit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 스냅샷 질의(찾기·검색·노드 상세·이웃·상태)의 결과 모양. MCP 도구와 웹 API 가 같은 모양을 돌려준다(FR-45, D-023) — 소비자는 다음 호출
 * 힌트({@code next}) 같은 제 몫만 덧붙인다. JSON 키 순서가 결정적이도록 {@link LinkedHashMap}·{@link TreeMap} 만 쓴다.
 */
public final class SnapshotMaps {

  private static final int ATTR_MAX = 300;

  private SnapshotMaps() {}

  /** 노드 요약(id·kind·name·location). */
  public static Map<String, Object> summary(CodeNode n) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", n.id());
    m.put("kind", n.kind().name());
    m.put("name", n.name());
    m.put("location", n.location());
    return m;
  }

  /** 엣지 한 줄(근거 위치·신뢰도, SQL 이면 crud). */
  public static Map<String, Object> edge(CodeEdge e) {
    Map<String, Object> o = new LinkedHashMap<>();
    o.put("from", e.from());
    o.put("kind", e.kind().name());
    o.put("to", e.to());
    o.put("location", e.attributes().getOrDefault("location", ""));
    o.put("confidence", Confidence.of(e).label());
    String crud = e.attributes().get("crud");
    if (crud != null) {
      o.put("crud", crud);
    }
    return o;
  }

  /** 스냅샷 상태: 크기·종류별 개수·신뢰도별 엣지 수. */
  public static Map<String, Object> status(SnapshotContext ctx) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("system", ctx.ref().systemId());
    m.put("snapshot", ctx.ref().snapshotId());
    m.put("sourceRoot", ctx.sourceRoot() == null ? null : ctx.sourceRoot().toString());
    m.put("nodes", ctx.graph().nodes().size());
    m.put("edges", ctx.graph().edges().size());
    m.put("nodesByKind", count(ctx.graph().nodes().values(), n -> n.kind().name()));
    m.put("edgesByKind", count(ctx.graph().edges(), e -> e.kind().name()));
    m.put("edgesByConfidence", count(ctx.graph().edges(), e -> Confidence.of(e).label()));
    m.put("snapshots", ctx.store().snapshots(ctx.ref().systemId()).size());
    if (ctx.snapshotCache().capacity() > 0) {
      m.put("cache", ctx.snapshotCache().stats());
    }
    return m;
  }

  /** 이름 찾기 결과(FR-24·27): query·total·truncated·nodes. */
  public static Map<String, Object> find(
      SnapshotContext ctx, String query, Set<NodeKind> kinds, String language, int limit) {
    List<CodeNode> matched = ctx.findNodes(query, kinds, language);
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("query", query == null ? "" : query.trim());
    m.put("total", matched.size());
    m.put("truncated", matched.size() > limit);
    m.put("nodes", matched.stream().limit(limit).map(SnapshotMaps::summary).toList());
    return m;
  }

  /** 전문검색 결과(FR-28): 한 노드는 한 번, 맞은 필드와 조각. 첫 맞은 노드는 {@code firstHit} 로 돌려준다(다음 힌트용). */
  public static Map<String, Object> search(
      SnapshotContext ctx, String text, Set<NodeKind> kinds, int limit) {
    int fetch = kinds.isEmpty() ? limit : Math.min(limit * 5, 1000);
    Limited<SearchHit> hits = ctx.store().search(ctx.ref(), text, fetch);
    Set<String> seenIds = new LinkedHashSet<>();
    List<SearchHit> kept =
        hits.items().stream()
            .filter(h -> kinds.isEmpty() || kinds.contains(h.node().kind()))
            .filter(h -> seenIds.add(h.node().id()))
            .toList();
    List<Object> out = new ArrayList<>();
    for (SearchHit h : kept.subList(0, Math.min(limit, kept.size()))) {
      Map<String, Object> o = summary(h.node());
      o.put("field", h.field());
      o.put("snippet", snippet(SearchFields.of(h.node()).get(h.field()), words(text)));
      out.add(o);
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("text", text);
    m.put("truncated", hits.truncated() || kept.size() > limit);
    m.put("hits", out);
    return m;
  }

  /** 노드 하나의 전체 정보: 요약 + 언어·속성(긴 값은 자름)·들어오고 나가는 엣지 종류별 개수. */
  public static Map<String, Object> node(SnapshotContext ctx, CodeNode n) {
    Map<String, Object> m = summary(n);
    m.put("language", n.language());
    Map<String, Object> attrs = new TreeMap<>();
    n.attributes().forEach((k, v) -> attrs.put(k, clip(v, ATTR_MAX)));
    m.put("attributes", attrs);
    m.put("out", count(ctx.outgoing(n.id()), e -> e.kind().name()));
    m.put("in", count(ctx.incoming(n.id()), e -> e.kind().name()));
    return m;
  }

  /**
   * 이웃(FR-25): {@code direction} in·out·both 로 {@code depth} 홉까지, 엣지 {@code limit} 개에서 자른다.
   *
   * @param kinds 엣지 종류. 비면 전부
   */
  public static Map<String, Object> neighbors(
      SnapshotContext ctx,
      CodeNode start,
      String direction,
      Set<EdgeKind> kinds,
      int depth,
      int limit) {
    String dir = direction.toLowerCase(Locale.ROOT);
    if (!Set.of("in", "out", "both").contains(dir)) {
      throw new IllegalArgumentException("direction 은 in·out·both 중 하나: " + direction);
    }
    List<CodeEdge> edges = new ArrayList<>();
    Set<String> seen = new LinkedHashSet<>(List.of(start.id()));
    Deque<String> frontier = new ArrayDeque<>(List.of(start.id()));
    boolean truncated = false;
    for (int d = 0; d < depth && !frontier.isEmpty() && !truncated; d++) {
      Deque<String> nextFrontier = new ArrayDeque<>();
      for (String id : frontier) {
        for (CodeEdge e : step(ctx, id, dir, kinds)) {
          if (edges.size() >= limit) {
            truncated = true;
            break;
          }
          edges.add(e);
          String other = e.from().equals(id) ? e.to() : e.from();
          if (seen.add(other)) {
            nextFrontier.add(other);
          }
        }
      }
      frontier = nextFrontier;
    }
    seen.remove(start.id());
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", start.id());
    m.put("direction", dir);
    m.put("truncated", truncated);
    m.put("edges", edges.stream().map(SnapshotMaps::edge).toList());
    m.put(
        "nodes",
        seen.stream()
            .map(id -> ctx.graph().nodes().get(id))
            .filter(n -> n != null)
            .map(SnapshotMaps::summary)
            .toList());
    return m;
  }

  /** 테이블 목록: 테이블마다 SQL 이 쓰는 컬럼(합집합, {@code *} 제외)과 읽는·쓰는 SQL 수. 컬럼 영향도 입력을 고를 때 쓴다(UC-1). */
  public static List<Object> tables(SnapshotContext ctx) {
    List<Object> out = new ArrayList<>();
    ctx.graph().nodes().values().stream()
        .filter(n -> n.kind() == NodeKind.TABLE)
        .sorted(java.util.Comparator.comparing(CodeNode::name))
        .forEach(
            t -> {
              Set<String> columns = new java.util.TreeSet<>();
              long reads = 0;
              long writes = 0;
              for (CodeEdge e : ctx.incoming(t.id())) {
                if (e.kind() == EdgeKind.READS) {
                  reads++;
                } else if (e.kind() == EdgeKind.WRITES) {
                  writes++;
                } else {
                  continue;
                }
                String cols = e.attributes().get("sql.columns");
                if (cols != null) {
                  for (String c : cols.split(",")) {
                    if (!c.isBlank() && !c.equals("*")) {
                      columns.add(c.trim().toUpperCase(Locale.ROOT));
                    }
                  }
                }
              }
              Map<String, Object> m = summary(t);
              m.put("reads", reads);
              m.put("writes", writes);
              m.put("columns", List.copyOf(columns));
              out.add(m);
            });
    return out;
  }

  /** 엣지 종류 이름 목록 → 집합. 모르는 이름은 예외. */
  public static Set<EdgeKind> edgeKinds(List<String> names) {
    try {
      return names.stream()
          .map(s -> EdgeKind.valueOf(s.trim().toUpperCase(Locale.ROOT)))
          .collect(Collectors.toSet());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("모르는 엣지 종류: " + names, e);
    }
  }

  private static List<CodeEdge> step(
      SnapshotContext ctx, String id, String dir, Set<EdgeKind> kinds) {
    List<CodeEdge> all = new ArrayList<>();
    if (!dir.equals("in")) {
      all.addAll(ctx.outgoing(id));
    }
    if (!dir.equals("out")) {
      all.addAll(ctx.incoming(id));
    }
    return all.stream().filter(e -> kinds.isEmpty() || kinds.contains(e.kind())).toList();
  }

  private static <T> Map<String, Long> count(
      java.util.Collection<T> items, Function<T, String> key) {
    return items.stream().collect(Collectors.groupingBy(key, TreeMap::new, Collectors.counting()));
  }

  private static List<String> words(String q) {
    return List.of(q.toLowerCase(Locale.ROOT).trim().split("\\s+"));
  }

  /** 첫 낱말 둘레 조각. */
  static String snippet(String value, List<String> words) {
    if (value == null) {
      return "";
    }
    String flat = value.replaceAll("\\s+", " ");
    int at = Math.max(0, flat.toLowerCase(Locale.ROOT).indexOf(words.get(0)));
    int from = Math.max(0, at - 60);
    int to = Math.min(flat.length(), at + 100);
    return (from > 0 ? "…" : "") + flat.substring(from, to) + (to < flat.length() ? "…" : "");
  }

  private static String clip(String v, int max) {
    return v.length() <= max ? v : v.substring(0, max) + "…(" + v.length() + "자)";
  }
}
