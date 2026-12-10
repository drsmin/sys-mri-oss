package io.github.drsmin.sysmri.core.snapshot;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.GraphDiff;
import io.github.drsmin.sysmri.core.store.SnapshotInfo;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * 두 스냅샷 그래프 차이의 응답 모양(MCP {@code diff_snapshots}, FR-06·UC-8, D-087). 같은 시스템의 저장소 스냅샷 둘을 core
 * {@link GraphDiff} 로 견준다. base 를 비우면 띄울 때 붙인 지난 분석({@code --prev} 그래프), 그것도 없으면 저장소에서 head 바로 앞에
 * 저장한 스냅샷이다. head 를 비우면 지금 서버가 읽는 스냅샷.
 */
public final class SnapshotDiffs {

  /** 목록 한 갈래 기본 행 수. */
  public static final int DEFAULT_LIMIT = 50;

  private SnapshotDiffs() {}

  /**
   * @param base 기준 스냅샷 id(비면 위 규칙)
   * @param head 대상 스냅샷 id(비면 지금 스냅샷)
   * @param kinds 목록에 실을 노드·엣지 종류 이름(비면 전부). 수 집계는 늘 전체
   * @param limit 갈래마다 행 수
   * @throws IllegalArgumentException 모르는 스냅샷·종류
   */
  public static Map<String, Object> answer(
      SnapshotContext ctx, String base, String head, List<String> kinds, int limit) {
    String system = ctx.ref().systemId();
    List<SnapshotInfo> saved = ctx.store().snapshots(system);
    SnapshotRef headRef = blank(head) ? ctx.ref() : new SnapshotRef(system, head.trim());
    CodeGraph headGraph = graph(ctx, headRef, saved);
    SnapshotRef baseRef;
    CodeGraph baseGraph;
    if (!blank(base)) {
      baseRef = new SnapshotRef(system, base.trim());
      baseGraph = graph(ctx, baseRef, saved);
    } else if (blank(head) && ctx.previous() != null) {
      baseRef = ctx.previous().ref();
      baseGraph = ctx.previous().graph();
    } else {
      Optional<SnapshotInfo> before = before(saved, headRef);
      if (before.isEmpty()) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", false);
        m.put("head", headRef.snapshotId());
        m.put("snapshots", ids(saved));
        m.put(
            "hint",
            "견줄 스냅샷이 없다 — base 에 스냅샷 id 를 주거나(snapshots 목록), 같은 시스템을 다른 --snapshot 으로 한 번 더 분석해 저장하거나, 띄울 때"
                + " --prev <지난 스냅샷.db | 지난 원문 폴더> 를 준다");
        return m;
      }
      baseRef = before.get().ref();
      baseGraph = graph(ctx, baseRef, saved);
    }
    Filter f = Filter.of(kinds);
    GraphDiff d = GraphDiff.of(baseGraph, headGraph);
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("available", true);
    m.put("system", system);
    m.put("base", baseRef.snapshotId());
    m.put("head", headRef.snapshotId());
    m.put("same", d.isEmpty());
    m.put("nodes", totals(d.addedNodes().size(), d.removedNodes().size(), d.changedNodes().size()));
    m.put("edges", totals(d.addedEdges().size(), d.removedEdges().size(), d.changedEdges().size()));
    m.put("nodesByKind", byKind(d.nodeCounts()));
    m.put("edgesByKind", byKind(d.edgeCounts()));
    m.put("truncated", lists(m, d, f, limit));
    return m;
  }

  /**
   * 견줄 수 있는 스냅샷 목록(웹 비교 화면의 고르개). 같은 시스템의 저장소 스냅샷을 저장 순서대로, 지금 서버가 읽는 것은 {@code current}, 띄울 때 붙인
   * 지난 분석이 있으면 {@code previous} 로 알린다. 아무것도 고르지 않았을 때 {@link #answer} 가 쓸 base 는 {@code
   * defaultBase}(없으면 null).
   */
  public static Map<String, Object> choices(SnapshotContext ctx) {
    String system = ctx.ref().systemId();
    List<SnapshotInfo> saved = new ArrayList<>(ctx.store().snapshots(system));
    saved.sort(
        Comparator.comparing(SnapshotInfo::savedAt).thenComparing(s -> s.ref().snapshotId()));
    List<Map<String, Object>> rows = new ArrayList<>();
    for (SnapshotInfo s : saved) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("id", s.ref().snapshotId());
      o.put("savedAt", s.savedAt().toString());
      o.put("nodes", s.nodeCount());
      o.put("edges", s.edgeCount());
      o.put("current", s.ref().equals(ctx.ref()));
      rows.add(o);
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("system", system);
    m.put("current", ctx.ref().snapshotId());
    SnapshotContext prev = ctx.previous();
    m.put("previous", prev == null ? null : prev.ref().snapshotId());
    m.put(
        "defaultBase",
        prev != null
            ? prev.ref().snapshotId()
            : before(saved, ctx.ref()).map(s -> s.ref().snapshotId()).orElse(null));
    m.put("snapshots", rows);
    return m;
  }

  /** 갈래별 목록을 싣는다. 하나라도 잘렸으면 true. */
  private static boolean lists(Map<String, Object> m, GraphDiff d, Filter f, int limit) {
    boolean[] cut = {false};
    m.put(
        "addedNodes",
        rows(d.addedNodes(), n -> f.node(n.kind()), SnapshotMaps::summary, limit, cut));
    m.put(
        "removedNodes",
        rows(d.removedNodes(), n -> f.node(n.kind()), SnapshotMaps::summary, limit, cut));
    m.put(
        "changedNodes",
        rows(
            d.changedNodes(),
            c -> f.node(c.after().kind()),
            c -> {
              Map<String, Object> o = SnapshotMaps.summary(c.after());
              o.put("what", c.what());
              if (c.what().contains("name")) {
                o.put("before", c.before().name());
              }
              if (c.what().contains("file")) {
                o.put("beforeLocation", c.before().location());
              }
              return o;
            },
            limit,
            cut));
    m.put(
        "addedEdges", rows(d.addedEdges(), e -> f.edge(e.kind()), SnapshotMaps::edge, limit, cut));
    m.put(
        "removedEdges",
        rows(d.removedEdges(), e -> f.edge(e.kind()), SnapshotMaps::edge, limit, cut));
    m.put(
        "changedEdges",
        rows(
            d.changedEdges(),
            c -> f.edge(c.after().kind()),
            c -> {
              Map<String, Object> o = SnapshotMaps.edge(c.after());
              o.put(
                  "beforeConfidence",
                  io.github.drsmin.sysmri.core.query.Confidence.of(c.before()).label());
              return o;
            },
            limit,
            cut));
    return cut[0];
  }

  private static boolean blank(String s) {
    return s == null || s.isBlank();
  }

  private static CodeGraph graph(SnapshotContext ctx, SnapshotRef ref, List<SnapshotInfo> saved) {
    return ctx.snapshotGraph(ref)
        .orElseThrow(
            () ->
                new IllegalArgumentException(
                    "저장소에 없는 스냅샷: " + ref.snapshotId() + " (있는 것: " + ids(saved) + ")"));
  }

  /** head 보다 먼저 저장한 것 중 가장 늦은 것. head 가 저장소에 없으면 head 아닌 것 중 가장 늦은 것. */
  private static Optional<SnapshotInfo> before(List<SnapshotInfo> saved, SnapshotRef head) {
    Optional<SnapshotInfo> h = saved.stream().filter(s -> s.ref().equals(head)).findFirst();
    Comparator<SnapshotInfo> order =
        Comparator.comparing(SnapshotInfo::savedAt).thenComparing(s -> s.ref().snapshotId());
    return saved.stream()
        .filter(s -> !s.ref().equals(head))
        .filter(s -> h.isEmpty() || order.compare(s, h.get()) < 0)
        .max(order);
  }

  private static List<String> ids(List<SnapshotInfo> saved) {
    return saved.stream().map(s -> s.ref().snapshotId()).sorted().toList();
  }

  private static Map<String, Object> totals(int added, int removed, int changed) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("added", added);
    m.put("removed", removed);
    m.put("changed", changed);
    return m;
  }

  private static Map<String, Object> byKind(Map<String, int[]> counts) {
    Map<String, Object> m = new LinkedHashMap<>();
    counts.forEach((k, c) -> m.put(k, totals(c[0], c[1], c[2])));
    return m;
  }

  private static <T> List<Map<String, Object>> rows(
      List<T> items,
      java.util.function.Predicate<T> keep,
      Function<T, Map<String, Object>> map,
      int limit,
      boolean[] cut) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (T t : items) {
      if (!keep.test(t)) {
        continue;
      }
      if (out.size() >= limit) {
        cut[0] = true;
        break;
      }
      out.add(map.apply(t));
    }
    return out;
  }

  /** 종류 거르개: 노드 종류·엣지 종류 이름을 섞어 받는다. 비면 전부. */
  private record Filter(Set<NodeKind> nodes, Set<EdgeKind> edges, boolean all) {

    static Filter of(List<String> names) {
      if (names == null || names.isEmpty()) {
        return new Filter(Set.of(), Set.of(), true);
      }
      Set<NodeKind> n = new java.util.HashSet<>();
      Set<EdgeKind> e = new java.util.HashSet<>();
      for (String raw : names) {
        String s = raw.trim().toUpperCase(Locale.ROOT);
        boolean hit = false;
        for (NodeKind k : NodeKind.values()) {
          if (k.name().equals(s)) {
            n.add(k);
            hit = true;
          }
        }
        for (EdgeKind k : EdgeKind.values()) {
          if (k.name().equals(s)) {
            e.add(k);
            hit = true;
          }
        }
        if (!hit) {
          throw new IllegalArgumentException("모르는 노드·엣지 종류: " + raw);
        }
      }
      return new Filter(n, e, false);
    }

    boolean node(NodeKind k) {
      return all || nodes.contains(k);
    }

    boolean edge(EdgeKind k) {
      return all || edges.contains(k);
    }
  }
}
