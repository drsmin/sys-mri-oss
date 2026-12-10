package io.github.drsmin.sysmri.core.snapshot;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 소비자(MCP·웹)가 함께 읽는 스냅샷 하나(FR-40: 읽기 전용, FR-45: 같은 core 질의). 탐색은 메모리 그래프({@link GraphQuery}), 검색은
 * 저장소({@link GraphStore#search})가 한다(D-010). 원문 루트가 없으면 원문 조회는 이유를 말하고 거절한다({@link SourceWindow}).
 * 패턴 분류·기술 스택은 처음 물을 때 한 번 계산해 둔다(D-023).
 */
public final class SnapshotContext {

  private final GraphStore store;
  private final SnapshotRef ref;
  private final GraphQuery query;
  private final Path sourceRoot;
  private final Map<String, List<CodeEdge>> out = new HashMap<>();
  private final Map<String, List<CodeEdge>> in = new HashMap<>();
  private final PatternRules rules;
  private EolTable eol;
  private TechStack stack;
  private final Map<QueryOptions, CrudMatrix> crud = new HashMap<>();
  private PatternClassifier classifier;
  private Classification classification;
  private DifficultyWeights weights = DifficultyWeights.defaults();
  private io.github.drsmin.sysmri.core.mri.MriCriteria mriCriteria =
      io.github.drsmin.sysmri.core.mri.MriCriteria.defaults();
  private DifficultyResult difficulty;
  private SnapshotContext previous;
  private Map<String, String> previousMeta = Map.of();
  private io.github.drsmin.sysmri.core.mri.MriDigest previousDigest;
  private java.util.List<io.github.drsmin.sysmri.core.mri.MriDigest> mriTrend = java.util.List.of();
  private SnapshotCache cache = new SnapshotCache(0);
  private io.github.drsmin.sysmri.core.tuning.SqlStats sqlStats =
      io.github.drsmin.sysmri.core.tuning.SqlStats.none();
  private io.github.drsmin.sysmri.core.tuning.SqlSchema sqlSchema =
      io.github.drsmin.sysmri.core.tuning.SqlSchema.none();
  private boolean sqlTuningInReport = true;
  private io.github.drsmin.sysmri.core.tuning.SqlTuning sqlTuning;

  /**
   * @param store 스냅샷이 든 저장소(검색용). 닫는 것은 부른 쪽 몫
   * @param ref 스냅샷
   * @param graph {@code store.load(ref)} 로 올린 그래프
   * @param sourceRoot 분석 루트(원문 조회용). 모르면 null
   */
  public SnapshotContext(GraphStore store, SnapshotRef ref, CodeGraph graph, Path sourceRoot) {
    this(store, ref, graph, sourceRoot, PatternRules.empty());
  }

  /**
   * @param rules 거래 패턴 규칙(기본 묶음 + 덮어쓰기). 분류는 처음 물을 때 한 번 한다
   */
  public SnapshotContext(
      GraphStore store, SnapshotRef ref, CodeGraph graph, Path sourceRoot, PatternRules rules) {
    this(store, ref, graph, sourceRoot, rules, EolTable.empty());
  }

  /**
   * @param eol 기술 스택 EOL·취약 목록(기본 목록 + 덧붙임)
   */
  public SnapshotContext(
      GraphStore store,
      SnapshotRef ref,
      CodeGraph graph,
      Path sourceRoot,
      PatternRules rules,
      EolTable eol) {
    this.eol = Objects.requireNonNull(eol, "eol");
    this.rules = Objects.requireNonNull(rules, "rules");
    this.store = Objects.requireNonNull(store, "store");
    this.ref = Objects.requireNonNull(ref, "ref");
    this.query = new GraphQuery(graph);
    this.sourceRoot = sourceRoot == null ? null : sourceRoot.toAbsolutePath().normalize();
    for (CodeEdge e : graph.edges()) {
      out.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e);
      in.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e);
    }
  }

  public GraphStore store() {
    return store;
  }

  public SnapshotRef ref() {
    return ref;
  }

  public GraphQuery query() {
    return query;
  }

  public CodeGraph graph() {
    return query.graph();
  }

  /**
   * 같은 저장소의 다른 스냅샷 문맥(D-130, 웹에서 브랜치 분석 결과를 골라 열 때) — 패턴 규칙·EOL 목록·난이도 가중치·결과서 기준은 이 문맥 것을 그대로 쓴다.
   * 지난 분석·실측 파일처럼 이 스냅샷에 묶인 것은 넘기지 않는다.
   *
   * @param sourceRoot 그 스냅샷의 원문 폴더. 모르면 null(원문 보기 꺼짐)
   */
  public synchronized SnapshotContext sibling(SnapshotRef other, CodeGraph graph, Path sourceRoot) {
    SnapshotContext c = new SnapshotContext(store, other, graph, sourceRoot, rules, eol);
    c.weights = weights;
    c.mriCriteria = mriCriteria;
    return c;
  }

  /**
   * 더 올린 스냅샷을 담아 둘 LRU(D-089). 기본은 크기 0(담지 않음).
   *
   * @param capacity 담아 둘 그래프 수
   */
  public synchronized SnapshotContext useSnapshotCache(int capacity) {
    this.cache = new SnapshotCache(capacity);
    return this;
  }

  /** 스냅샷 LRU. */
  public synchronized SnapshotCache snapshotCache() {
    return cache;
  }

  /**
   * 같은 저장소의 스냅샷 그래프. 지금 스냅샷이면 그 그래프, 아니면 LRU 를 거쳐 저장소에서(D-089).
   *
   * @return 저장소에 없으면 비어 있음
   */
  public java.util.Optional<CodeGraph> snapshotGraph(SnapshotRef other) {
    if (ref.equals(other)) {
      return java.util.Optional.of(graph());
    }
    return snapshotCache().load(store, other);
  }

  /** 원문 루트. 없으면 null. */
  public Path sourceRoot() {
    return sourceRoot;
  }

  /** 거래 패턴 분류기(규칙이 정해진 뒤 한 번 만든다). */
  public synchronized PatternClassifier classifier() {
    if (classifier == null) {
      classifier = new PatternClassifier(query, rules);
    }
    return classifier;
  }

  /** 전체 분류(처음 부를 때 계산해 둔다 — 스냅샷이 읽기 전용이라 바뀌지 않는다). */
  public synchronized Classification classification() {
    if (classification == null) {
      classification = classifier().classifyAll();
    }
    return classification;
  }

  /** CRUD 매트릭스(옵션별로 처음 부를 때 계산해 둔다). */
  public synchronized CrudMatrix crudMatrix(QueryOptions o) {
    return crud.computeIfAbsent(o, k -> CrudMatrix.of(query, k));
  }

  /** 기술 스택(처음 부를 때 묶어 둔다). */
  public synchronized TechStack techStack() {
    if (stack == null) {
      stack = TechStack.of(graph(), eol);
    }
    return stack;
  }

  /** 예외 목록을 바꿔 끼운다(D-078, 웹에서 예외를 고친 뒤·파일이 바뀐 뒤). 기술 스택·난이도는 다음에 물을 때 새로 묶고, 지난 분석에도 같은 목록을 준다. */
  public synchronized SnapshotContext useVulnExceptions(
      io.github.drsmin.sysmri.core.vuln.VulnExceptions list) {
    this.eol = eol.withExceptions(Objects.requireNonNull(list, "list"));
    this.stack = null;
    this.difficulty = null;
    if (previous != null) {
      previous.useVulnExceptions(list);
    }
    return this;
  }

  /** 난이도 가중치를 바꾼다(띄울 때 한 번, {@code --weights}). 계산해 둔 점수는 버린다. */
  /**
   * 지난 분석(D-074)을 붙인다: 같은 저장소·규칙·목록·가중치로 그 그래프를 읽는 형제 맥락을 만든다(원문 루트 없음). 결과서·웹 요약의 "지난 분석 대비"가 이것을
   * 쓴다.
   *
   * @param ref 지난 스냅샷 이름(표지용)
   * @param graph 지난 그래프
   * @param meta 지난 분석 머리 정보(분석 대상·작성일)
   */
  public synchronized SnapshotContext usePrevious(
      SnapshotRef ref, CodeGraph graph, Map<String, String> meta) {
    SnapshotContext p = new SnapshotContext(store, ref, graph, null, rules, eol);
    p.weights = weights;
    this.previous = p;
    this.previousMeta = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(meta));
    this.previousDigest = null;
    return this;
  }

  /** 지난 분석 대신 지난 결과서 요지(D-075)를 붙인다. 이미 계산된 값이라 이번 규칙으로 다시 계산하지 않는다(규칙 판이 다르면 비교에 밝힌다). */
  public synchronized SnapshotContext usePreviousDigest(
      io.github.drsmin.sysmri.core.mri.MriDigest digest) {
    this.previousDigest = Objects.requireNonNull(digest, "digest");
    this.previous = null;
    this.previousMeta = digest.meta();
    return this;
  }

  /** 붙인 지난 분석·요지를 뗀다. */
  public synchronized SnapshotContext clearPrevious() {
    this.previous = null;
    this.previousDigest = null;
    this.previousMeta = Map.of();
    return this;
  }

  /** 지난 결과서 요지. 없으면 null. */
  public synchronized io.github.drsmin.sysmri.core.mri.MriDigest previousDigest() {
    return previousDigest;
  }

  /** 지난 분석. 없으면 null. */
  public synchronized SnapshotContext previous() {
    return previous;
  }

  /** 지난 분석 머리 정보(순서 유지). 없으면 빈 값. */
  public synchronized Map<String, String> previousMeta() {
    return previousMeta;
  }

  /** 결과서 기준(D-076)을 바꾼다(띄울 때 한 번, {@code --criteria}). 결과서·요지·지난 분석 대비가 이 기준을 쓴다. */
  public synchronized SnapshotContext useMriCriteria(
      io.github.drsmin.sysmri.core.mri.MriCriteria c) {
    this.mriCriteria = Objects.requireNonNull(c, "criteria");
    this.sqlTuning = null; // 중요도는 기준 파일(sql.*)에서
    this.agentTuning = null;
    return this;
  }

  /**
   * SQL 튜닝 포인트(D-102) 설정(띄울 때 한 번): 실측 파일({@code --sql-stats})과 결과서에 장을 넣을지({@code --sql-tuning}).
   * MCP {@code sql_tuning}·웹 {@code /api/sql-tuning} 은 이 값과 상관없이 늘 답한다.
   */
  public synchronized SnapshotContext useSqlTuning(
      io.github.drsmin.sysmri.core.tuning.SqlStats stats, boolean inReport) {
    return useSqlTuning(stats, io.github.drsmin.sysmri.core.tuning.SqlSchema.none(), inReport);
  }

  /** 위와 같고 DDL({@code --ddl}, D-103)도 — 조건 컬럼 인덱스 확인. */
  public synchronized SnapshotContext useSqlTuning(
      io.github.drsmin.sysmri.core.tuning.SqlStats stats,
      io.github.drsmin.sysmri.core.tuning.SqlSchema schema,
      boolean inReport) {
    this.sqlStats = Objects.requireNonNull(stats, "stats");
    this.sqlSchema = Objects.requireNonNull(schema, "schema");
    this.sqlTuningInReport = inReport;
    this.sqlTuning = null;
    return this;
  }

  /** 붙인 DDL(D-103, 없으면 빈 것). 지난 분석에도 같은 DDL 로 규칙을 건다. */
  public synchronized io.github.drsmin.sysmri.core.tuning.SqlSchema sqlSchema() {
    return sqlSchema;
  }

  /** 결과서에 SQL 튜닝 장을 넣나(D-102). */
  public synchronized boolean sqlTuningInReport() {
    return sqlTuningInReport;
  }

  /** SQL 튜닝 포인트(D-102, 처음 부를 때 계산). 결과서 기준(sql.* 키)과 실측 파일을 쓴다. */
  public synchronized io.github.drsmin.sysmri.core.tuning.SqlTuning sqlTuning() {
    if (sqlTuning == null) {
      sqlTuning =
          io.github.drsmin.sysmri.core.tuning.SqlTuning.of(
              graph(),
              crudMatrix(io.github.drsmin.sysmri.core.mri.MriReports.CRUD_OPTIONS),
              sqlStats,
              sqlSchema,
              mriCriteria.sqlTuning());
    }
    return sqlTuning;
  }

  private io.github.drsmin.sysmri.core.agent.AgentTuning agentTuning;

  private io.github.drsmin.sysmri.core.agent.AgentTraces agentTraces =
      io.github.drsmin.sysmri.core.agent.AgentTraces.none();

  /** 에이전트 실행 트레이스(D-109, 띄울 때 한 번 {@code --agent-trace}). 결과서·MCP·웹이 같은 실측을 겹친다. */
  public synchronized SnapshotContext useAgentTraces(
      io.github.drsmin.sysmri.core.agent.AgentTraces traces) {
    this.agentTraces = Objects.requireNonNull(traces, "traces");
    this.agentTuning = null;
    return this;
  }

  /** 붙인 트레이스(없으면 빈 것). */
  public synchronized io.github.drsmin.sysmri.core.agent.AgentTraces agentTraces() {
    return agentTraces;
  }

  private io.github.drsmin.sysmri.core.quality.QualityCoverage coverage =
      io.github.drsmin.sysmri.core.quality.QualityCoverage.none();

  /** 실행 커버리지 보고서(D-123, 띄울 때 한 번 {@code --coverage}). 결과서·MCP·웹이 같은 실측을 겹친다. */
  public synchronized SnapshotContext useCoverage(
      io.github.drsmin.sysmri.core.quality.QualityCoverage c) {
    this.coverage = Objects.requireNonNull(c, "coverage");
    return this;
  }

  /** 붙인 커버리지(없으면 빈 것). */
  public synchronized io.github.drsmin.sysmri.core.quality.QualityCoverage coverage() {
    return coverage;
  }

  private io.github.drsmin.sysmri.core.contrib.ContribInput contrib =
      io.github.drsmin.sysmri.core.contrib.ContribInput.none();

  /** 형상 이력·별칭 표(D-127, 띄울 때 한 번 {@code --git}·{@code --git-history}·{@code --authors}). */
  public synchronized SnapshotContext useContrib(
      io.github.drsmin.sysmri.core.contrib.ContribInput c) {
    this.contrib = Objects.requireNonNull(c, "contrib");
    return this;
  }

  /** 붙인 형상 이력(없으면 빈 것). */
  public synchronized io.github.drsmin.sysmri.core.contrib.ContribInput contrib() {
    return contrib;
  }

  private io.github.drsmin.sysmri.core.agent.AgentEvalSet agentEvalSet;
  private io.github.drsmin.sysmri.core.agent.AgentEval agentEval;

  /**
   * 평가 회귀(D-116, 띄울 때 한 번): 트레이스에서 뽑은 세트, {@code --cases} 를 주면 그 세트와 견준 결과(없으면 null). MCP {@code
   * agent_eval} 이 쓴다.
   */
  public synchronized SnapshotContext useAgentEval(
      io.github.drsmin.sysmri.core.agent.AgentEvalSet set,
      io.github.drsmin.sysmri.core.agent.AgentEval eval) {
    this.agentEvalSet = set;
    this.agentEval = eval;
    return this;
  }

  public synchronized io.github.drsmin.sysmri.core.agent.AgentEvalSet agentEvalSet() {
    return agentEvalSet;
  }

  public synchronized io.github.drsmin.sysmri.core.agent.AgentEval agentEval() {
    return agentEval;
  }

  /** 에이전트 구조와 튜닝 포인트(D-108, 처음 부를 때 계산). 결과서 기준(agent.* 키)과 트레이스(D-109)를 쓴다. */
  public synchronized io.github.drsmin.sysmri.core.agent.AgentTuning agentTuning() {
    if (agentTuning == null) {
      agentTuning =
          io.github.drsmin.sysmri.core.agent.AgentTuning.of(
              graph(), mriCriteria.agentTuning(), agentTraces);
    }
    return agentTuning;
  }

  /** 결과서 기준(D-076). */
  public synchronized io.github.drsmin.sysmri.core.mri.MriCriteria mriCriteria() {
    return mriCriteria;
  }

  /** 추이(D-077)에 쓸 지난 회차 요지들(띄울 때 한 번, {@code --trend}). 이 스냅샷이 마지막 회차가 된다. 빈 목록이면 추이가 없다. */
  public synchronized SnapshotContext useMriTrend(
      java.util.List<io.github.drsmin.sysmri.core.mri.MriDigest> rounds) {
    this.mriTrend = java.util.List.copyOf(rounds);
    return this;
  }

  /** 추이(D-077)의 지난 회차 요지들. */
  public synchronized java.util.List<io.github.drsmin.sysmri.core.mri.MriDigest> mriTrend() {
    return mriTrend;
  }

  public synchronized SnapshotContext useDifficultyWeights(DifficultyWeights w) {
    this.weights = Objects.requireNonNull(w, "weights");
    this.difficulty = null;
    if (previous != null) {
      previous.useDifficultyWeights(w);
    }
    return this;
  }

  /** 현대화 난이도(D-025, 처음 부를 때 계산해 둔다). */
  public synchronized DifficultyResult difficulty() {
    if (difficulty == null) {
      difficulty = new DifficultyScorer(query, classification(), techStack(), weights).score();
    }
    return difficulty;
  }

  /** 이 노드에서 나가는 엣지. */
  public List<CodeEdge> outgoing(String id) {
    return out.getOrDefault(id, List.of());
  }

  /** 이 노드로 들어오는 엣지. */
  public List<CodeEdge> incoming(String id) {
    return in.getOrDefault(id, List.of());
  }

  /**
   * 이름 찾기(FR-24): 공백으로 나눈 낱말이 이름 또는 id 에 모두 든 노드. 이름이 같은 것 → 앞부분이 같은 것 → 포함하는 것 → id 순.
   *
   * @param query 이름 조각(비면 종류·언어만으로 거른다)
   * @param kinds 비면 전부
   * @param language 언어 플러그인 id. null 이면 전부
   */
  public List<CodeNode> findNodes(String query, Set<NodeKind> kinds, String language) {
    String q = query == null ? "" : query.trim();
    List<String> words =
        q.isEmpty() ? List.of() : List.of(q.toLowerCase(Locale.ROOT).split("\\s+"));
    return graph().nodes().values().stream()
        .filter(n -> kinds.isEmpty() || kinds.contains(n.kind()))
        .filter(n -> language == null || n.language().equalsIgnoreCase(language))
        .filter(n -> containsAll(n.name(), words) || containsAll(n.id(), words))
        .sorted(Comparator.comparingInt((CodeNode n) -> rank(n, q)).thenComparing(CodeNode::id))
        .toList();
  }

  /** 원문 창(FR-34·44). 루트를 모르면 이유를 말하는 예외. */
  public SourceWindow source() {
    if (sourceRoot == null) {
      throw new IllegalArgumentException(
          "원문 루트를 모른다 — --src <분석 루트> 또는 --root <분석 루트> 로 띄워야 원문을 볼 수 있다");
    }
    return new SourceWindow(sourceRoot);
  }

  private static int rank(CodeNode n, String q) {
    String name = n.name().toLowerCase(Locale.ROOT);
    String lq = q.toLowerCase(Locale.ROOT);
    if (name.equals(lq)) {
      return 0;
    }
    if (name.startsWith(lq)) {
      return 1;
    }
    return name.contains(lq) ? 2 : 3;
  }

  private static boolean containsAll(String s, List<String> words) {
    String l = s.toLowerCase(Locale.ROOT);
    return words.stream().allMatch(l::contains);
  }
}
