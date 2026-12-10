package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentMeasured.AgentStat;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.ModelStat;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.NodeStat;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.ThreadStat;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.ToolStat;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Model;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Tool;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 실측(트레이스) 규칙(D-109). 정적 소견에 실측을 덧붙이고, 기준을 넘으면 확인 수준을 확정(실측)으로 올린다. 기준에 못 미치면 확인 수준은 그대로 두고 근거에 실측
 * 값만 적는다(부풀리지 않는다). 실측으로만 보이는 것(실행 단계 많음·실패·느린 노드·큰 입력)은 새 소견 — 늘 확정(실측).
 */
final class AgentTraceChecks {

  private final AgentTuningConfig cfg;
  private final Map<String, CodeNode> nodes;
  private final Map<String, List<CodeEdge>> out;
  private final AgentTuning parts;
  private final AgentMeasured m;
  private final Map<String, AgentFinding> found = new LinkedHashMap<>();

  AgentTraceChecks(
      AgentTuningConfig cfg,
      Map<String, CodeNode> nodes,
      Map<String, List<CodeEdge>> out,
      AgentTuning parts,
      AgentMeasured m) {
    this.cfg = cfg;
    this.nodes = nodes;
    this.out = out;
    this.parts = parts;
    this.m = m;
  }

  List<AgentFinding> run(List<AgentFinding> statics) {
    for (AgentFinding f : statics) {
      found.put(key(f.rule(), f.target(), f.location()), upgrade(f));
    }
    if (!m.isEmpty()) {
      loops();
      errors();
      slow();
      tokens();
    }
    return new ArrayList<>(found.values());
  }

  private static String key(AgentRule r, String target, String location) {
    return r.id() + "|" + target + "|" + location;
  }

  private int steps() {
    return (int) cfg.limit("limit.trace.steps", 10);
  }

  private double slowMs() {
    return cfg.limit("limit.trace.slow.ms", 30000);
  }

  // ───────────────────────── 정적 소견 올리기 ─────────────────────────

  private AgentFinding upgrade(AgentFinding f) {
    return switch (f.rule()) {
      case LOOP_LIMIT -> loopLimit(f);
      case MESSAGES -> messages(f);
      case MODEL_TIMEOUT -> timeout(f);
      case MODEL_HEAVY -> heavy(f);
      case LOOP_INVOKE -> loopInvoke(f);
      default -> f;
    };
  }

  private static AgentFinding with(AgentFinding f, boolean measured, String evidence) {
    return new AgentFinding(
        f.rule(),
        f.level(),
        measured ? Certainty.MEASURED : f.certainty(),
        f.target(),
        f.name(),
        f.location(),
        f.agent(),
        f.evidence() + " · 실측: " + evidence + (measured ? "" : "(기준 미만, 확인 수준 그대로)"));
  }

  private AgentFinding loopLimit(AgentFinding f) {
    AgentStat a = m.agent(f.target());
    if (a == null) {
      return f;
    }
    boolean hit = a.recursion() > 0 || a.maxSteps() >= steps();
    return with(f, hit, loopText(a));
  }

  private String loopText(AgentStat a) {
    return "실행 "
        + a.runs()
        + "번 최대 "
        + a.maxSteps()
        + "단계(평균 "
        + one(a.avgSteps())
        + ", 기준 "
        + steps()
        + ") · 모델 호출 최대 "
        + a.maxLlm()
        + "번"
        + (a.recursion() > 0 ? " · 재귀 한도 오류 " + a.recursion() + "번" : "");
  }

  private AgentFinding messages(AgentFinding f) {
    ThreadStat worst = null;
    for (ThreadStat t : m.threads()) {
      if (agentId(t.agent()).equals(f.target()) && (worst == null || t.ratio() > worst.ratio())) {
        worst = t;
      }
    }
    if (worst == null) {
      return f;
    }
    double growth = cfg.limit("limit.trace.growth", 3);
    return with(f, worst.ratio() >= growth, threadText(worst, growth));
  }

  private static String threadText(ThreadStat t, double growth) {
    return "스레드 "
        + t.thread()
        + " 입력 토큰 "
        + n(t.first())
        + " → "
        + n(t.max())
        + "("
        + one(t.ratio())
        + "배, 기준 "
        + one(growth)
        + "배 · 실행 "
        + t.runs()
        + "번·모델 호출 "
        + t.calls()
        + "번)";
  }

  private AgentFinding timeout(AgentFinding f) {
    List<ModelStat> ms = modelsFor(f.target());
    if (ms.isEmpty()) {
      return f;
    }
    int calls = 0;
    int timeouts = 0;
    double max = -1;
    double p95 = -1;
    for (ModelStat s : ms) {
      calls += s.calls();
      timeouts += s.timeouts();
      max = Math.max(max, s.ms().max());
      p95 = Math.max(p95, s.ms().p95());
    }
    boolean hit = timeouts > 0 || max >= slowMs();
    return with(
        f,
        hit,
        "모델 호출 "
            + calls
            + "번 p95 "
            + sec(p95)
            + "·최대 "
            + sec(max)
            + "(기준 "
            + sec(slowMs())
            + ")"
            + (timeouts > 0 ? " · 타임아웃 오류 " + timeouts + "번" : ""));
  }

