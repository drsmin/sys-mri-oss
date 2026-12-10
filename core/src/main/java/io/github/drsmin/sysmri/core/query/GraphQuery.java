package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * 그래프 질의(FR-20~22, D-019). 소비자(mcp·web·cli·agent)는 이것만 감싼다. 그래프 하나에 색인을 한 번 만들고 여러 질의를 돌린다.
 *
 * <p>흐름 엣지({@link #FLOW_KINDS})만 따라간다 — CONTAINS 는 구조, DEPENDS_ON 은 "함께 고칠 코드"라 {@link
 * ChangeImpactQuery} 가 따로 쓴다. 신뢰도는 단계별로 넓힌다: 높음 엣지만으로 닿는 노드를 먼저 정하고, 중간·낮음을 차례로 허용해 새로 닿는 노드만 더한다.
 * 그래서 각 노드의 경로는 "가장 믿을 만한 경로 중 가장 짧은 것"이고 결과는 결정론적이다.
 */
public final class GraphQuery {

  /** 실행 흐름 엣지. */
  public static final Set<EdgeKind> FLOW_KINDS =
      Set.of(
          EdgeKind.ROUTES_TO, EdgeKind.CALLS, EdgeKind.EXECUTES, EdgeKind.READS, EdgeKind.WRITES);

  private static final Comparator<CodeEdge> EDGE_ORDER =
      Comparator.comparing(CodeEdge::from)
          .thenComparing(e -> e.kind().name())
          .thenComparing(CodeEdge::to);

  /** 경로 열거(DFS)가 한 질의에서 밟는 엣지 상한 — 거대한 그래프에서 응답 시간을 묶는다(NFR-13). */
  private static final int STEP_BUDGET = 200_000;

  private final CodeGraph graph;
  private final Map<String, List<CodeEdge>> out = new HashMap<>();
  private final Map<String, List<CodeEdge>> in = new HashMap<>();
  private final Map<String, List<CodeEdge>> inAll = new HashMap<>();
  private Set<String> reachesTable;

  public GraphQuery(CodeGraph graph) {
    this.graph = graph;
    List<CodeEdge> sorted = new ArrayList<>(graph.edges());
    sorted.sort(EDGE_ORDER);
    for (CodeEdge e : sorted) {
      inAll.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e);
      if (FLOW_KINDS.contains(e.kind())) {
        out.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e);
        in.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e);
      }
    }
  }

  public CodeGraph graph() {
    return graph;
  }

  /**
   * 영향도(FR-20): {@code target} 을 바꾸면 영향받는 노드. 흐름 엣지를 거꾸로 따라간다.
   *
   * @throws IllegalArgumentException 없는 노드
   */
  public ImpactResult impactOf(String target, QueryOptions options) {
    node(target);
    Map<String, FlowPath> seeds = Map.of(target, FlowPath.of(List.of()));
    return result(target, reach(seeds, options, true), Set.of(target), options);
  }

  /**
   * 컬럼 영향도(FR-11, UC-1): 그 컬럼을 쓰는 SQL 에서 시작한다. 컬럼 목록({@code sql.columns})이 없는 SQL 은 모르는 것이라 후보(낮음)로
   * 넣는다. {@code column} 이 null 이면 테이블 전체.
   */
  public ImpactResult impactOfColumn(String table, String column, QueryOptions options) {
    node(table);
    Map<String, FlowPath> seeds = columnSeeds(table, column);
    String label = column == null ? table : table + "." + column;
    return result(label, reach(seeds, options, true), Set.of(table), options);
  }

  /** 순방향 추적(FR-22, UC-2): {@code entry} 에서 테이블까지의 경로와 끝점 CRUD. */
  public TraceResult traceFrom(String entry, QueryOptions options) {
    node(entry);
    if (reachesTable == null) {
      Map<String, FlowPath> tables = new LinkedHashMap<>();
      graph.nodes().values().stream()
          .filter(n -> n.kind() == NodeKind.TABLE)
          .forEach(n -> tables.put(n.id(), FlowPath.of(List.of())));
      reachesTable =
          Set.copyOf(
              reach(tables, new QueryOptions(64, Confidence.LOW, 1, Set.of()), true).keySet());
    }
    TraceResult r = enumerate(entry, id -> kindOf(id) == NodeKind.TABLE, reachesTable, options);
    return new TraceResult(
        r.entry(), r.paths(), r.endpoints(), r.truncated(), LooseSqls.from(this, entry, options));
  }

  /** 두 노드 사이 경로(FR-22): 짧은 것부터가 아니라 깊이 우선 순서, 상한 {@code options.limit()}. */
  public TraceResult pathsBetween(String from, String to, QueryOptions options) {
    node(from);
    node(to);
    Map<String, FlowPath> seed = Map.of(to, FlowPath.of(List.of()));
    Set<String> toward = reach(seed, options.withLimit(1), true).keySet();
    return enumerate(from, to::equals, toward, options);
  }

  /** 노드. 없으면 무엇이 없는지 말하는 오류. */
  public CodeNode node(String id) {
    CodeNode n = graph.nodes().get(id);
    if (n == null) {
      throw new IllegalArgumentException("그래프에 없는 노드: " + id);
    }
    return n;
  }

  NodeKind kindOf(String id) {
    CodeNode n = graph.nodes().get(id);
    return n == null ? null : n.kind();
  }

  List<CodeEdge> outgoing(String id) {
    return out.getOrDefault(id, List.of());
  }

  List<CodeEdge> incoming(String id) {
    return in.getOrDefault(id, List.of());
  }

  /** 종류와 상관없이 들어오는 엣지(DEPENDS_ON 포함). */
  List<CodeEdge> incomingAll(String id) {
    return inAll.getOrDefault(id, List.of());
  }

  /** 테이블(·컬럼)을 읽고 쓰는 SQL → 그 SQL 에서 테이블까지 한 홉 경로. 컬럼을 모르는 SQL 은 낮음 신뢰도. */
  Map<String, FlowPath> columnSeeds(String table, String column) {
    Map<String, FlowPath> seeds = new LinkedHashMap<>();
    for (CodeEdge e : incoming(table)) {
      if (e.kind() != EdgeKind.READS && e.kind() != EdgeKind.WRITES) {
        continue;
      }
      Hop hop = Hop.of(e);
      String cols = e.attributes().get("sql.columns");
      if (column != null && cols == null) {
        hop =
            new Hop(
                hop.from(), hop.kind(), hop.to(), hop.location(), Confidence.LOW, hop.attributes());
      } else if (column != null && !hasColumn(cols, column)) {
        continue;
      }
      seeds.put(e.from(), FlowPath.of(List.of(hop)));
    }
    return seeds;
  }

  private static boolean hasColumn(String cols, String column) {
    return Arrays.stream(cols.split(","))
        .anyMatch(c -> c.equals("*") || c.equalsIgnoreCase(column));
  }

  /**
   * 단계별 너비 우선 탐색. 결과: 닿은 노드 → 경로. 역방향이면 경로는 "그 노드 → … → 씨앗의 끝", 순방향이면 "씨앗의 시작 → … → 그 노드". 씨앗도 결과에
   * 들어 있다.
   */
  /** 노드 여럿에서 순방향으로 닿는 노드 id(출발점 포함). 규모(D-128)가 처리 단위끼리 위임을 가릴 때 쓴다. */
  public Set<String> reachable(java.util.Collection<String> seeds, QueryOptions o) {
    Map<String, FlowPath> s = new java.util.TreeMap<>();
    seeds.stream()
        .filter(x -> graph.nodes().containsKey(x))
        .forEach(x -> s.put(x, FlowPath.of(List.of())));
    return reach(s, o, false).keySet();
  }

  Map<String, FlowPath> reach(Map<String, FlowPath> seeds, QueryOptions o, boolean reverse) {
    Map<String, FlowPath> found = new LinkedHashMap<>();
    for (Confidence level : List.of(Confidence.HIGH, Confidence.MEDIUM, Confidence.LOW)) {
      if (!level.atLeast(o.minConfidence())) {
        break;
      }
      sweep(seeds, level, o.maxDepth(), reverse, found);
    }
    return found;
  }

  private void sweep(
      Map<String, FlowPath> seeds,
      Confidence level,
      int maxDepth,
      boolean reverse,
      Map<String, FlowPath> found) {
    Deque<Map.Entry<String, FlowPath>> queue = new ArrayDeque<>();
    Set<String> visited = new HashSet<>();
    new TreeMap<>(seeds)
        .forEach(
            (id, p) -> {
              if (p.confidence().atLeast(level) && visited.add(id)) {
                found.putIfAbsent(id, p);
                queue.add(Map.entry(id, p));
              }
            });
    while (!queue.isEmpty()) {
      Map.Entry<String, FlowPath> cur = queue.poll();
      if (cur.getValue().length() >= maxDepth) {
        continue;
      }
      for (CodeEdge e : reverse ? incoming(cur.getKey()) : outgoing(cur.getKey())) {
        String next = reverse ? e.from() : e.to();
        if (!Confidence.of(e).atLeast(level) || !visited.add(next)) {
          continue;
        }
        FlowPath p = extend(cur.getValue(), Hop.of(e), reverse);
        found.putIfAbsent(next, p);
        queue.add(Map.entry(next, p));
      }
    }
  }

  private static FlowPath extend(FlowPath path, Hop hop, boolean reverse) {
    List<Hop> hops = new ArrayList<>(path.length() + 1);
    if (reverse) {
      hops.add(hop);
      hops.addAll(path.hops());
    } else {
      hops.addAll(path.hops());
      hops.add(hop);
    }
    return FlowPath.of(hops);
  }

  private ImpactResult result(
      String label, Map<String, FlowPath> found, Set<String> exclude, QueryOptions o) {
    List<ImpactResult.Impacted> hits = new ArrayList<>();
    found.forEach(
        (id, p) -> {
          CodeNode n = graph.nodes().get(id);
          if (n != null && !exclude.contains(id) && o.keeps(n.kind())) {
            hits.add(
                new ImpactResult.Impacted(id, n.kind(), n.name(), n.location(), p.confidence(), p));
          }
        });
    hits.sort(
        Comparator.comparing(ImpactResult.Impacted::confidence)
            .reversed()
            .thenComparingInt(ImpactResult.Impacted::depth)
            .thenComparing(ImpactResult.Impacted::id));
    int total = hits.size();
    List<ImpactResult.Impacted> kept = hits.subList(0, Math.min(total, o.limit()));
    return new ImpactResult(label, kept, total, total > kept.size());
  }

  private TraceResult enumerate(
      String entry, Predicate<String> isEnd, Set<String> toward, QueryOptions o) {
    Walk walk = new Walk(isEnd, toward, o);
    walk.dfs(entry, new ArrayDeque<>(), new HashSet<>(Set.of(entry)));
    Map<String, TraceResult.Endpoint> ends = new TreeMap<>();
    for (FlowPath p : walk.paths) {
      Hop last = p.hops().get(p.length() - 1);
      String crud = Crud.of(last.kind(), last.attributes());
      ends.merge(
          last.to(),
          new TraceResult.Endpoint(last.to(), crud, p.confidence()),
          (a, b) ->
              new TraceResult.Endpoint(
                  a.table(), Crud.merge(a.crud(), b.crud()), a.confidence().max(b.confidence())));
    }
    return new TraceResult(entry, walk.paths, List.copyOf(ends.values()), walk.truncated);
  }

  /** 단순 경로 깊이 우선 열거. {@code toward} 밖으로는 들어가지 않는다(가지치기). */
  private final class Walk {
    private final Predicate<String> isEnd;
    private final Set<String> toward;
    private final QueryOptions o;
    private final List<FlowPath> paths = new ArrayList<>();
    private boolean truncated;
    private int steps;

    Walk(Predicate<String> isEnd, Set<String> toward, QueryOptions o) {
      this.isEnd = isEnd;
      this.toward = toward;
      this.o = o;
    }

    void dfs(String node, Deque<Hop> stack, Set<String> onPath) {
      if (!stack.isEmpty() && isEnd.test(node)) {
        if (paths.size() >= o.limit()) {
          truncated = true;
        } else {
          paths.add(FlowPath.of(new ArrayList<>(stack)));
        }
        return;
      }
      if (stack.size() >= o.maxDepth()) {
        return;
      }
      for (CodeEdge e : outgoing(node)) {
        if (truncated || ++steps > STEP_BUDGET) {
          truncated = true;
          return;
        }
        if (!Confidence.of(e).atLeast(o.minConfidence())
            || !toward.contains(e.to())
            || !onPath.add(e.to())) {
          continue;
        }
        stack.addLast(Hop.of(e));
        dfs(e.to(), stack, onPath);
        stack.removeLast();
        onPath.remove(e.to());
      }
    }
  }
}
