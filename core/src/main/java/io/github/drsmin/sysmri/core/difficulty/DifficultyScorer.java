package io.github.drsmin.sysmri.core.difficulty;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.stack.StackEvidence;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 현대화 난이도 계산기(FR-110~113, D-025). 입력은 그래프 질의·패턴 분류·기술 스택·가중치뿐이고 순서가 정해진 자료만 써서 같은 입력이면 같은
 * 점수다(FR-112). LLM 은 관여하지 않는다(FR-115 는 설명만).
 */
public final class DifficultyScorer {

  /** 거래 경로를 보는 범위 — 패턴 분류기(D-021)와 같다. */
  private static final QueryOptions TRACE = new QueryOptions(16, Confidence.LOW, 500, Set.of());

  private static final int DETAIL_LIMIT = 8;

  private final GraphQuery query;
  private final Classification classification;
  private final TechStack stack;
  private final DifficultyWeights weights;

  public DifficultyScorer(
      GraphQuery query, Classification classification, TechStack stack, DifficultyWeights weights) {
    this.query = query;
    this.classification = classification;
    this.stack = stack;
    this.weights = weights;
  }

  /** 거래·모듈·시스템 점수 전부. */
  public DifficultyResult score() {
    Modules modules = Modules.of(query.graph(), weights.moduleMarkers());
    Map<String, List<CodeEdge>> outgoing = new HashMap<>();
    for (CodeEdge e : query.graph().edges()) {
      outgoing.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e);
    }
    List<TransactionFacts> facts = new ArrayList<>();
    for (Transaction t : classification.transactions()) {
      facts.add(
          TransactionFacts.of(t, query.traceFrom(t.entry(), TRACE), query, outgoing, modules));
    }
    Shared shared = Shared.of(facts);
    List<DebtItem> debt = debtItems(modules);
    List<TransactionScore> scores = new ArrayList<>();
    for (TransactionFacts f : facts) {
      scores.add(score(f, shared, debt));
    }
    List<TransactionScore> ranked = rank(scores);
    return new DifficultyResult(
        weights,
        classification.rules().version(),
        stack.eolAsOf(),
        ranked,
        ModuleAggregator.aggregate(ranked, facts, weights),
        mean(ranked.stream().mapToInt(TransactionScore::score).toArray()),
        meanComponents(ranked));
  }

  // ---- 거래 하나 ----

  private TransactionScore score(TransactionFacts f, Shared shared, List<DebtItem> debt) {
    List<Factor> factors = new ArrayList<>();
    complexity(f, factors);
    irregularity(f, factors);
    dependency(f, shared, factors);
    debt(f, debt, factors);
    Map<Component, Integer> comp = new EnumMap<>(Component.class);
    for (Component c : Component.values()) {
      comp.put(c, 0);
    }
    for (Factor x : factors) {
      comp.merge(x.component(), x.points(), Integer::sum);
    }
    comp.replaceAll((c, v) -> Math.min(100, v));
    Transaction t = f.tx();
    return new TransactionScore(
        t.entry(),
        t.name(),
        t.location(),
        t.patternId(),
        t.level().name(),
        t.rate(),
        total(comp),
        comp,
        factors,
        List.copyOf(f.moduleNodes().keySet()),
        0,
        false,
        notes(t));
  }

  private void complexity(TransactionFacts f, List<Factor> out) {
    out.add(factor("complexity.paths", f.paths(), List.of()));
    out.add(factor("complexity.length", f.longest(), List.of()));
    out.add(factor("complexity.functions", f.functions().size(), List.copyOf(f.functions())));
    out.add(factor("complexity.sql", f.queries().size(), List.copyOf(f.queries())));
    out.add(factor("complexity.dynamic", f.dynamic(), List.of()));
    out.add(factor("complexity.writes", f.writes().size(), List.copyOf(f.writes())));
    int flows = f.tx().flows().size();
    out.add(factor("complexity.flows", Math.max(0, flows - 1), List.of()));
  }

  private void irregularity(TransactionFacts f, List<Factor> out) {
    Transaction t = f.tx();
    String basis =
        t.patternId() == null
            ? "미분류"
            : t.patternId() + " " + t.level().name() + " " + t.rate() + "%";
    int mismatch = t.level() == Transaction.Level.NONE ? 100 : 100 - t.rate();
    out.add(factor("irregularity.mismatch", mismatch, List.of(basis)));
    out.add(factor("irregularity.missing", f.missingFlows(), List.of()));
    out.add(factor("irregularity.unroled", f.unroled().size(), List.copyOf(f.unroled())));
  }

  private void dependency(TransactionFacts f, Shared shared, List<Factor> out) {
    out.add(factor("dependency.external", f.mci().size(), List.copyOf(f.mci())));
    out.add(factor("dependency.codes", f.txCodes().size(), List.copyOf(f.txCodes())));
    out.add(factor("dependency.layouts", f.layouts().size(), List.copyOf(f.layouts())));
    List<String> tables = shared.tables(f);
    out.add(factor("dependency.shared_tables", tables.size(), tables));
    List<String> others = shared.codePartners(f);
    out.add(factor("dependency.shared_code", others.size(), others));
  }

  private void debt(TransactionFacts f, List<DebtItem> debt, List<Factor> out) {
    Map<String, List<String>> byStatus = new TreeMap<>();
    List<String> direct = new ArrayList<>();
    for (DebtItem d : debt) {
      if (d.modules().stream().noneMatch(f.moduleNodes()::containsKey)) {
        continue;
      }
      byStatus.computeIfAbsent(d.status(), k -> new ArrayList<>()).add(d.label());
      if (d.files().stream().anyMatch(f.files()::contains)) {
        direct.add(d.label());
      }
    }
    for (String status : List.of("VULNERABLE", "EOL", "LEGACY")) {
      List<String> items = byStatus.getOrDefault(status, List.of());
      out.add(factor("debt." + status.toLowerCase(java.util.Locale.ROOT), items.size(), items));
    }
    out.add(factor("debt.direct", direct.size(), direct));
  }

  private Factor factor(String key, int count, List<String> detail) {
    int points = weights.rule(key).points(count);
    List<String> d = detail.size() > DETAIL_LIMIT ? detail.subList(0, DETAIL_LIMIT) : detail;
    return new Factor(key, DifficultyWeights.label(key), count, points, d);
  }

  private int total(Map<Component, Integer> comp) {
    long sum = 0;
    long w = 0;
    for (Component c : Component.values()) {
      sum += (long) weights.weight(c) * comp.get(c);
      w += weights.weight(c);
    }
    return (int) Math.round((double) sum / w);
  }

  private static List<String> notes(Transaction t) {
    List<String> out = new ArrayList<>();
    if (t.exemption() != null) {
      out.add("의도된 비정형으로 표시됨(" + t.exemption().provenance().why() + ") — 점수는 그대로 센다");
    }
    if (t.truncated()) {
      out.add("경로가 상한에 걸려 일부만 셌다 — 실제는 더 어렵다");
    }
    if (t.flows().isEmpty()) {
      out.add("테이블·외부 연동까지 이어진 경로가 없다");
    }
    return out;
  }

  // ---- 순서(FR-113) ----

  private List<TransactionScore> rank(List<TransactionScore> scores) {
    List<TransactionScore> sorted = new ArrayList<>(scores);
    sorted.sort(
        Comparator.comparingInt(TransactionScore::score)
            .thenComparingInt(s -> s.component(Component.DEPENDENCY))
            .thenComparing(TransactionScore::entry));
    List<TransactionScore> out = new ArrayList<>();
    for (int i = 0; i < sorted.size(); i++) {
      TransactionScore s = sorted.get(i);
      boolean quick =
          s.score() <= weights.quickWin()
              && s.component(Component.DEPENDENCY) <= weights.quickWinDependency();
      out.add(s.ranked(i + 1, quick));
    }
    return out;
  }

  // ---- 기술 부채 항목 ----

  /**
   * EOL·취약·구식 항목 하나.
   *
   * @param label 이름 버전
   * @param status 가장 나쁜 상태
   * @param modules 근거가 있는 모듈
   * @param files 근거 파일
   */
  private record DebtItem(String label, String status, Set<String> modules, Set<String> files) {}

  private List<DebtItem> debtItems(Modules modules) {
    List<DebtItem> out = new ArrayList<>();
    for (StackItem i : stack.flagged()) {
      Set<String> mods = new TreeSet<>();
      Set<String> files = new TreeSet<>();
      for (StackEvidence e : i.evidence()) {
        String file = Modules.fileOf(e.location());
        if (!file.isEmpty()) {
          files.add(file);
          mods.add(modules.moduleOf(file));
        }
      }
      out.add(new DebtItem(i.label(), worst(i), mods, files));
    }
    return out;
  }

  /** VULNERABLE > EOL > LEGACY. */
  private static String worst(StackItem i) {
    List<String> order = List.of("VULNERABLE", "EOL", "LEGACY");
    return i.eol().stream()
        .map(s -> s.status())
        .filter(order::contains)
        .min(Comparator.comparingInt(order::indexOf))
        .orElse("LEGACY");
  }

  // ---- 평균 ----

  static int mean(int[] values) {
    if (values.length == 0) {
      return 0;
    }
    long sum = 0;
    for (int v : values) {
      sum += v;
    }
    return (int) Math.round((double) sum / values.length);
  }

  private static Map<Component, Integer> meanComponents(List<TransactionScore> s) {
    Map<Component, Integer> m = new EnumMap<>(Component.class);
    for (Component c : Component.values()) {
      m.put(c, mean(s.stream().mapToInt(x -> x.component(c)).toArray()));
    }
    return m;
  }

  /** 거래끼리 함께 쓰는 테이블·메서드. */
  private record Shared(Map<String, Set<String>> tableUsers, Map<String, Set<String>> codeUsers) {

    static Shared of(List<TransactionFacts> facts) {
      Map<String, Set<String>> tables = new TreeMap<>();
      Map<String, Set<String>> code = new TreeMap<>();
      Set<String> written = new TreeSet<>();
      for (TransactionFacts f : facts) {
        String e = f.tx().entry();
        f.tables().forEach(t -> tables.computeIfAbsent(t, k -> new TreeSet<>()).add(e));
        f.functions().forEach(fn -> code.computeIfAbsent(fn, k -> new TreeSet<>()).add(e));
        written.addAll(f.writes());
      }
      tables.keySet().retainAll(written); // 읽기끼리만 겹치는 테이블은 얽힘이 아니다
      return new Shared(tables, code);
    }

    /** 다른 거래와 함께 쓰고, 어느 거래든 쓰기하는 테이블. */
    List<String> tables(TransactionFacts f) {
      return f.tables().stream()
          .filter(t -> tableUsers.containsKey(t) && tableUsers.get(t).size() > 1)
          .toList();
    }

    List<String> codePartners(TransactionFacts f) {
      Set<String> out = new TreeSet<>();
      f.functions().forEach(fn -> out.addAll(codeUsers.get(fn)));
      out.remove(f.tx().entry());
      return List.copyOf(out);
    }
  }
}