  /** 정적 모델 설정 → 트레이스 모델들: 모델 이름이 맞으면 그것, 아니면 그 설정을 쓰는 에이전트의 모델 호출 전부. */
  private List<ModelStat> modelsFor(String modelId) {
    Model model = null;
    for (Model x : parts.models()) {
      if (x.id().equals(modelId)) {
        model = x;
      }
    }
    if (model == null) {
      return List.of();
    }
    String want = model.get("model").toLowerCase(Locale.ROOT);
    List<ModelStat> byName = new ArrayList<>();
    List<ModelStat> byAgent = new ArrayList<>();
    for (ModelStat s : m.models()) {
      if (sameModel(s.model().toLowerCase(Locale.ROOT), want)) {
        byName.add(s);
      }
      List<String> used = List.of(s.agents().split(",\\s*"));
      if (model.agents().stream().anyMatch(used::contains)) {
        byAgent.add(s);
      }
    }
    if (!byName.isEmpty()) {
      return byName;
    }
    return want.isEmpty() ? byAgent : List.of();
  }

  private static boolean sameModel(String got, String want) {
    return !want.isEmpty()
        && (got.equals(want) || got.endsWith("/" + want) || got.startsWith(want));
  }

  private AgentFinding heavy(AgentFinding f) {
    NodeStat s = nodeOfFunction(f.target(), f.agent());
    if (s == null || s.llmCalls() == 0) {
      return f;
    }
    double light = cfg.limit("limit.trace.light.out", 200);
    double avgOut = (double) s.out() / s.llmCalls();
    return with(
        f,
        avgOut <= light,
        "노드 "
            + s.node()
            + " 모델 호출 "
            + s.llmCalls()
            + "번 평균 출력 "
            + n(Math.round(avgOut))
            + "토큰(기준 "
            + n(Math.round(light))
            + " 이하면 가벼운 일)");
  }

  private AgentFinding loopInvoke(AgentFinding f) {
    NodeStat s = nodeOfFunction(f.target(), null);
    if (s == null) {
      return f;
    }
    return with(
        f,
        s.maxLlmPerRun() >= 3,
        "노드 "
            + s.node()
            + " 실행 한 번에 모델 호출 최대 "
            + s.maxLlmPerRun()
            + "번(3번 이상이면 확정) · 노드 p95 "
            + sec(s.ms().p95()));
  }

  /** 함수 id → 그 함수를 노드로 둔 에이전트의 노드 실측. */
  private NodeStat nodeOfFunction(String fn, String agentName) {
    for (Agent a : parts.agents()) {
      if (agentName != null && !agentName.isEmpty() && !a.name().equals(agentName)) {
        continue;
      }
      for (CodeEdge e : out.getOrDefault(a.id(), List.of())) {
        String node = e.attributes().get("agent.node");
        if (e.kind() == EdgeKind.ROUTES_TO && node != null && e.to().equals(fn)) {
          for (NodeStat s : m.nodes()) {
            if (s.agent().equals(a.name()) && s.node().equals(node)) {
              return s;
            }
          }
        }
      }
    }
    return null;
  }

  // ───────────────────────── 실측으로만 보이는 소견 ─────────────────────────

  private void add(AgentRule rule, String variant, AgentChecks.At at, String evidence) {
    if (cfg.off(rule)) {
      return;
    }
    found.putIfAbsent(
        key(rule, at.target(), at.location()),
        new AgentFinding(
            rule,
            cfg.level(rule, variant),
            Certainty.MEASURED,
            at.target(),
            at.name(),
            at.location(),
            at.agent(),
            evidence));
  }

  private AgentChecks.At atAgent(String agentName) {
    for (Agent a : parts.agents()) {
      if (a.name().equals(agentName)) {
        return new AgentChecks.At(a.id(), a.name(), a.location(), a.name());
      }
    }
    return new AgentChecks.At(agentName, agentName, "", agentName);
  }

  private String agentId(String agentName) {
    return atAgent(agentName).target();
  }

  /** 노드 → 그 노드 함수(없으면 에이전트). */
  private AgentChecks.At atNode(String agentName, String node) {
    AgentChecks.At a = atAgent(agentName);
    for (CodeEdge e : out.getOrDefault(a.target(), List.of())) {
      if (e.kind() == EdgeKind.ROUTES_TO && node.equals(e.attributes().get("agent.node"))) {
        CodeNode fn = nodes.get(e.to());
        if (fn != null) {
          return new AgentChecks.At(fn.id(), node, fn.location(), agentName);
        }
      }
    }
    return new AgentChecks.At(a.target(), node, a.location(), agentName);
  }

