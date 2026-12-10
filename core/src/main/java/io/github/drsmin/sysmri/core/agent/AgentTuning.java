package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * LLM 에이전트 구조와 튜닝 포인트(D-108). 언어 플러그인이 그래프에 실은 속성만 읽는다(언어 중립 계약, docs/architecture.md):
 *
 * <ul>
 *   <li>ENTRYPOINT {@code entry.type=agent}: {@code agent.kind}·{@code agent.nodes}·{@code
 *       agent.edges}({@code a>b} 고정·{@code a?>b} 조건·{@code a!>b} Command, {@code *} = 모르는
 *       대상)·{@code agent.tools}·{@code agent.limit|trim|hitl|retry|iteration}·{@code
 *       agent.messages}·{@code agent.checkpointer}. ROUTES_TO 엣지 {@code
 *       agent.node|agent.router|agent.tool} 로 함수에 잇는다.
 *   <li>함수(클래스) {@code agent.tool*}(도구 설명 길이·인자), {@code agent.loop.llm|invoke}·{@code
 *       agent.parse}.
 *   <li>CONTAINER {@code llm:} 모델 설정({@code llm.*}), {@code prompt:} 프롬프트({@code prompt.*}), 파일
 *       {@code secret.found}.
 * </ul>
 *
 * 같은 그래프 → 같은 소견. 실행 트레이스(D-109, {@link AgentTraces})를 붙이면 {@link AgentMeasured} 로 겹쳐 기준을 넘은 소견을
 * 확정(실측)으로 올리고 실측으로만 보이는 소견(trace.*)을 더한다. 없으면 확인 수준은 확정(문장)·추정뿐이다.
 *
 * @param measured 트레이스 실측(없으면 비어 있다)
 * @param rag RAG 파이프라인 부품·검색 실측(D-118, 없으면 비어 있다)
 */
