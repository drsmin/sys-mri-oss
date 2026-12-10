package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Model;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Prompt;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Tool;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 에이전트 튜닝 규칙 16종을 그래프에서 읽은 에이전트·도구·모델·프롬프트에 건다(D-108). */
final class AgentChecks {

  /** 소견 대상: 그래프 노드 id·이름·위치·에이전트. */
  record At(String target, String name, String location, String agent) {}

  private final AgentTuningConfig cfg;
  private final Map<String, CodeNode> nodes;
  private final Map<String, List<CodeEdge>> out;
  private final List<Agent> agents;
  private final List<Tool> tools;
  private final List<Model> models;
  private final List<Prompt> prompts;
  private final Map<String, AgentFinding> found = new LinkedHashMap<>();

  /**
   * @param parts 그래프에서 읽은 에이전트·도구·모델·프롬프트(소견은 비어 있다)
   */
  AgentChecks(
      AgentTuningConfig cfg,
      Map<String, CodeNode> nodes,
      Map<String, List<CodeEdge>> out,
      AgentTuning parts) {
    this.cfg = cfg;
    this.nodes = nodes;
    this.out = out;
    this.agents = parts.agents();
    this.tools = parts.tools();
    this.models = parts.models();
    this.prompts = parts.prompts();
  }

  List<AgentFinding> run() {
    secrets();
    agents.forEach(this::agentRules);
    toolRules();
    modelRules();
    functionRules();
    promptRules();
    return new ArrayList<>(found.values());
  }

  /** 규칙·대상·위치 하나에 소견 하나, 꺼 둔 규칙은 뺀다. */
  private void add(AgentRule rule, String variant, Certainty c, At at, String evidence) {
    if (cfg.off(rule)) {
      return;
    }
    String key = rule.id() + "|" + at.target() + "|" + at.location();
    found.putIfAbsent(
        key,
        new AgentFinding(
            rule,
            cfg.level(rule, variant),
            c,
            at.target(),
            at.name(),
            at.location(),
            at.agent(),
            evidence));
  }

  private static At at(Agent a) {
    return new At(a.id(), a.name(), a.location(), a.name());
  }

  private static At at(Model m) {
    return new At(m.id(), m.name(), m.location(), String.join(",", m.agents()));
  }

  private static At at(Tool t) {
    return new At(t.id(), t.name(), t.location(), String.join(",", t.agents()));
  }

  private static At at(Prompt p) {
    return new At(p.id(), p.name(), p.location(), "");
  }

  // ── 비밀 값 ──

  private void secrets() {
    for (CodeNode n : nodes.values()) {
      String s = n.attributes().get("secret.found");
      if (s == null) {
        continue;
      }
      String path = n.location().replaceFirst(":\\d+$", "");
      for (String one : AgentTuning.split(s, ";")) {
        int colon = one.indexOf(':');
        String line = colon < 0 ? "1" : one.substring(0, colon);
        add(
            AgentRule.SECRET,
            null,
            Certainty.STATEMENT,
            new At(n.id(), n.name(), path + ":" + line, ""),
            colon < 0 ? one : one.substring(colon + 1));
      }
    }
    for (Model m : models) {
      if ("literal".equals(m.get("key"))) {
        add(AgentRule.SECRET, null, Certainty.STATEMENT, at(m), "api_key 인자에 문자열 리터럴");
      }
    }
  }

  // ── 에이전트 ──

  private void agentRules(Agent a) {
    if (!a.cycle().isEmpty() && a.limit().isEmpty()) {
      boolean unknown = a.edges().stream().anyMatch(e -> e.to().equals("*"));
      add(
          AgentRule.LOOP_LIMIT,
          null,
          unknown ? Certainty.INFERRED : Certainty.STATEMENT,
          at(a),
          "순환 " + a.cycle());
    }
    if (!a.messages().isEmpty() && a.trim().isEmpty()) {
      boolean kept = !a.checkpointer().isEmpty();
      add(
          AgentRule.MESSAGES,
          kept ? "checkpointer" : null,
          Certainty.INFERRED,
          at(a),
          "메시지 상태 "
              + a.messages()
              + (kept ? " · 체크포인터 " + a.checkpointer() + "(스레드에 계속 쌓임)" : "")
              + " · 자르기·요약(trim_messages·RemoveMessage·pre_model_hook) 안 보임");
    }
    int max = (int) cfg.limit("limit.tools", 15);
    if (a.tools().size() >= max) {
      add(
          AgentRule.TOOL_MANY,
          null,
          Certainty.STATEMENT,
          at(a),
          "도구 " + a.tools().size() + "개(기준 " + max + "개 이상)");
    }
    if (a.hitl().isEmpty()) {
      riskyTools(a);
    }
    heavyModels(a);
  }

