package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentTraces.Span;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 트레이스를 정적 그래프에 겹친 실측 값(D-109). 실행(트레이스) 하나를 에이전트 하나에 맞춘다 — 루트 스팬 이름 = 에이전트
 * 이름(compile(name=)·run_name) 이 먼저, 다음은 트레이스에 나온 노드와 그래프 노드가 가장 많이 겹치는 에이전트(하나뿐일 때), 에이전트가 하나뿐이면
 * 그것. 못 맞춘 실행·그래프에 없는 노드는 따로 센다(부풀리지 않는다).
 *
 * @param sources 트레이스 파일
 * @param spans 읽은 스팬 수
 * @param agents 에이전트별 실행 요약(맞춘 것만)
 * @param nodes 노드별
 * @param models 모델별(트레이스의 모델 이름)
 * @param tools 도구별
 * @param threads 스레드(대화)별 입력 토큰 변화 — 같은 스레드 안 모델 호출 순서대로
 * @param unmatched 못 맞춘 실행(루트 이름 → 실행 수)
 * @param runs 맞춘 실행마다 모델·도구 호출(비용·지연 추정 D-114 재료)
 * @param cost 비용·지연 추정(단가를 붙이기 전엔 비어 있다 — {@link #priced})
 */
public record AgentMeasured(
    List<String> sources,
    int spans,
    List<AgentStat> agents,
    List<NodeStat> nodes,
    List<ModelStat> models,
    List<ToolStat> tools,
    List<ThreadStat> threads,
    Map<String, Integer> unmatched,
    List<Run> runs,
    AgentCost cost) {

  public AgentMeasured {
    sources = List.copyOf(sources);
    agents = List.copyOf(agents);
    nodes = List.copyOf(nodes);
    models = List.copyOf(models);
    tools = List.copyOf(tools);
    threads = List.copyOf(threads);
    unmatched = Map.copyOf(unmatched);
    runs = List.copyOf(runs);
    cost = cost == null ? AgentCost.none() : cost;
  }

  /**
   * 맞춘 실행 하나.
   *
   * @param thread 스레드(없으면 트레이스 id) — 같은 대화의 앞 호출 입력이 프롬프트 캐시 앞부분이 된다
   * @param ms 실행 전체 시간(루트, 모르면 -1)
   * @param calls 모델·도구 호출(시작 순)
   */
  public record Run(String agent, String trace, String thread, double ms, List<Call> calls) {
    public Run {
      calls = List.copyOf(calls);
    }
  }

  /**
   * 모델(llm)·도구(tool) 호출 하나.
   *
   * @param start 시작(에포크 µs, 모르면 0)
   * @param in 입력 토큰(모르면 -1)
   * @param cached 캐시에서 읽은 입력 토큰(모르면 -1)
   */
  public record Call(
      String kind,
      String node,
      String model,
      String name,
      long start,
      double ms,
      long in,
      long out,
      long cached,
      boolean failed) {}

  /** 단가를 붙여 비용·지연 추정까지 담는다. */
  public AgentMeasured priced(AgentTuningConfig cfg) {
    if (isEmpty()) {
      return this;
    }
    return new AgentMeasured(
        sources,
        spans,
        agents,
        nodes,
        models,
        tools,
        threads,
        unmatched,
        runs,
        AgentCost.of(this, cfg));
  }

  /**
   * 에이전트 하나의 실행 요약.
   *
   * @param runs 실행 수
   * @param failed 오류로 끝난 실행 수
   * @param recursion 재귀 한도(GraphRecursionError) 오류 수
   * @param steps 실행마다 단계 수(LangGraph super-step, 없으면 노드 실행 수)
   * @param llm 실행마다 모델 호출 수
   * @param toolCalls 실행마다 도구 호출 수
   * @param ms 실행마다 걸린 시간
   * @param in 입력 토큰 합
   * @param out 출력 토큰 합
   * @param match 어떻게 맞췄나(이름·노드·하나뿐)
   */
  public record AgentStat(
      String agent,
      String id,
      int runs,
      int failed,
      int recursion,
      List<Integer> steps,
      List<Integer> llm,
      List<Integer> toolCalls,
      List<Double> ms,
      long in,
      long out,
      String match) {
    public AgentStat {
      steps = List.copyOf(steps);
      llm = List.copyOf(llm);
      toolCalls = List.copyOf(toolCalls);
      ms = List.copyOf(ms);
    }

    public int maxSteps() {
      return steps.stream().mapToInt(Integer::intValue).max().orElse(0);
    }

    public double avgSteps() {
      return steps.stream().mapToInt(Integer::intValue).average().orElse(0);
    }

    public int maxLlm() {
      return llm.stream().mapToInt(Integer::intValue).max().orElse(0);
    }

    public double avgLlm() {
      return llm.stream().mapToInt(Integer::intValue).average().orElse(0);
    }

    public double avgTools() {
      return toolCalls.stream().mapToInt(Integer::intValue).average().orElse(0);
    }
  }

  /**
   * 노드 하나.
   *
   * @param calls 노드 실행 수(노드 스팬이 없으면 단계 수)
   * @param inGraph 정적 그래프에 있는 노드인가
   * @param llmCalls 이 노드 안 모델 호출 수
   * @param maxLlmPerRun 노드 실행 한 번 안 순차 모델 호출 최대
   */
  public record NodeStat(
      String agent,
      String node,
      boolean inGraph,
      int calls,
      int errors,
      Dist ms,
      int llmCalls,
      long in,
      long out,
      int maxLlmPerRun,
      String models,
      double share) {}

  /** 모델 하나(트레이스의 모델 이름). */
  public record ModelStat(
      String model,
      String agents,
      String nodes,
      int calls,
      int errors,
      int timeouts,
      int retries,
      Dist ms,
      long in,
      long maxIn,
      long out,
      long cached,
      String sampleError) {}

  /** 도구 하나. */
  public record ToolStat(
      String agent,
      String tool,
      boolean inGraph,
      int calls,
      int errors,
      int aborted,
      Dist ms,
      String sampleError) {}

  /**
   * 스레드(대화) 하나 — 입력 토큰이 호출마다 어떻게 늘었나.
   *
   * @param first 첫 모델 호출 입력 토큰
   * @param max 가장 큰 입력 토큰
   * @param calls 모델 호출 수
   * @param runs 실행(턴) 수
   */
  public record ThreadStat(String agent, String thread, int runs, int calls, long first, long max) {
    public double ratio() {
      return first <= 0 ? 0 : (double) max / first;
    }
  }

  /** 시간 분포(ms). */
  public record Dist(int n, double avg, double p95, double max) {
    static Dist of(List<Double> xs) {
      List<Double> v = xs.stream().filter(x -> x >= 0).sorted().toList();
      if (v.isEmpty()) {
        return new Dist(0, -1, -1, -1);
      }
      double avg = v.stream().mapToDouble(Double::doubleValue).average().orElse(0);
      int i = (int) Math.ceil(v.size() * 0.95) - 1;
      return new Dist(v.size(), avg, v.get(Math.max(0, i)), v.get(v.size() - 1));
    }
  }

  public static AgentMeasured none() {
    return new AgentMeasured(
        List.of(), 0, List.of(), List.of(), List.of(), List.of(), List.of(), Map.of(), List.of(),
        null);
  }

  public boolean isEmpty() {
    return spans == 0;
  }

  public AgentStat agent(String id) {
    return agents.stream().filter(a -> a.id().equals(id)).findFirst().orElse(null);
  }

  public int matchedRuns() {
    return agents.stream().mapToInt(AgentStat::runs).sum();
  }

  public int unmatchedRuns() {
    return unmatched.values().stream().mapToInt(Integer::intValue).sum();
  }

  // ───────────────────────── 만들기 ─────────────────────────

  static AgentMeasured of(AgentTraces t, List<Agent> agents) {
    if (t.isEmpty()) {
      return none();
    }
    Map<String, List<Span>> byTrace = new LinkedHashMap<>();
    for (Span s : t.spans()) {
      byTrace.computeIfAbsent(s.trace(), k -> new ArrayList<>()).add(s);
    }
    Map<String, List<List<Span>>> runsOf = new LinkedHashMap<>();
    Map<String, String> how = new LinkedHashMap<>();
    Map<String, Integer> unmatched = new TreeMap<>();
    for (List<Span> run : byTrace.values()) {
      run.sort(Comparator.comparingLong(Span::start));
      Span root = root(run);
      String[] m = match(root, run, agents);
      if (m == null) {
        unmatched.merge(root == null ? "(루트 없음)" : root.name(), 1, Integer::sum);
        continue;
      }
      runsOf.computeIfAbsent(m[0], k -> new ArrayList<>()).add(run);
      how.putIfAbsent(m[0], m[1]);
    }
    List<AgentStat> as = new ArrayList<>();
    List<NodeStat> ns = new ArrayList<>();
    List<ToolStat> ts = new ArrayList<>();
    List<ThreadStat> th = new ArrayList<>();
    List<Run> rs = new ArrayList<>();
    Map<String, List<Span>> llmByModel = new TreeMap<>();
    Map<String, Set<String>> modelAgents = new TreeMap<>();
    for (Agent a : agents) {
      List<List<Span>> runs = runsOf.get(a.id());
      if (runs == null) {
        continue;
      }
      as.add(agentStat(a, runs, how.get(a.id())));
      ns.addAll(nodeStats(a, runs));
      ts.addAll(toolStats(a, runs));
      th.addAll(threads(a, runs));
      runs.forEach(run -> rs.add(run(a, run)));
      for (List<Span> run : runs) {
        for (Span s : run) {
          if (s.kind().equals("llm")) {
            String model = s.model().isEmpty() ? s.name() : s.model();
            llmByModel.computeIfAbsent(model, k -> new ArrayList<>()).add(s);
            modelAgents.computeIfAbsent(model, k -> new java.util.TreeSet<>()).add(a.name());
          }
        }
      }
    }
    List<ModelStat> ms = new ArrayList<>();
    llmByModel.forEach((m, spans) -> ms.add(modelStat(m, spans, modelAgents.get(m))));
    return new AgentMeasured(
        t.sources(), t.spans().size(), as, ns, ms, ts, th, unmatched, rs, null);
  }

  private static Run run(Agent a, List<Span> run) {
    Span root = root(run);
    List<Call> calls = new ArrayList<>();
    for (Span s : run) {
      if (s.kind().equals("llm") || s.kind().equals("tool")) {
        calls.add(
            new Call(
                s.kind(),
                s.node(),
                s.kind().equals("llm") && s.model().isEmpty() ? s.name() : s.model(),
                s.name(),
                s.start(),
                s.ms(),
                s.in(),
                s.out(),
                s.cached(),
                s.failed()));
      }
    }
    String trace = run.get(0).trace();
    String thread = root == null || root.thread().isEmpty() ? trace : root.thread();
    return new Run(a.name(), trace, thread, root == null ? -1 : root.ms(), calls);
  }

  private static Span root(List<Span> run) {
    Set<String> ids = new HashSet<>();
    run.forEach(s -> ids.add(s.id()));
    for (Span s : run) {
      if (s.parent().isEmpty() || !ids.contains(s.parent())) {
        return s;
      }
    }
    return run.isEmpty() ? null : run.get(0);
  }

  /** [에이전트 id, 맞춘 방법] 또는 null. */
  private static String[] match(Span root, List<Span> run, List<Agent> agents) {
    if (agents.isEmpty()) {
      return null;
    }
    String[] byName = byName(root, agents);
    if (byName != null) {
      return byName;
    }
    String[] byNodes = byNodes(run, agents);
    if (byNodes != null) {
      return byNodes;
    }
    return agents.size() == 1 ? new String[] {agents.get(0).id(), "에이전트 하나뿐"} : null;
  }

  /** 루트 스팬 이름 = 에이전트 이름(또는 id 끝 이름). */
  private static String[] byName(Span root, List<Agent> agents) {
    if (root == null) {
      return null;
    }
    String rn = root.name().strip().toLowerCase(Locale.ROOT);
    for (Agent a : agents) {
      String tail = a.id().substring(a.id().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
      if (rn.equals(a.name().toLowerCase(Locale.ROOT)) || rn.equals(tail)) {
        return new String[] {a.id(), "이름"};
      }
    }
    return null;
  }

  /** 트레이스 노드와 그래프 노드가 가장 많이 겹치는 에이전트(하나뿐일 때). */
  private static String[] byNodes(List<Span> run, List<Agent> agents) {
    Set<String> seen = new HashSet<>();
    run.forEach(
        s -> {
          if (!s.node().isEmpty()) {
            seen.add(s.node());
          }
        });
    Agent best = null;
    int bestN = 0;
    boolean tie = false;
    for (Agent a : agents) {
      int n = (int) a.nodes().stream().filter(seen::contains).count();
      if (n > bestN) {
        best = a;
        bestN = n;
        tie = false;
      } else if (n == bestN && n > 0) {
        tie = true;
      }
    }
    return best != null && !tie ? new String[] {best.id(), "노드 " + bestN + "개 겹침"} : null;
  }

  static boolean recursion(String error) {
    String e = error.toLowerCase(Locale.ROOT);
    return e.contains("graphrecursionerror") || e.contains("recursion limit");
  }

  static boolean timeout(String error) {
    String e = error.toLowerCase(Locale.ROOT);
    return e.contains("timeout") || e.contains("timed out") || e.contains("deadline");
  }

  private static AgentStat agentStat(Agent a, List<List<Span>> runs, String how) {
    int failed = 0;
    int rec = 0;
    List<Integer> steps = new ArrayList<>();
    List<Integer> llm = new ArrayList<>();
    List<Integer> tools = new ArrayList<>();
    List<Double> ms = new ArrayList<>();
    long in = 0;
    long out = 0;
    for (List<Span> run : runs) {
      Span root = root(run);
      if (root != null && root.failed()) {
        failed++;
      }
      if (run.stream().anyMatch(s -> recursion(s.error()))) {
        rec++;
      }
      steps.add(steps(run));
      llm.add((int) run.stream().filter(s -> s.kind().equals("llm")).count());
      tools.add((int) run.stream().filter(s -> s.kind().equals("tool")).count());
      ms.add(root == null ? -1 : root.ms());
      for (Span s : run) {
        if (s.kind().equals("llm")) {
          in += Math.max(0, s.in());
          out += Math.max(0, s.out());
        }
      }
    }
    return new AgentStat(
        a.name(), a.id(), runs.size(), failed, rec, steps, llm, tools, ms, in, out, how);
  }

  /** 단계 수: 가장 큰 langgraph_step, 없으면 (노드, 단계) 실행 수. */
  static int steps(List<Span> run) {
    int max = run.stream().mapToInt(Span::step).max().orElse(0);
    if (max > 0) {
      return max;
    }
    Set<String> seen = new HashSet<>();
    for (Span s : run) {
      if (!s.node().isEmpty() && s.name().equals(s.node())) {
        seen.add(s.id());
      }
    }
    return seen.size();
  }

  private static List<NodeStat> nodeStats(Agent a, List<List<Span>> runs) {
    Map<String, List<Span>> byNode = new TreeMap<>();
    double total = 0;
    for (List<Span> run : runs) {
      Span root = root(run);
      total += root == null ? 0 : Math.max(0, root.ms());
      for (Span s : run) {
        if (!s.node().isEmpty()) {
          byNode.computeIfAbsent(s.node(), k -> new ArrayList<>()).add(s);
        }
      }
    }
    List<NodeStat> out = new ArrayList<>();
    for (Map.Entry<String, List<Span>> e : byNode.entrySet()) {
      String node = e.getKey();
      List<Span> spans = e.getValue();
      // 노드 실행 = 이름이 노드와 같은 chain 스팬(LangGraph 콜백). 없으면 (트레이스, 단계) 묶음
      List<Span> execs =
          spans.stream().filter(s -> s.name().equals(node) && !s.kind().equals("llm")).toList();
      List<Double> times = new ArrayList<>();
      int calls;
      int errors;
      if (!execs.isEmpty()) {
        execs.forEach(s -> times.add(s.ms()));
        calls = execs.size();
        errors = (int) execs.stream().filter(Span::failed).count();
      } else {
        Set<String> steps = new HashSet<>();
        spans.forEach(s -> steps.add(s.trace() + "#" + s.step()));
        calls = steps.size();
        errors = (int) spans.stream().filter(Span::failed).count();
      }
      Map<String, Integer> perExec = new LinkedHashMap<>();
      Set<String> models = new java.util.TreeSet<>();
      int llm = 0;
      long in = 0;
      long out2 = 0;
      for (Span s : spans) {
        if (s.kind().equals("llm")) {
          llm++;
          in += Math.max(0, s.in());
          out2 += Math.max(0, s.out());
          perExec.merge(s.trace() + "#" + s.step(), 1, Integer::sum);
          if (!s.model().isEmpty()) {
            models.add(s.model());
          }
        }
      }
      double sum = times.stream().filter(x -> x > 0).mapToDouble(Double::doubleValue).sum();
      out.add(
          new NodeStat(
              a.name(),
              node,
              a.nodes().contains(node),
              calls,
              errors,
              Dist.of(times),
              llm,
              in,
              out2,
              perExec.values().stream().mapToInt(Integer::intValue).max().orElse(0),
              String.join(", ", models),
              total <= 0 ? -1 : sum / total));
    }
    return out;
  }

  private static List<ToolStat> toolStats(Agent a, List<List<Span>> runs) {
    Map<String, List<Span>> byTool = new TreeMap<>();
    Map<String, Integer> aborted = new TreeMap<>();
    for (List<Span> run : runs) {
      Span root = root(run);
      for (Span s : run) {
        if (s.kind().equals("tool")) {
          byTool.computeIfAbsent(s.name(), k -> new ArrayList<>()).add(s);
          if (s.failed() && root != null && root.failed()) {
            aborted.merge(s.name(), 1, Integer::sum);
          }
        }
      }
    }
    List<ToolStat> out = new ArrayList<>();
    byTool.forEach(
        (name, spans) ->
            out.add(
                new ToolStat(
                    a.name(),
                    name,
                    a.tools().contains(name),
                    spans.size(),
                    (int) spans.stream().filter(Span::failed).count(),
                    aborted.getOrDefault(name, 0),
                    Dist.of(spans.stream().map(Span::ms).toList()),
                    spans.stream().filter(Span::failed).map(Span::error).findFirst().orElse(""))));
    return out;
  }

  private static List<ThreadStat> threads(Agent a, List<List<Span>> runs) {
    Map<String, List<List<Span>>> byThread = new LinkedHashMap<>();
    for (List<Span> run : runs) {
      Span root = root(run);
      String th = root == null || root.thread().isEmpty() ? "" : root.thread();
      if (th.isEmpty()) {
        th = "(실행 " + (root == null ? "?" : shortId(root.trace())) + ")";
      }
      byThread.computeIfAbsent(th, k -> new ArrayList<>()).add(run);
    }
    List<ThreadStat> out = new ArrayList<>();
    byThread.forEach(
        (th, rs) -> {
          List<Span> llm = new ArrayList<>();
          rs.forEach(
              r -> r.stream().filter(s -> s.kind().equals("llm") && s.in() >= 0).forEach(llm::add));
          llm.sort(Comparator.comparingLong(Span::start));
          if (llm.size() >= 2) {
            out.add(
                new ThreadStat(
                    a.name(),
                    th,
                    rs.size(),
                    llm.size(),
                    llm.get(0).in(),
                    llm.stream().mapToLong(Span::in).max().orElse(0)));
          }
        });
    return out;
  }

  private static ModelStat modelStat(String model, List<Span> spans, Set<String> agents) {
    Set<String> nodes = new java.util.TreeSet<>();
    int retries = 0;
    for (int i = 0; i < spans.size(); i++) {
      Span s = spans.get(i);
      if (!s.node().isEmpty()) {
        nodes.add(s.node());
      }
      // 실패한 호출 뒤 같은 부모·같은 노드 단계에서 다시 부르면 재시도로 센다
      if (s.failed()) {
        for (int j = i + 1; j < spans.size(); j++) {
          Span n = spans.get(j);
          if (n.trace().equals(s.trace())
              && n.parent().equals(s.parent())
              && n.step() == s.step()
              && n.start() >= s.start()) {
            retries++;
            break;
          }
        }
      }
    }
    return new ModelStat(
        model,
        String.join(", ", agents),
        String.join(", ", nodes),
        spans.size(),
        (int) spans.stream().filter(Span::failed).count(),
        (int) spans.stream().filter(s -> timeout(s.error())).count(),
        retries,
        Dist.of(spans.stream().map(Span::ms).toList()),
        spans.stream().mapToLong(s -> Math.max(0, s.in())).sum(),
        spans.stream().mapToLong(Span::in).max().orElse(-1),
        spans.stream().mapToLong(s -> Math.max(0, s.out())).sum(),
        spans.stream().anyMatch(s -> s.cached() >= 0)
            ? spans.stream().mapToLong(s -> Math.max(0, s.cached())).sum()
            : -1,
        spans.stream().filter(Span::failed).map(Span::error).findFirst().orElse(""));
  }

  static String shortId(String id) {
    return id.length() > 8 ? id.substring(0, 8) : id;
  }
}
