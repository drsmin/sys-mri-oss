package io.github.drsmin.sysmri.core.tuning;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * SQL 튜닝 포인트 진단(D-102). 그래프에 이미 모은 SQL(QUERY 노드 — 매퍼 XML·JSP·JDBC)에 정적 규칙을 걸고({@link SqlRules}),
 * 반복문 안 호출(언어 플러그인이 CALLS·EXECUTES 에 붙인 {@code java.loop})을 N+1 의심으로 잇고, 실측 파일({@link SqlStats})이
 * 있으면 맞춘 SQL 의 소견을 확정(실측)으로 올린다. 새 분석은 없다 — 같은 그래프 → 같은 소견.
 *
 * @param findings 소견(중요도 → 확인 수준 → 규칙 → 문장 id 순)
 * @param queries 살펴본 SQL 수
 * @param stats 붙인 실측 출처(없으면 빈 목록)
 * @param matched 실측 행 중 SQL 에 맞춘 수
 * @param unmatched 못 맞춘 실측 행
 * @param matches SQL 노드 id → 맞춘 방법(key·text·guess)
 * @param ddl 붙인 DDL 요약(D-103, 없으면 빈 문자열)
 */
public record SqlTuning(
    List<SqlFinding> findings,
    int queries,
    List<String> stats,
    int matched,
    List<SqlStats.Row> unmatched,
    Map<String, String> matches,
    String ddl) {

  /** 반복 몸체 안 호출 지점 속성(언어 플러그인, D-102). Java 는 {@code java.loop}, 그 밖 언어는 {@code loop}(D-107). */
  static final String LOOP = "java.loop";

  /** 언어 중립 반복 속성(D-107). */
  static final String LOOP_ANY = "loop";

  /** 엣지의 반복문 위치(없으면 null). */
  static String loopOf(CodeEdge e) {
    String l = e.attributes().get(LOOP);
    return l != null ? l : e.attributes().get(LOOP_ANY);
  }

  private static final List<String> WRITES = List.of("INSERT", "UPDATE", "DELETE", "MERGE");

  /** 반복 호출에서 SQL 까지 따라가는 깊이. */
  static final int LOOP_DEPTH = 4;

  /** 중요도 순서. */
  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  private static final Pattern FULL_PLAN =
      Pattern.compile(
          "(?i)TABLE\\s+ACCESS\\s+(?:STORAGE\\s+)?FULL|FULL\\s+(?:TABLE\\s+)?SCAN|\\btype\\s*[:=]?\\s*(?:ALL|index)\\b|Seq\\s+Scan|INDEX\\s+FULL\\s+SCAN"
              + "|\\bTable\\s+scan\\s+on\\b|\\bIndex\\s+scan\\s+on\\b");

  public SqlTuning {
    findings = List.copyOf(findings);
    stats = List.copyOf(stats);
    unmatched = List.copyOf(unmatched);
    matches = Map.copyOf(matches);
  }

  /**
   * 문자열 치환({@code ${}}) 소견의 갈래(D-119 코드 보안 점검이 같은 근거를 SQL 인젝션으로 다시 쓴다): 치환이 없으면 null, 페이징 자리에만 있으면
   * {@code paging}, 그 밖이면 빈 문자열.
   */
  public static String substVariant(Map<String, String> attrs) {
    for (SqlRules.Hit h : SqlRules.check(attrs)) {
      if (h.rule() == SqlRule.SUBST) {
        return h.variant() == null ? "" : h.variant();
      }
    }
    return null;
  }

  /** 실측 없이. */
  public static SqlTuning of(CodeGraph graph, CrudMatrix crud, SqlTuningConfig cfg) {
    return of(graph, crud, SqlStats.none(), cfg);
  }

  /** DDL 없이. */
  public static SqlTuning of(
      CodeGraph graph, CrudMatrix crud, SqlStats stats, SqlTuningConfig cfg) {
    return of(graph, crud, stats, SqlSchema.none(), cfg);
  }

  /**
   * @param crud 화면·거래 → SQL 을 잇는 데 쓴다(결과서·웹과 같은 매트릭스)
   * @param stats 실측(없으면 {@link SqlStats#none()})
   * @param schema DDL 의 테이블·인덱스(D-103, 없으면 {@link SqlSchema#none()}) — 조건 컬럼 인덱스 확인과 인덱스 계열 소견 근거에
   *     쓴다
   */
  public static SqlTuning of(
      CodeGraph graph, CrudMatrix crud, SqlStats stats, SqlSchema schema, SqlTuningConfig cfg) {
    List<CodeNode> queries =
        new TreeMap<>(graph.nodes())
            .values().stream().filter(n -> n.kind() == NodeKind.QUERY).toList();
    Sink sink = new Sink(cfg, entries(crud));
    for (CodeNode q : queries) {
      for (SqlRules.Hit h : SqlRules.check(q.attributes())) {
        String ev =
            h.rule().index()
                ? SqlIndexCheck.annotate(h.evidence(), q.attributes(), schema)
                : h.evidence();
        sink.add(h.rule(), h.variant(), h.certainty(), q, "", ev);
      }
      for (SqlRules.Hit h : SqlIndexCheck.check(q.attributes(), schema)) {
        sink.add(h.rule(), h.variant(), h.certainty(), q, "", h.evidence());
      }
    }
    loops(graph, sink);
    Map<String, String> matches = new TreeMap<>();
    List<SqlStats.Row> unmatched = new ArrayList<>();
    Map<String, List<SqlStats.Row>> byNode = new TreeMap<>();
    Map<String, CodeNode> nodes = new HashMap<>();
    for (SqlStats.Row r : stats.rows()) {
      SqlMatch.Result m = SqlMatch.match(r, queries);
      if (m.node() == null) {
        unmatched.add(r);
        continue;
      }
      byNode.computeIfAbsent(m.node().id(), k -> new ArrayList<>()).add(r);
      nodes.put(m.node().id(), m.node());
      // 같은 SQL 에 방법이 섞이면 가장 약한 것(guess)을 남긴다 — 확인 수준을 부풀리지 않는다
      matches.merge(
          m.node().id(),
          m.method(),
          (x, y) -> x.equals("guess") || y.equals("guess") ? "guess" : x);
    }
    byNode.forEach(
        (id, rows) -> measured(nodes.get(id), SqlMatch.merge(rows), matches.get(id), sink));
    List<SqlFinding> list = new ArrayList<>(sink.out.values());
    list.sort(ORDER);
    return new SqlTuning(
        list,
        queries.size(),
        stats.source(),
        stats.rows().size() - unmatched.size(),
        unmatched,
        matches,
        ddl(schema));
  }

  /** "schema.sql · 테이블 6 · 인덱스 7"(없으면 빈 문자열). */
  static String ddl(SqlSchema s) {
    if (s.isEmpty()) {
      return "";
    }
    return String.join(", ", s.source())
        + " · 테이블 "
        + s.tables().size()
        + " · 인덱스 "
        + s.indexCount();
  }

  /** 결과서·JSON 정렬. */
  public static final Comparator<SqlFinding> ORDER =
      Comparator.comparingInt((SqlFinding f) -> rank(f.level()))
          .thenComparing(SqlFinding::certainty)
          .thenComparing(SqlFinding::rule)
          .thenComparing(SqlFinding::name)
          .thenComparing(SqlFinding::sql);

  static int rank(String level) {
    int i = LEVELS.indexOf(level);
    return i < 0 ? LEVELS.size() : i;
  }

  /** SQL 노드 id → 닿는 화면·거래(이름 순). 화면은 이름, 거래는 거래코드. */
  static Map<String, List<String>> entries(CrudMatrix crud) {
    Map<String, TreeSet<String>> m = new HashMap<>();
    if (crud != null) {
      for (CrudMatrix.Row r : crud.screens()) {
        r.cells().values().forEach(c -> c.queries().forEach(q -> put(m, q, r.name())));
      }
      for (CrudMatrix.Row r : crud.transactions()) {
        r.cells().values().forEach(c -> c.queries().forEach(q -> put(m, q, r.id())));
      }
    }
    Map<String, List<String>> out = new HashMap<>();
    m.forEach((k, v) -> out.put(k, List.copyOf(v)));
    return out;
  }

  private static void put(Map<String, TreeSet<String>> m, String q, String entry) {
    m.computeIfAbsent(q, k -> new TreeSet<>()).add(entry);
  }

  /** 소견 모으기: 규칙·SQL 하나에 하나, 꺼 둔 규칙은 뺀다. */
  private static final class Sink {
    final Map<String, SqlFinding> out = new LinkedHashMap<>();
    final SqlTuningConfig cfg;
    final Map<String, List<String>> entries;

    Sink(SqlTuningConfig cfg, Map<String, List<String>> entries) {
      this.cfg = cfg;
      this.entries = entries;
    }

    void add(SqlRule rule, String variant, Certainty c, CodeNode q, String site, String evidence) {
      String key = rule.id() + "|" + q.id();
      if (cfg.off(rule) || out.containsKey(key)) {
        return;
      }
      out.put(
          key,
          new SqlFinding(
              rule,
              cfg.level(rule, variant),
              c,
              q.id(),
              q.attributes().getOrDefault("sql.key", q.name()),
              q.location(),
              site,
              evidence,
              entries.getOrDefault(q.id(), List.of()),
              ""));
    }
  }

  /** 반복 몸체 안 호출(java.loop) → 그 대상에서 {@value #LOOP_DEPTH} 단계 안에 닿는 SQL. */
  private static void loops(CodeGraph graph, Sink sink) {
    Map<String, List<CodeEdge>> next = new HashMap<>();
    List<CodeEdge> loopEdges = new ArrayList<>();
    for (CodeEdge e : graph.edges()) {
      if (e.kind() == EdgeKind.CALLS || e.kind() == EdgeKind.EXECUTES) {
        next.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e);
        if (loopOf(e) != null) {
          loopEdges.add(e);
        }
      }
    }
    loopEdges.sort(Comparator.comparing((CodeEdge e) -> loopOf(e)).thenComparing(CodeEdge::to));
    for (CodeEdge e : loopEdges) {
      String site = loopOf(e);
      reach(graph, next, e.to())
          .forEach(
              (id, depth) -> {
                CodeNode n = graph.nodes().get(id);
                String type = n.attributes().getOrDefault("sql.type", "");
                boolean read = type.equals("SELECT");
                if (read || WRITES.contains(type)) {
                  sink.add(
                      read ? SqlRule.LOOP_SELECT : SqlRule.LOOP_WRITE,
                      null,
                      Certainty.INFERRED,
                      n,
                      site,
                      "반복문 안 호출 " + site + (depth > 1 ? " → " + depth + "단계 아래" : ""));
                }
              });
    }
  }

  /** {@code start} 에서 CALLS·EXECUTES 로 {@value #LOOP_DEPTH} 단계 안에 닿는 SQL 노드 → 단계(발견 순). */
  private static Map<String, Integer> reach(
      CodeGraph graph, Map<String, List<CodeEdge>> next, String start) {
    Map<String, Integer> seen = new LinkedHashMap<>();
    Map<String, Integer> found = new LinkedHashMap<>();
    Deque<String> todo = new ArrayDeque<>(List.of(start));
    seen.put(start, 1);
    while (!todo.isEmpty()) {
      String id = todo.poll();
      CodeNode n = graph.nodes().get(id);
      int d = seen.get(id);
      if (n != null && n.kind() == NodeKind.QUERY) {
        found.put(id, d);
      } else if (n != null && d < LOOP_DEPTH) {
        for (CodeEdge x : next.getOrDefault(id, List.of())) {
          if (seen.putIfAbsent(x.to(), d + 1) == null) {
            todo.add(x.to());
          }
        }
      }
    }
    return found;
  }

  /** 실측이 맞은 SQL 하나: 느림·전체 스캔 소견, 그 SQL 의 다른 소견에 실측 값을 붙이고 인덱스 계열은 확정(실측)으로. */
  private static void measured(CodeNode q, SqlStats.Row r, String method, Sink sink) {
    boolean sure = !method.equals("guess");
    Certainty c = sure ? Certainty.MEASURED : Certainty.INFERRED;
    String note = note(r, method);
    boolean fullPlan = FULL_PLAN.matcher(r.plan()).find();
    if (r.avgMs() >= sink.cfg.slowMs()) {
      sink.add(SqlRule.MEASURED_SLOW, null, c, q, "", note);
    }
    if (fullPlan) {
      sink.add(SqlRule.MEASURED_FULLSCAN, null, c, q, "", "실행 계획: " + r.plan());
    } else if (r.examined() >= sink.cfg.scanRows()
        && r.examined() / Math.max(1, r.rows()) >= sink.cfg.scanRatio()) {
      String ev =
          String.format(
              Locale.ROOT, "읽은 행 %,.0f / 돌려준 행 %,.0f", r.examined(), Math.max(0, r.rows()));
      sink.add(SqlRule.MEASURED_FULLSCAN, null, Certainty.INFERRED, q, "", ev);
    }
    boolean upgrade = sure && fullPlan;
    sink.out.replaceAll(
        (k, f) -> {
          if (!f.sql().equals(q.id())) {
            return f;
          }
          boolean up = upgrade && f.rule().index() && f.certainty() != Certainty.MEASURED;
          return f.withCertainty(up ? Certainty.MEASURED : f.certainty(), note);
        });
  }

  /** 실측 요약 한 줄. */
  static String note(SqlStats.Row r, String method) {
    List<String> parts = new ArrayList<>();
    if (r.execs() > 0) {
      parts.add(String.format(Locale.ROOT, "실행 %,d회", r.execs()));
    }
    if (r.avgMs() >= 0) {
      parts.add(String.format(Locale.ROOT, "평균 %,.0fms", r.avgMs()));
    }
    if (r.maxMs() >= 0) {
      parts.add(String.format(Locale.ROOT, "최대 %,.0fms", r.maxMs()));
    }
    if (r.rows() >= 0) {
      parts.add(String.format(Locale.ROOT, "행 %,.0f", r.rows()));
    }
    if (r.examined() >= 0) {
      parts.add(String.format(Locale.ROOT, "읽은 행 %,.0f", r.examined()));
    }
    if (!r.plan().isBlank()) {
      parts.add("계획 " + r.plan());
    }
    String how =
        switch (method) {
          case "key" -> "문장 id 로 맞춤";
          case "text" -> "SQL 문장으로 맞춤";
          default -> "동적 SQL 이라 낱말로 맞춤(추정)";
        };
    return String.join(" · ", parts) + " [" + how + ", " + r.where() + "]";
  }

  /** 중요도별 수(높음·중간·참고 순). */
  public Map<String, Long> byLevel() {
    Map<String, Long> m = new LinkedHashMap<>();
    LEVELS.forEach(l -> m.put(l, findings.stream().filter(f -> f.level().equals(l)).count()));
    return m;
  }

  /** 확인 수준별 수. */
  public Map<Certainty, Long> byCertainty() {
    Map<Certainty, Long> m = new LinkedHashMap<>();
    for (Certainty c : Certainty.values()) {
      m.put(c, findings.stream().filter(f -> f.certainty() == c).count());
    }
    return m;
  }

  /** 소견이 하나라도 있는 SQL 수. */
  public long sqlsWithFindings() {
    return findings.stream().map(SqlFinding::sql).distinct().count();
  }
}