  /** 위험 동작 이름의 도구인데 사람 승인 단계가 없다. */
  private void riskyTools(Agent a) {
    List<String> risky = cfg.words("words.risky");
    List<String> hit = new ArrayList<>();
    for (String t : a.tools()) {
      String l = t.toLowerCase(Locale.ROOT);
      if (risky.stream().anyMatch(w -> AgentTuning.wordIn(l, w))) {
        hit.add(t);
      }
    }
    if (!hit.isEmpty()) {
      add(
          AgentRule.TOOL_HITL,
          null,
          Certainty.INFERRED,
          at(a),
          "도구 " + String.join(", ", hit) + " · interrupt·승인 단계 안 보임");
    }
  }

  /** 라우팅·분류처럼 가벼운 노드가 비싼 모델을 쓴다. */
  private void heavyModels(Agent a) {
    List<String> light = cfg.words("words.light");
    for (CodeEdge e : out.getOrDefault(a.id(), List.of())) {
      String node = e.attributes().get("agent.node");
      if (e.kind() != EdgeKind.ROUTES_TO
          || (node == null && !e.attributes().containsKey("agent.router"))) {
        continue;
      }
      String label =
          node != null ? node : nodes.containsKey(e.to()) ? nodes.get(e.to()).name() : e.to();
      String l = label.toLowerCase(Locale.ROOT);
      if (light.stream().anyMatch(l::contains)) {
        heavyModel(a, e.to(), label);
      }
    }
  }

  private void heavyModel(Agent a, String fn, String label) {
    List<String> heavy = cfg.words("words.heavy");
    List<String> small = cfg.words("words.small");
    for (CodeEdge d : out.getOrDefault(fn, List.of())) {
      Model m = d.kind() == EdgeKind.DEPENDS_ON && d.to().startsWith("llm:") ? model(d.to()) : null;
      String mv = m == null ? "" : m.get("model").toLowerCase(Locale.ROOT);
      if (!mv.isEmpty()
          && heavy.stream().anyMatch(mv::startsWith)
          && small.stream().noneMatch(mv::contains)) {
        CodeNode n = nodes.get(fn);
        At at =
            new At(
                fn,
                n == null ? label : n.name(),
                n == null ? a.location() : n.location(),
                a.name());
        add(
            AgentRule.MODEL_HEAVY,
            null,
            Certainty.INFERRED,
            at,
            "노드 " + label + " → " + m.get("model") + " (" + m.location() + ")");
      }
    }
  }

  private Model model(String id) {
    for (Model m : models) {
      if (m.id().equals(id)) {
        return m;
      }
    }
    return null;
  }

  // ── 도구 ──