  private AgentChecks.At atTool(String agentName, String tool) {
    for (Tool t : parts.tools()) {
      if (t.name().equals(tool) && (t.agents().isEmpty() || t.agents().contains(agentName))) {
        return new AgentChecks.At(t.id(), t.name(), t.location(), agentName);
      }
    }
    AgentChecks.At a = atAgent(agentName);
    return new AgentChecks.At(a.target(), tool, a.location(), agentName);
  }

  /** 상한이 있어도(정적 loop.limit 소견이 없어도) 실행 단계가 많거나 재귀 한도에 걸렸다. */
  private void loops() {
    for (AgentStat a : m.agents()) {
      AgentChecks.At at = atAgent(a.agent());
      if (found.containsKey(key(AgentRule.LOOP_LIMIT, at.target(), at.location()))) {
        continue;
      }
      if (a.recursion() > 0 || a.maxSteps() >= steps()) {
        add(AgentRule.TRACE_LOOP, a.recursion() > 0 ? "recursion" : null, at, loopText(a));
      }
    }
  }

  /** 도구·노드·모델 실패. 실행 전체를 끝낸 실패는 갈래 aborted. */
  private void errors() {
    double rate = cfg.limit("limit.trace.error.rate", 0.05);
    for (ToolStat t : m.tools()) {
      if (t.errors() > 0 && (double) t.errors() / t.calls() >= rate) {
        add(
            AgentRule.TRACE_ERROR,
            t.aborted() > 0 ? "aborted" : null,
            atTool(t.agent(), t.tool()),
            "도구 "
                + t.tool()
                + " 호출 "
                + t.calls()
                + "번 중 실패 "
                + t.errors()
                + "번("
                + pct((double) t.errors() / t.calls())
                + ")"
                + (t.aborted() > 0 ? " · 그중 " + t.aborted() + "번은 실행 전체가 오류로 끝남" : "")
                + " · 예: "
                + t.sampleError());
      }
    }
    for (ModelStat s : m.models()) {
      if (s.errors() > 0 && (double) s.errors() / s.calls() >= rate) {
        String agent = s.agents().split(",\\s*")[0];
        AgentChecks.At at =
            s.nodes().isEmpty() ? atAgent(agent) : atNode(agent, s.nodes().split(",\\s*")[0]);
        add(
            AgentRule.TRACE_ERROR,
            null,
            new AgentChecks.At(at.target(), s.model(), at.location(), s.agents()),
            "모델 "
                + s.model()
                + " 호출 "
                + s.calls()
                + "번 중 실패 "
                + s.errors()
                + "번("
                + pct((double) s.errors() / s.calls())
                + ")"
                + (s.retries() > 0 ? " · 다시 부름 " + s.retries() + "번" : "")
                + " · 예: "
                + s.sampleError());
      }
    }
  }

  /** p95 가 기준을 넘는 노드. */
  private void slow() {
    for (NodeStat s : m.nodes()) {
      if (s.ms().p95() >= slowMs()) {
        add(
            AgentRule.TRACE_SLOW,
            null,
            atNode(s.agent(), s.node()),
            "노드 "
                + s.node()
                + " 실행 "
                + s.calls()
                + "번 p95 "
                + sec(s.ms().p95())
                + "·최대 "
                + sec(s.ms().max())
                + "(기준 "
                + sec(slowMs())
                + ")"
                + (s.share() >= 0 ? " · 전체 실행 시간의 " + pct(s.share()) : "")
                + (s.models().isEmpty() ? "" : " · 모델 " + s.models()));
      }
    }
  }

  /** 모델 호출 한 번 입력 토큰이 기준보다 큰 노드. */
  private void tokens() {
    double max = cfg.limit("limit.trace.tokens", 16000);
    for (NodeStat s : m.nodes()) {
      if (s.llmCalls() == 0) {
        continue;
      }
      double avg = (double) s.in() / s.llmCalls();
      if (avg >= max) {
        add(
            AgentRule.TRACE_TOKENS,
            null,
            atNode(s.agent(), s.node()),
            "노드 "
                + s.node()
                + " 모델 호출 "
                + s.llmCalls()
                + "번 평균 입력 "
                + n(Math.round(avg))
                + "토큰(기준 "
                + n(Math.round(max))
                + ")");
      }
    }
  }

  // ───────────────────────── 글 ─────────────────────────

  static String n(long v) {
    return String.format(Locale.ROOT, "%,d", v);
  }

  static String one(double v) {
    return String.format(Locale.ROOT, "%.1f", v);
  }

  static String sec(double ms) {
    return ms < 0 ? "모름" : String.format(Locale.ROOT, "%.1f초", ms / 1000);
  }

  static String pct(double r) {
    return String.format(Locale.ROOT, "%.0f%%", r * 100);
  }
}