public record AgentTuning(
    List<Agent> agents,
    List<Tool> tools,
    List<Model> models,
    List<Prompt> prompts,
    List<AgentFinding> findings,
    AgentMeasured measured,
    AgentRag rag) {

  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /** 프리빌트(모델↔도구 순환을 안에 품은) 종류. */
  static final Set<String> LOOPING_PREBUILT =
      Set.of(
          "create_react_agent",
          "create_agent",
          "AgentExecutor",
          "create_deep_agent",
          "create_supervisor",
          "create_swarm");

  static final Pattern REASONING = Pattern.compile("(?i)^(o\\d|gpt-5).*");

  public AgentTuning {
    agents = List.copyOf(agents);
    tools = List.copyOf(tools);
    models = List.copyOf(models);
    prompts = List.copyOf(prompts);
    findings = List.copyOf(findings);
    measured = measured == null ? AgentMeasured.none() : measured;
    rag = rag == null ? AgentRag.none() : rag;
  }

  /**
   * 에이전트 하나.
   *
   * @param edges 전이({@code from}·{@code to}·{@code how}: static·conditional·command)
   * @param limit 루프 상한 근거(없으면 빈 값). 아래 trim·hitl·retry 도 같다
   */
  public record Agent(
      String id,
      String name,
      String kind,
      String location,
      List<String> nodes,
      List<Edge> edges,
      List<String> tools,
      List<String> models,
      List<String> subagents,
      String limit,
      String trim,
      String hitl,
      String retry,
      String messages,
      String checkpointer,
      String cycle) {
    public Agent {
      nodes = List.copyOf(nodes);
      edges = List.copyOf(edges);
      tools = List.copyOf(tools);
      models = List.copyOf(models);
      subagents = List.copyOf(subagents);
    }

    /** "START → a; a ⇢ tools|END; tools → a" 꼴 한 줄. */
    public String transitions() {
      Map<String, List<String>> by = new LinkedHashMap<>();
      for (Edge e : edges) {
        String arrow =
            switch (e.how()) {
              case "conditional" -> " ⇢ ";
              case "command" -> " ⇒ ";
              default -> " → ";
            };
        by.computeIfAbsent(e.from() + arrow, k -> new ArrayList<>()).add(e.to());
      }
      List<String> parts = new ArrayList<>();
      by.forEach((k, v) -> parts.add(k + String.join("|", v)));
      return String.join("; ", parts);
    }
  }

  public record Edge(String from, String to, String how) {}

  /**
   * 도구 하나.
   *
   * @param descLength 설명 길이(모르면 -1)
   * @param params 인자 수(모르면 -1)
   * @param paramsDoc 설명에 이름이 나온 인자 수
   */
  public record Tool(
      String id,
      String name,
      String location,
      List<String> agents,
      int descLength,
      String description,
      int params,
      int paramsDoc) {
    public Tool {
      agents = List.copyOf(agents);
    }
  }

  /** 모델 설정 하나({@code llm.*} 속성 그대로). */
  public record Model(
      String id, String name, String location, Map<String, String> attrs, List<String> agents) {
    public Model {
      attrs = Map.copyOf(attrs);
      agents = List.copyOf(agents);
    }

    public String get(String key) {
      return attrs.getOrDefault("llm." + key, "");
    }
  }

  /** 프롬프트 하나. */
  public record Prompt(
      String id,
      String name,
      String location,
      int length,
      List<String> vars,
      int firstVar,
      String role,
      String text) {
    public Prompt {
      vars = List.copyOf(vars);
    }
  }

  /** 소견 정렬: 중요도 → 확인 수준 → 규칙 → 이름 → 위치. */
  public static final Comparator<AgentFinding> ORDER =
      Comparator.comparingInt((AgentFinding f) -> rank(f.level()))
          .thenComparing(AgentFinding::certainty)
          .thenComparing(AgentFinding::rule)
          .thenComparing(AgentFinding::name)
          .thenComparing(AgentFinding::location);

  static int rank(String level) {
    int i = LEVELS.indexOf(level);
    return i < 0 ? LEVELS.size() : i;
  }

  /** 에이전트·모델 설정·RAG 부품 어느 것도 없으면 true(결과서 장을 싣지 않는다). */
  public boolean isEmpty() {
    return agents.isEmpty() && models.isEmpty() && rag.parts().isEmpty();
  }

  public Map<String, Long> byLevel() {
    Map<String, Long> m = new LinkedHashMap<>();
    LEVELS.forEach(l -> m.put(l, 0L));
    findings.forEach(f -> m.merge(f.level(), 1L, Long::sum));
    return m;
  }

  public Map<Certainty, Long> byCertainty() {
    Map<Certainty, Long> m = new LinkedHashMap<>();
    for (Certainty c : Certainty.values()) {
      m.put(c, 0L);
    }
    findings.forEach(f -> m.merge(f.certainty(), 1L, Long::sum));
    return m;
  }

  public Map<AgentRule, Long> byRule() {
    Map<AgentRule, Long> m = new LinkedHashMap<>();
    for (AgentRule r : AgentRule.values()) {
      long n = findings.stream().filter(f -> f.rule() == r).count();
      if (n > 0) {
        m.put(r, n);
      }
    }
    return m;
  }

  // ───────────────────────── 만들기 ─────────────────────────

  public static AgentTuning of(CodeGraph graph, AgentTuningConfig cfg) {
    return of(graph, cfg, AgentTraces.none());
  }

  /** 트레이스(D-109)를 겹쳐서. 빈 트레이스면 위와 같다. */
  public static AgentTuning of(CodeGraph graph, AgentTuningConfig cfg, AgentTraces traces) {
    Map<String, CodeNode> nodes = new TreeMap<>(graph.nodes());
    Map<String, List<CodeEdge>> out = new HashMap<>();
    for (CodeEdge e : graph.edges()) {
      out.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e);
    }
    out.values().forEach(l -> l.sort(Comparator.comparing(CodeEdge::to)));
    Map<String, List<String>> toolAgents = new TreeMap<>();
    Map<String, List<String>> modelAgents = new TreeMap<>();
    List<Agent> agents = agents(nodes, out, toolAgents, modelAgents);
    List<Tool> tools = new ArrayList<>();
    List<Model> models = new ArrayList<>();
    List<Prompt> prompts = new ArrayList<>();
    for (CodeNode n : nodes.values()) {
      Map<String, String> a = n.attributes();
      if (a.containsKey("agent.tool")) {
        tools.add(
            new Tool(
                n.id(),
                a.get("agent.tool"),
                n.location(),
                toolAgents.getOrDefault(n.id(), List.of()),
                integer(a.get("agent.tool.desc.len"), -1),
                a.getOrDefault("agent.tool.desc", ""),
                integer(a.get("agent.tool.params"), -1),
                integer(a.get("agent.tool.params.doc"), 0)));
      }
      if (n.kind() == NodeKind.CONTAINER && n.id().startsWith("llm:")) {
        models.add(
            new Model(
                n.id(), n.name(), n.location(), a, modelAgents.getOrDefault(n.id(), List.of())));
      }
      if (n.kind() == NodeKind.CONTAINER && n.id().startsWith("prompt:")) {
        prompts.add(
            new Prompt(
                n.id(),
                n.name(),
                n.location(),
                integer(a.get("prompt.length"), 0),
                split(a.getOrDefault("prompt.vars", ""), ","),
                integer(a.get("prompt.firstvar"), -1),
                a.getOrDefault("prompt.role", ""),
                a.getOrDefault("prompt.text", "")));
      }
    }
    AgentTuning parts = new AgentTuning(agents, tools, models, prompts, List.of(), null, null);
    AgentRag rag = AgentRag.of(nodes, out, agents, tools, traces);
    AgentChecks r = new AgentChecks(cfg, nodes, out, parts);
    AgentMeasured measured = AgentMeasured.of(traces, agents).priced(cfg);
    List<AgentFinding> base = r.run();
    base.addAll(new AgentGuardChecks(cfg, nodes, out, parts).run()); // 보안·가드레일(D-115)
    base.addAll(new AgentRagChecks(cfg, rag).run()); // RAG 파이프라인(D-118)
    List<AgentFinding> list = new AgentTraceChecks(cfg, nodes, out, parts, measured).run(base);
    list.replaceAll(f -> howto(f, nodes, agents));
    list.sort(ORDER);
    return new AgentTuning(agents, tools, models, prompts, list, measured, rag);
  }

  /**
   * 플러그인이 에이전트에 단 프레임워크별 고치는 법({@code agent.howto.<규칙>}, D-116)을 근거 끝에 붙인다. 권고 문장은 LangGraph 말로 되어
   * 있어 CrewAI·Agents SDK 같은 다른 프레임워크에서는 그 프레임워크의 설정 이름을 함께 보여 준다.
   */
  static AgentFinding howto(AgentFinding f, Map<String, CodeNode> nodes, List<Agent> agents) {
    CodeNode n = nodes.get(f.target());
    if (n == null || !"agent".equals(n.attributes().get("entry.type"))) {
      String first = f.agent() == null ? "" : f.agent().split(",", 2)[0];
      n = null;
      for (Agent a : agents) {
        if (a.name().equals(first)) {
          n = nodes.get(a.id());
          break;
        }
      }
    }
    String h = n == null ? null : n.attributes().get("agent.howto." + f.rule().id());
    if (h == null || h.isBlank()) {
      return f;
    }
    return new AgentFinding(
        f.rule(),
        f.level(),
        f.certainty(),
        f.target(),
        f.name(),
        f.location(),
        f.agent(),
        f.evidence() + " · " + n.attributes().getOrDefault("agent.kind", "") + " 에서는 " + h);
  }

  /** 에이전트들, 그리고 도구·모델 → 쓰는 에이전트 이름. */
  private static List<Agent> agents(
      Map<String, CodeNode> nodes,
      Map<String, List<CodeEdge>> out,
      Map<String, List<String>> toolAgents,
      Map<String, List<String>> modelAgents) {
    List<Agent> agents = new ArrayList<>();
    for (CodeNode n : nodes.values()) {
      if (n.kind() != NodeKind.ENTRYPOINT || !"agent".equals(n.attributes().get("entry.type"))) {
        continue;
      }
      Agent a = agent(n, out.getOrDefault(n.id(), List.of()));
      agents.add(a);
      for (CodeEdge e : out.getOrDefault(n.id(), List.of())) {
        if (e.kind() == EdgeKind.ROUTES_TO && e.attributes().containsKey("agent.tool")) {
          toolAgents.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(a.name());
        }
      }
      a.models().forEach(m -> modelAgents.computeIfAbsent(m, k -> new ArrayList<>()).add(a.name()));
    }
    return agents;
  }

  private static Agent agent(CodeNode n, List<CodeEdge> out) {
    Map<String, String> a = n.attributes();
    List<Edge> edges = new ArrayList<>();
    for (String e : split(a.getOrDefault("agent.edges", ""), ";")) {
      String how = e.contains("?>") ? "conditional" : e.contains("!>") ? "command" : "static";
      String[] p = e.split("[?!]?>", 2);
      if (p.length == 2) {
        edges.add(new Edge(p[0], p[1], how));
      }
    }
    List<String> models = new ArrayList<>(split(a.getOrDefault("agent.models", ""), ","));
    for (CodeEdge e : out) {
      if (e.kind() == EdgeKind.DEPENDS_ON
          && e.to().startsWith("llm:")
          && !models.contains(e.to())) {
        models.add(e.to());
      }
    }
    String kind = a.getOrDefault("agent.kind", "");
    String cycle = cycle(edges);
    if (cycle.isEmpty()
        && (LOOPING_PREBUILT.contains(kind) || "true".equals(a.get("agent.looping")))) {
      cycle = "(프리빌트 " + kind + ": 모델 → 도구 → 모델)";
    }
    return new Agent(
        n.id(),
        n.name(),
        kind,
        n.location(),
        split(a.getOrDefault("agent.nodes", ""), ","),
        edges,
        split(a.getOrDefault("agent.tools", ""), ","),
        models,
        split(a.getOrDefault("agent.subagents", ""), ","),
        a.getOrDefault("agent.limit", a.getOrDefault("agent.iteration", "")),
        a.getOrDefault("agent.trim", ""),
        a.getOrDefault("agent.hitl", ""),
        a.getOrDefault("agent.retry", ""),
        a.getOrDefault("agent.messages", ""),
        a.getOrDefault("agent.checkpointer", ""),
        cycle);
  }

  /** 노드 사이 순환 하나("a → b → a"). 조건 엣지 대상이 {@code *}(모름)이면 그 출발 노드가 어디로든 간다고 본다. 없으면 빈 값. */
  static String cycle(List<Edge> edges) {
    Map<String, LinkedHashSet<String>> adj = new TreeMap<>();
    Set<String> all = new TreeSet<>();
    for (Edge e : edges) {
      if (!e.from().equals("START")) {
        all.add(e.from());
      }
      if (!e.to().equals("END") && !e.to().equals("*")) {
        all.add(e.to());
      }
    }
    for (Edge e : edges) {
      if (e.from().equals("START") || e.to().equals("END")) {
        continue;
      }
      LinkedHashSet<String> s = adj.computeIfAbsent(e.from(), k -> new LinkedHashSet<>());
      if (e.to().equals("*")) {
        s.addAll(all);
      } else {
        s.add(e.to());
      }
    }
    for (String start : adj.keySet()) {
      List<String> path = new ArrayList<>();
      String c = dfs(start, start, adj, path, new java.util.HashSet<>());
      if (c != null) {
        return c;
      }
    }
    return "";
  }

  private static String dfs(
      String start,
      String at,
      Map<String, LinkedHashSet<String>> adj,
      List<String> path,
      Set<String> seen) {
    path.add(at);
    seen.add(at);
    for (String nx : adj.getOrDefault(at, new LinkedHashSet<>())) {
      if (nx.equals(start)) {
        return String.join(" → ", path) + " → " + start;
      }
      if (!seen.contains(nx) && path.size() < 12) {
        String c = dfs(start, nx, adj, path, seen);
        if (c != null) {
          return c;
        }
      }
    }
    path.remove(path.size() - 1);
    return null;
  }

  static List<String> split(String s, String sep) {
    if (s == null || s.isBlank()) {
      return List.of();
    }
    return Arrays.stream(s.split(Pattern.quote(sep)))
        .map(String::trim)
        .filter(x -> !x.isEmpty())
        .toList();
  }

  /** 소견의 에이전트 칸(쉼표로 이은 이름들) → 이름 목록. */
  public static List<String> splitAgents(String s) {
    return split(s, ",");
  }

  static int integer(String s, int fallback) {
    if (s == null) {
      return fallback;
    }
    try {
      return Integer.parseInt(s.trim());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  /** 낱말 경계(밑줄·대소문자 바뀜 포함)로 든 낱말인가. */
  static boolean wordIn(String name, String word) {
    for (String part : name.split("[_\\-\\s.]+")) {
      if (part.equals(word) || part.startsWith(word)) {
        return true;
      }
    }
    return false;
  }

  static Double number(String s) {
    try {
      return Double.parseDouble(s.trim());
    } catch (NumberFormatException e) {
      return null;
    }
  }
}
