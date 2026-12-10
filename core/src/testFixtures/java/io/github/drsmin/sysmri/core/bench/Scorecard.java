package io.github.drsmin.sysmri.core.bench;

import io.github.drsmin.sysmri.core.analysis.AnalysisReport;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.FlowPath;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 분석 결과를 정답셋에 대어 매긴 점수(AC-1). 엣지는 (from·kind·to) 로 맞추고, 맞은 것은 근거 위치(파일:줄)도 따로 비교한다. 노드는 정답셋이 모든
 * 메서드를 담지 않으므로 재현율과 선언 위치만 본다.
 *
 * @param edgeRows 엣지 종류별 점수
 * @param nodeRows 노드 종류별 점수
 * @param missed 채점 범위 안인데 못 찾은 기대 엣지
 * @param extra 채점 범위 안인데 정답셋에 없는 엣지(오탐 후보)
 * @param trapHits not-edges.tsv 의 함정에 걸린 엣지
 * @param locationMismatches 찾았지만 위치가 다른 노드·엣지
 * @param uncounted 규칙상 세지 않은 엣지(접근자·생성자로 가는 호출 등)
 * @param flow 화면 → 테이블 경로(AC-2)·테이블 영향 화면(AC-3) 점수 — core 질의({@link GraphQuery})로 매긴다
 * @param changes 변경 영향(AC-14) 점수 — core {@code ChangeImpactQuery} 로 매긴다
 * @param patterns 패턴 분류(AC-12) 점수 — core {@code PatternClassifier} 와 클래스패스 기본 규칙 묶음으로 매긴다
 * @param stack 기술 스택(AC-13) 점수 — core {@code TechStack} 으로 매긴다
 * @param difficulty 난이도 순서(AC-15) 점수 — core {@code DifficultyScorer} 와 기본 가중치로 매긴다
 * @param report 분석 실행 정보(파일 수·실패)
 */