  private void toolRules() {
    int min = (int) cfg.limit("limit.desc", 20);
    Map<String, List<Tool>> byName = new TreeMap<>();
    Map<String, List<Tool>> byDesc = new TreeMap<>();
    for (Tool t : tools) {
      toolDoc(t, min);
      String key = t.name().toLowerCase(Locale.ROOT).replaceAll("[_\\-\\s]", "");
      byName.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
      if (t.descLength() >= min) {
        byDesc
            .computeIfAbsent(
                t.description().strip().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
            .add(t);
      }
    }
    duplicates(byName, "같은 이름: ");
    duplicates(byDesc, "같은 설명: ");
  }

  private void toolDoc(Tool t, int min) {
    if (t.descLength() >= 0 && t.descLength() < min) {
      add(
          AgentRule.TOOL_DESC,
          t.descLength() == 0 ? "none" : null,
          Certainty.STATEMENT,
          at(t),
          t.descLength() == 0
              ? "설명 없음"
              : "설명 " + t.descLength() + "자(기준 " + min + "자): " + t.description());
    }
    if (t.params() > 0 && t.descLength() > 0 && t.paramsDoc() < t.params()) {
      add(
          AgentRule.TOOL_ARGDOC,
          null,
          Certainty.INFERRED,
          at(t),
          "인자 " + t.params() + "개 중 설명에 이름이 나온 것 " + t.paramsDoc() + "개");
    }
  }

  private void duplicates(Map<String, List<Tool>> groups, String label) {
    for (List<Tool> same : groups.values()) {
      if (same.size() < 2) {
        continue;
      }
      for (Tool t : same) {
        List<String> others =
            same.stream()
                .filter(x -> x != t)
                .map(x -> x.name() + "(" + x.location() + ")")
                .toList();
        add(
            AgentRule.TOOL_DUP,
            null,
            Certainty.STATEMENT,
            at(t),
            label + String.join(", ", others));
      }
    }
  }

  // ── 모델 ──

  private void modelRules() {
    for (Model m : models) {
      boolean configurable = "true".equals(m.get("configurable"));
      boolean literalModel = m.get("class").startsWith("(");
      if (!configurable && !literalModel && m.get("timeout").isEmpty()) {
        timeout(m);
      }
      boolean tooling = "true".equals(m.get("tools")) || agentsWithTools(m);
      if (tooling && !configurable) {
        temperature(m, literalModel);
      }
    }
  }

  private void timeout(Model m) {
    String retries =
        m.get("max_retries").isEmpty() ? "max_retries 기본값" : "max_retries=" + m.get("max_retries");
    String model = m.get("model").isEmpty() ? "" : "model=" + m.get("model") + ", ";
    add(
        AgentRule.MODEL_TIMEOUT,
        null,
        Certainty.STATEMENT,
        at(m),
        m.get("class")
            + "("
            + model
            + "timeout 없음, "
            + retries
            + ("true".equals(m.get("retry")) ? ", with_retry 있음" : "")
            + ")");
  }

  private void temperature(Model m, boolean literalModel) {
    double hot = cfg.limit("limit.temperature", 0.7);
    String temp = m.get("temperature");
    if (!temp.isEmpty()) {
      Double v = AgentTuning.number(temp);
      if (v != null && v >= hot) {
        add(
            AgentRule.MODEL_TEMPERATURE,
            null,
            Certainty.STATEMENT,
            at(m),
            "temperature=" + temp + "(기준 " + hot + " 이상) · 도구 호출에 씀");
      }
    } else if (!literalModel && !AgentTuning.REASONING.matcher(m.get("model")).matches()) {
      add(
          AgentRule.MODEL_TEMPERATURE,
          "missing",
          Certainty.STATEMENT,
          at(m),
          "temperature 미지정(공급자 기본값) · 도구 호출에 씀");
    }
  }

  private boolean agentsWithTools(Model m) {
    for (Agent a : agents) {
      if (a.models().contains(m.id()) && !a.tools().isEmpty()) {
        return true;
      }
    }
    return false;
  }

  // ── 함수 ──

  private void functionRules() {
    for (CodeNode n : nodes.values()) {
      Map<String, String> a = n.attributes();
      String llm = a.get("agent.loop.llm");
      String any = a.get("agent.loop.invoke");
      At at = new At(n.id(), n.name(), n.location(), "");
      if (llm != null || any != null) {
        add(
            AgentRule.LOOP_INVOKE,
            null,
            llm != null ? Certainty.STATEMENT : Certainty.INFERRED,
            at,
            llm != null ? "모델 호출 " + llm : "invoke " + any);
      }
      String parse = a.get("agent.parse");
      if (parse != null) {
        add(
            AgentRule.OUTPUT_PARSE,
            null,
            Certainty.INFERRED,
            at,
            "모델 호출이 있는 함수에서 " + parse + " · with_structured_output 안 보임");
      }
    }
  }

  // ── 프롬프트 ──

  private void promptRules() {
    int max = (int) cfg.limit("limit.prompt", 8000);
    int cacheLen = (int) cfg.limit("limit.cache.length", 1024);
    int head = (int) cfg.limit("limit.cache.head", 200);
    Map<String, Set<String>> sentences = new LinkedHashMap<>();
    for (Prompt p : prompts) {
      if (p.length() >= max) {
        add(
            AgentRule.PROMPT_LONG,
            null,
            Certainty.STATEMENT,
            at(p),
            p.length() + "자(기준 " + max + "자 이상)");
      }
      if (p.length() >= cacheLen && p.firstVar() >= 0 && p.firstVar() < head) {
        add(
            AgentRule.PROMPT_CACHE,
            null,
            Certainty.INFERRED,
            at(p),
            p.length() + "자 프롬프트의 " + p.firstVar() + "번째 글자에 자리 표시자 {" + p.vars().get(0) + "}");
      }
      for (String s : p.text().split("(?<=[.!?。])\\s+|\\n+")) {
        String norm = s.replaceAll("\\s+", " ").strip();
        if (norm.length() >= 40) {
          sentences.computeIfAbsent(norm, k -> new LinkedHashSet<>()).add(p.id());
        }
      }
    }
    duplicatePrompts(sentences);
  }

  /** 두 프롬프트 이상에 나오는 문장. */
  private void duplicatePrompts(Map<String, Set<String>> sentences) {
    Map<String, List<String>> shared = new LinkedHashMap<>();
    Map<String, String> sample = new HashMap<>();
    sentences.forEach(
        (s, ids) -> {
          if (ids.size() > 1) {
            for (String id : ids) {
              shared.computeIfAbsent(id, k -> new ArrayList<>()).add(s);
              sample.putIfAbsent(id, s);
            }
          }
        });
    for (Prompt p : prompts) {
      List<String> ss = shared.get(p.id());
      if (ss == null) {
        continue;
      }
      Set<String> with = new TreeSet<>();
      for (String s : ss) {
        for (String id : sentences.get(s)) {
          if (!id.equals(p.id())) {
            CodeNode o = nodes.get(id);
            with.add(o == null ? id : o.name());
          }
        }
      }
      String first = sample.get(p.id());
      add(
          AgentRule.PROMPT_DUP,
          null,
          Certainty.STATEMENT,
          at(p),
          "문장 "
              + ss.size()
              + "개가 "
              + String.join(", ", with)
              + " 와 같다: \""
              + (first.length() > 60 ? first.substring(0, 60) + "…" : first)
              + "\"");
    }
  }
}
