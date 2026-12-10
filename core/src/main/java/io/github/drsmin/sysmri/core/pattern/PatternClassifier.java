package io.github.drsmin.sysmri.core.pattern;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.FlowPath;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.Hop;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.TraceResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * 거래 패턴 분류기(FR-80~83, D-021). 진입점마다 {@link GraphQuery#traceFrom} 경로를 단계 순서로 바꾸고, 정식 패턴·승인 변형에 정렬한다.
 * 그래프와 규칙만 입력이라 같은 입력·같은 규칙 버전이면 결과가 같고, 규칙을 바꿔도 다시 분석하지 않고 분류만 다시 한다(FR-85).
 */
public final class PatternClassifier {

  /** 한 진입점에서 보는 경로 상한 — 넘으면 거래에 truncated 표시. */
  static final int PATH_LIMIT = 500;

  private final GraphQuery query;
  private final PatternRules rules;
  private final RoleResolver roles;
  private final PatternLanguages languages;
  private final QueryOptions options =
      new QueryOptions(16, Confidence.LOW, PATH_LIMIT, java.util.Set.of());

  public PatternClassifier(GraphQuery query, PatternRules rules) {
    this.query = query;
    this.rules = rules;
    this.roles = new RoleResolver(query.graph(), rules);
    this.languages = new PatternLanguages(rules);
  }

  public PatternRules rules() {
    return rules;
  }

  /** 모든 진입점을 분류한다(id 순). */
  public Classification classifyAll() {
    List<Transaction> out = new ArrayList<>();
    query.graph().nodes().values().stream()
        .filter(n -> n.kind() == NodeKind.ENTRYPOINT)
        .map(CodeNode::id)
        .sorted()
        .forEach(id -> out.add(classify(id)));
    return new Classification(rules, out);
  }

  /**
   * 진입점 하나.
   *
   * @throws IllegalArgumentException 없는 노드
   */
  public Transaction classify(String entry) {
    CodeNode node = query.node(entry);
    TraceResult trace = query.traceFrom(entry, options);
    Map<String, List<FlowPath>> groups = new LinkedHashMap<>();
    Map<String, List<Step>> stepsOf = new LinkedHashMap<>();
    for (FlowPath p : trace.paths()) {
      List<Step> steps = steps(p);
      String key = String.join(">", steps.stream().map(Step::stage).toList());
      groups.computeIfAbsent(key, k -> new ArrayList<>()).add(p);
      stepsOf.putIfAbsent(key, steps);
    }
    List<Flow> flows = new ArrayList<>();
    groups.forEach((key, paths) -> flows.add(flow(stepsOf.get(key), paths)));
    return summarize(node, trace, flows);
  }

  private Transaction summarize(CodeNode node, TraceResult trace, List<Flow> flows) {
    PatternDef best = null;
    int bestRate = -1;
    int min = flows.isEmpty() ? 0 : 100;
    boolean allFull = !flows.isEmpty();
    boolean anyVariant = false;
    for (Flow f : flows) {
      min = Math.min(min, f.rate());
      allFull &= f.classified() && f.match().full();
      anyVariant |= f.classified() && f.match().variant() != null;
      if (f.classified() && f.rate() > bestRate) {
        best = f.match().pattern();
        bestRate = f.rate();
      }
    }
    Transaction.Level level;
    if (best == null) {
      level = Transaction.Level.NONE;
    } else if (allFull) {
      level = anyVariant ? Transaction.Level.VARIANT : Transaction.Level.FULL;
    } else {
      level = Transaction.Level.PARTIAL;
    }
    return new Transaction(
        node.id(),
        node.name(),
        node.location(),
        flows,
        trace.endpoints(),
        trace.truncated(),
        best,
        level,
        min,
        rules.exemption(node.id()));
  }

  private Flow flow(List<Step> steps, List<FlowPath> paths) {
    TreeSet<String> codes = new TreeSet<>();
    TreeSet<String> unroled = new TreeSet<>();
    for (FlowPath p : paths) {
      for (Hop h : p.hops()) {
        if (h.transactionCode() != null) {
          codes.add(h.transactionCode());
        }
      }
      for (String id : p.nodes()) {
        if (roles.role(id).role() == null) {
          unroled.add(id);
        }
      }
    }
    List<String> ids = new ArrayList<>();
    paths.forEach(p -> ids.addAll(p.nodes()));
    Match m = best(steps, PatternLanguages.languages(query.graph().nodes(), ids));
    boolean classified = m != null && (m.variant() != null || m.rate() >= rules.floor());
    return new Flow(
        steps, paths.size(), List.copyOf(codes), paths.get(0), List.copyOf(unroled), m, classified);
  }

  /** 승인 변형이 먼저, 그다음 일치율 높은 순 → 어긋남 적은 순 → 흐름 언어에 묶인 패턴 → 규칙 파일 순. */
  private Match best(List<Step> steps, java.util.Set<String> langs) {
    List<String> names = steps.stream().map(Step::stage).toList();
    List<PatternDef> enabled = rules.enabledPatterns();
    for (Variant v : rules.variants()) {
      for (PatternDef p : enabled) {
        if (p.id().equals(v.patternId()) && v.stages().equals(names)) {
          Match base = Aligner.align(steps, p);
          return new Match(p, v, 100, base.deviations(), base.skipped());
        }
      }
    }
    Match best = null;
    for (PatternDef p : enabled) {
      if (!languages.fits(p, langs)) {
        continue;
      }
      Match m = Aligner.align(steps, p);
      if (best == null || better(m, best, langs)) {
        best = m;
      }
    }
    return best;
  }

  /** 일치율 → 어긋남 → 같은 점수면 흐름 언어에 묶인 패턴(PHP03)을 언어 안 가리는 패턴(P08)보다 앞에(D-142). */
  private boolean better(Match m, Match best, java.util.Set<String> langs) {
    if (m.rate() != best.rate()) {
      return m.rate() > best.rate();
    }
    if (m.deviations().size() != best.deviations().size()) {
      return m.deviations().size() < best.deviations().size();
    }
    return languages.bound(m.pattern(), langs) && !languages.bound(best.pattern(), langs);
  }

  /**
   * 분류가 보는 그대로의 경로 추적(경로 상한 {@value #PATH_LIMIT}). 흐름은 단계 순서로 묶여 경로를 다 싣지 않으므로, 경로 단위로 다시 볼 때 쓴다.
   */
  public TraceResult trace(String entry) {
    return query.traceFrom(entry, options);
  }

  /** 경로 → 단계. 역할 없는 노드는 빼고, 같은 단계가 연달아 나오면 하나로 접는다. */
  public List<Step> steps(FlowPath p) {
    List<Step> out = new ArrayList<>();
    if (p.hops().isEmpty()) {
      return out;
    }
    addNode(out, p.hops().get(0).from());
    for (Hop h : p.hops()) {
      String c = roles.connector(h.attributes(), h.kind());
      if (c != null) {
        add(out, new Step(c, h.from(), h.location(), "edge " + h.kind()));
      }
      addNode(out, h.to());
    }
    return out;
  }

  private void addNode(List<Step> out, String id) {
    RoleResolver.Hit hit = roles.role(id);
    if (hit.role() != null) {
      add(out, new Step(hit.role(), id, query.node(id).location(), hit.basis()));
    }
  }

  private static void add(List<Step> out, Step s) {
    if (out.isEmpty() || !out.get(out.size() - 1).stage().equals(s.stage())) {
      out.add(s);
    }
  }

  /**
   * 진입점 찾기: 정확한 id → id 끝 일치 → 이름·id 일부 일치(대소문자 무시). LLM·사람이 {@code balance.jsp}·{@code 잔액 조회} 처럼
   * 줘도 된다.
   *
   * @throws IllegalArgumentException 없거나 후보가 여럿
   */
  public String resolveEntry(String text) {
    if (query.graph().nodes().containsKey(text)) {
      return text;
    }
    List<CodeNode> entries =
        query.graph().nodes().values().stream()
            .filter(n -> n.kind() == NodeKind.ENTRYPOINT)
            .toList();
    List<String> hits =
        entries.stream().map(CodeNode::id).filter(id -> id.endsWith(text)).sorted().toList();
    if (hits.isEmpty()) {
      String q = text.toLowerCase(Locale.ROOT);
      hits =
          entries.stream()
              .filter(
                  n ->
                      n.id().toLowerCase(Locale.ROOT).contains(q)
                          || n.name().toLowerCase(Locale.ROOT).contains(q))
              .map(CodeNode::id)
              .sorted()
              .toList();
    }
    if (hits.size() == 1) {
      return hits.get(0);
    }
    if (hits.isEmpty()) {
      throw new IllegalArgumentException(
          "진입점을 못 찾았다: " + text + " — find_nodes(kind=ENTRYPOINT) 로 목록을 본다");
    }
    throw new IllegalArgumentException("진입점 후보가 여럿이다 — 하나를 id 로 준다: " + hits);
  }
}