public record Scorecard(
    List<Row> edgeRows,
    List<Row> nodeRows,
    List<String> missed,
    List<String> extra,
    List<String> trapHits,
    List<String> locationMismatches,
    List<String> uncounted,
    Flow flow,
    ChangeScore changes,
    PatternScore patterns,
    StackScore stack,
    DifficultyScore difficulty,
    AnalysisReport report) {

  /** 영향도 역탐색이 따라가는 엣지. CONTAINS·DEPENDS_ON 은 실행 흐름이 아니다. */
  public static final Set<EdgeKind> FLOW_KINDS = GraphQuery.FLOW_KINDS;

  /** 채점용 질의 제한: 깊이 12, 상한은 사실상 없음. */
  private static final QueryOptions ALL = new QueryOptions(12, Confidence.LOW, 10_000, Set.of());

  /**
   * 경로·영향 점수.
   *
   * @param paths 경로: 정답 수·{@code traceFrom(화면)} 결과에 같은 경로가 있는 수
   * @param impact 영향: 정답 쌍 수·{@code impactOf(테이블)} 로 찾은 수·정답에 없는 화면 수(정답셋에 나온 테이블만, 후보 포함)
   * @param impactConfirmed 같은 영향을 확정(중간 이상 신뢰도) 경로만으로 찾은 수 — 후보를 걸러도 남는 몫
   * @param missedPaths 끊긴 경로와 첫 끊긴 홉
   * @param missedImpact 못 찾은 (테이블, 화면)
   * @param extraImpact 정답에 없는 (테이블, 화면) — 오탐 후보
   * @param notImpactHits not-impact.tsv 함정에 걸린 쌍
   */
  public record Flow(
      Row paths,
      Row impact,
      Row impactConfirmed,
      List<String> missedPaths,
      List<String> missedImpact,
      List<String> extraImpact,
      List<String> notImpactHits) {}

  /**
   * 종류 하나의 점수. 미구현 종류는 {@code found}·{@code extra} 가 0 이고 {@code note} 에 이유가 있다.
   *
   * @param kind 종류 이름
   * @param scored 채점 범위인가
   * @param expected 정답셋 개수(범위 안이면 범위 안 개수)
   * @param found 맞춘 개수
   * @param extra 정답에 없는 개수(엣지만)
   * @param note 미구현 이유 또는 위치 일치 수
   */
  public record Row(String kind, boolean scored, int expected, int found, int extra, String note) {

    public double recall() {
      return expected == 0 ? 1.0 : (double) found / expected;
    }

    public double precision() {
      return found + extra == 0 ? 1.0 : (double) found / (found + extra);
    }
  }

  public static Scorecard score(AnalysisReport report, ExpectedSet expected, ScoreScope scope) {
    return new Builder(report.graph(), expected, scope).build(report);
  }

  /** 채점 범위 엣지 종류 전체를 합친 행. */
  public Row scoredEdges() {
    int exp = 0;
    int found = 0;
    int ext = 0;
    for (Row r : edgeRows) {
      if (r.scored()) {
        exp += r.expected();
        found += r.found();
        ext += r.extra();
      }
    }
    return new Row("합계", true, exp, found, ext, "");
  }

  /** 보고서(Markdown). */
  public String markdown() {
    return ScorecardMarkdown.render(this);
  }

  private static final class Builder {
    private final CodeGraph graph;
    private final ExpectedSet expected;
    private final ScoreScope scope;
    private final List<String> missed = new ArrayList<>();
    private final List<String> extra = new ArrayList<>();
    private final List<String> mismatches = new ArrayList<>();
    private final List<String> uncounted = new ArrayList<>();

    Builder(CodeGraph graph, ExpectedSet expected, ScoreScope scope) {
      this.graph = graph;
      this.expected = expected;
      this.scope = scope;
    }

    Scorecard build(AnalysisReport report) {
      List<String> traps = new ArrayList<>();
      Set<CodeEdge.Key> actual = new HashSet<>();
      graph.edges().forEach(e -> actual.add(e.key()));
      for (ExpectedSet.NotEdge trap : expected.notEdges()) {
        if (actual.contains(new CodeEdge.Key(trap.from(), trap.kind(), trap.to()))) {
          traps.add(
              trap.from() + " -" + trap.kind() + "-> " + trap.to() + " (" + trap.reason() + ")");
        }
      }
      GraphQuery query = new GraphQuery(graph);
      return new Scorecard(
          edgeRows(),
          nodeRows(),
          missed,
          extra,
          traps,
          mismatches,
          uncounted,
          flow(query),
          ChangeScore.score(query, expected.changeImpact()),
          PatternScore.score(query, expected),
          StackScore.score(graph, expected.stack()),
          DifficultyScore.score(query, expected),
          report);
    }

    private Flow flow(GraphQuery query) {
      Set<CodeEdge.Key> keys = new HashSet<>();
      for (CodeEdge e : graph.edges()) {
        keys.add(e.key());
      }
      List<String> missedPaths = new ArrayList<>();
      Map<String, Set<List<String>>> traced = new HashMap<>();
      for (ExpectedSet.Path p : expected.paths()) {
        Set<List<String>> found =
            traced.computeIfAbsent(
                p.screen(),
                s ->
                    query.traceFrom(s, ALL).paths().stream()
                        .map(FlowPath::nodes)
                        .collect(java.util.stream.Collectors.toSet()));
        if (!found.contains(p.hops())) {
          String broken = brokenHop(p, keys);
          missedPaths.add(
              p.screen() + " ⇒ " + p.table() + " 끊김: " + (broken == null ? "추적 결과에 없음" : broken));
        }
      }
      Impacts all = impacts(query, Confidence.LOW);
      Impacts sure = impacts(query, Confidence.MEDIUM);
      int paths = expected.paths().size();
      int impact = expected.impact().size();
      return new Flow(
          new Row(
              "경로(AC-2)", true, paths, paths - missedPaths.size(), 0, "traceFrom(화면) 결과에 같은 경로"),
          new Row(
              "영향(AC-3)",
              true,
              impact,
              impact - all.missed.size(),
              all.extra.size(),
              "impactOf(테이블) 의 ENTRYPOINT, 후보 포함"),
          new Row(
              "영향·확정만",
              true,
              impact,
              impact - sure.missed.size(),
              sure.extra.size(),
              "중간 이상 신뢰도 경로만"),
          missedPaths,
          all.missed,
          all.extra,
          all.traps);
    }

    /** 신뢰도 하한 하나로 매긴 영향 결과. */
    private record Impacts(List<String> missed, List<String> extra, List<String> traps) {}

    private Impacts impacts(GraphQuery query, Confidence floor) {
      QueryOptions o = ALL.withMinConfidence(floor).onlyKinds(Set.of(NodeKind.ENTRYPOINT));
      Map<String, Set<String>> reached = new java.util.TreeMap<>();
      java.util.function.Function<String, Set<String>> screens =
          t ->
              reached.computeIfAbsent(
                  t,
                  k ->
                      graph.nodes().containsKey(k)
                          ? new java.util.TreeSet<>(query.impactOf(k, o).ids())
                          : Set.of());
      Set<String> expectedPairs = new HashSet<>();
      List<String> missedImpact = new ArrayList<>();
      for (ExpectedSet.Impact i : expected.impact()) {
        expectedPairs.add(i.table() + "\t" + i.screen());
        if (!screens.apply(i.table()).contains(i.screen())) {
          missedImpact.add(i.table() + " ⇐ " + i.screen());
        }
      }
      List<String> extraImpact = new ArrayList<>();
      reached.forEach(
          (table, hits) ->
              hits.stream()
                  .filter(s -> !expectedPairs.contains(table + "\t" + s))
                  .forEach(s -> extraImpact.add(table + " ⇐ " + s)));
      List<String> traps = new ArrayList<>();
      for (ExpectedSet.Impact i : expected.notImpact()) {
        if (screens.apply(i.table()).contains(i.screen())) {
          traps.add(i.table() + " ⇐ " + i.screen());
        }
      }
      return new Impacts(missedImpact, extraImpact, traps);
    }

    /** 경로에서 엣지가 없는 첫 홉({@code a → b}). 다 이어지면 null. */
    private static String brokenHop(ExpectedSet.Path p, Set<CodeEdge.Key> keys) {
      for (int i = 0; i + 1 < p.hops().size(); i++) {
        String a = p.hops().get(i);
        String b = p.hops().get(i + 1);
        if (FLOW_KINDS.stream().noneMatch(k -> keys.contains(new CodeEdge.Key(a, k, b)))) {
          return a + " → " + b;
        }
      }
      return null;
    }

    private List<Row> edgeRows() {
      Map<EdgeKind, List<ExpectedSet.Edge>> byKind = new EnumMap<>(EdgeKind.class);
      expected
          .edges()
          .forEach(e -> byKind.computeIfAbsent(e.kind(), k -> new ArrayList<>()).add(e));
      Map<CodeEdge.Key, CodeEdge> actual = new HashMap<>();
      graph.edges().forEach(e -> actual.put(e.key(), e));
      List<Row> rows = new ArrayList<>();
      for (EdgeKind kind : EdgeKind.values()) {
        List<ExpectedSet.Edge> exp = byKind.getOrDefault(kind, List.of());
        if (scope.edgeKinds().contains(kind)) {
          rows.add(scoredEdgeRow(kind, exp, actual));
        } else if (!exp.isEmpty()) {
          rows.add(
              new Row(
                  kind.name(), false, exp.size(), 0, 0, scope.pending().getOrDefault(kind, "미구현")));
        }
      }
      return rows;
    }

    private Row scoredEdgeRow(
        EdgeKind kind, List<ExpectedSet.Edge> exp, Map<CodeEdge.Key, CodeEdge> actual) {
      Set<CodeEdge.Key> wanted = new HashSet<>();
      int inScope = 0;
      int found = 0;
      int located = 0;
      int outOfScope = 0;
      int attrChecks = 0;
      int attrOk = 0;
      for (ExpectedSet.Edge e : exp) {
        if (!scope.covers(kind, e.from(), e.to())) {
          outOfScope++;
          continue;
        }
        inScope++;
        CodeEdge.Key key = new CodeEdge.Key(e.from(), kind, e.to());
        wanted.add(key);
        CodeEdge hit = actual.get(key);
        if (hit == null) {
          missed.add(e.from() + " -" + kind + "-> " + e.to() + " @ " + e.file() + ":" + e.line());
          continue;
        }
        found++;
        String where = e.file() + ":" + e.line();
        if (where.equals(hit.attributes().get("location"))) {
          located++;
        } else {
          mismatches.add(key + " 기대 " + where + ", 실제 " + hit.attributes().get("location"));
        }
        Map<String, String> want = expectedAttributes(e.note());
        attrChecks += want.size();
        attrOk += matchingAttributes(key, want, hit);
      }
      int ext = 0;
      for (CodeEdge e : graph.edges()) {
        if (e.kind() != kind || !scope.covers(kind, e.from(), e.to()) || wanted.contains(e.key())) {
          continue;
        }
        String text =
            e.from() + " -" + kind + "-> " + e.to() + " @ " + e.attributes().get("location");
        if (scope.uncounted().test(graph.nodes().get(e.to()))) {
          uncounted.add(text);
        } else {
          ext++;
          extra.add(text);
        }
      }
      String note = "위치 일치 " + located + "/" + found;
      if (attrChecks > 0) {
        note += ", 속성 일치 " + attrOk + "/" + attrChecks;
      }
      if (outOfScope > 0) {
        note += ", 범위 밖 " + outOfScope + "건 미구현";
      }
      return new Row(kind.name(), true, inScope, found, ext, note);
    }

    /** 기대 속성 중 엣지에 같은 값으로 있는 개수. 다른 것은 위치 다름 목록에 남긴다. */
    private int matchingAttributes(CodeEdge.Key key, Map<String, String> want, CodeEdge hit) {
      int ok = 0;
      for (Map.Entry<String, String> a : want.entrySet()) {
        String got = hit.attributes().get(a.getKey());
        if (a.getValue().equals(got)) {
          ok++;
        } else {
          mismatches.add(key + " 속성 기대 " + a.getKey() + "=" + a.getValue() + ", 실제 " + got);
        }
      }
      return ok;
    }

    /** 정답 note 의 {@code @키=값} 토큰(공백 구분) = 엣지에 있어야 할 속성. */
    private static Map<String, String> expectedAttributes(String note) {
      Map<String, String> out = new LinkedHashMap<>();
      if (note == null) {
        return out;
      }
      for (String token : note.trim().split("\\s+")) {
        int eq = token.indexOf('=');
        if (token.startsWith("@") && eq > 1) {
          out.put(token.substring(1, eq), token.substring(eq + 1));
        }
      }
      return out;
    }

    private List<Row> nodeRows() {
      Map<NodeKind, List<ExpectedSet.Node>> byKind = new EnumMap<>(NodeKind.class);
      expected
          .nodes()
          .forEach(n -> byKind.computeIfAbsent(n.kind(), k -> new ArrayList<>()).add(n));
      List<Row> rows = new ArrayList<>();
      for (Map.Entry<NodeKind, List<ExpectedSet.Node>> entry : byKind.entrySet()) {
        NodeKind kind = entry.getKey();
        List<ExpectedSet.Node> inScope =
            entry.getValue().stream().filter(n -> scope.covers(kind, n.id())).toList();
        if (inScope.isEmpty()) {
          rows.add(new Row(kind.name(), false, entry.getValue().size(), 0, 0, "미구현"));
          continue;
        }
        int found = 0;
        int located = 0;
        for (ExpectedSet.Node n : inScope) {
          CodeNode hit = graph.nodes().get(n.id());
          if (hit == null) {
            missed.add(n.id() + " (" + kind + ") @ " + n.file() + ":" + n.line());
            continue;
          }
          found++;
          String where = n.file() + ":" + n.line();
          if (where.equals(hit.location())) {
            located++;
          } else {
            mismatches.add(n.id() + " 기대 " + where + ", 실제 " + hit.location());
          }
        }
        rows.add(
            new Row(kind.name(), true, inScope.size(), found, 0, "위치 일치 " + located + "/" + found));
      }
      return rows;
    }
  }
}
