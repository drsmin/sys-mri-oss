package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Tool;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 에이전트 보안·가드레일 규칙(D-115). 언어 플러그인이 실은 속성만 읽는다:
 *
 * <ul>
 *   <li>도구 함수 {@code agent.tool.exec|effect|input}(몸체에서 본 셸·코드 실행, 쓰기·삭제·발송, 바깥 내용 읽기 — {@code
 *       호출@경로:줄}). 도구에서 EXECUTES → QUERY → WRITES 로 닿는 표 쓰기도 바깥 동작으로 본다.
 *   <li>함수 {@code agent.untrusted}(바깥 내용을 읽고 같은 함수에서 모델을 부름, 가드레일 표식 없음).
 *   <li>에이전트 {@code agent.guard}(가드레일 표식)·{@code agent.structured}·{@code agent.mcp}(이은 MCP 서버
 *       id)·{@code agent.mcp.all}(서버 도구를 통째로 붙임).
 *   <li>CONTAINER {@code mcp:}({@code mcp.transport|command|url|auth|config}).
 * </ul>
 *
 * 몸체 근거가 없을 때만 도구 이름 낱말({@code agent.words.untrusted|exec|risky})로 미루어 추정으로 낸다. 사람 승인 없는 위험
 * 도구(tool.hitl)는 이름으로 잡는 D-108 판정에 더해, 이름으로는 안 걸렸지만 몸체가 바깥 동작을 하는 도구를 도구 자리에 낸다(같은 도구를 두 번 세지 않는다).
 */
final class AgentGuardChecks {

  /** 소견 대상: 그래프 노드 id·이름·위치·에이전트. */
  private record At(String target, String name, String location, String agent) {}

  private static final Pattern CAMEL =
      Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])");
  private static final Pattern LOCAL =
      Pattern.compile(
          "(?i)^[a-z]+://(localhost|127\\.0\\.0\\.1|0\\.0\\.0\\.0|\\[::1]|host\\.docker\\.internal)([:/].*)?$");
  private static final Set<String> FETCHERS =
      Set.of("npx", "uvx", "pipx", "bunx", "pnpm", "docker");

  private final AgentTuningConfig cfg;
  private final Map<String, CodeNode> nodes;
  private final Map<String, List<CodeEdge>> out;
  private final AgentTuning parts;
  private final Map<String, AgentFinding> found = new LinkedHashMap<>();

  AgentGuardChecks(
      AgentTuningConfig cfg,
      Map<String, CodeNode> nodes,
      Map<String, List<CodeEdge>> out,
      AgentTuning parts) {
    this.cfg = cfg;
    this.nodes = nodes;
    this.out = out;
    this.parts = parts;
  }

  List<AgentFinding> run() {
    Set<String> inAgents = new HashSet<>();
    for (Agent a : parts.agents()) {
      agent(a, inAgents);
    }
    looseFunctions(inAgents);
    looseExecTools();
    mcpServers();
    return new ArrayList<>(found.values());
  }

  private void add(AgentRule rule, String variant, Certainty c, At at, String evidence) {
    if (cfg.off(rule)) {
      return;
    }
    found.putIfAbsent(
        rule.id() + "|" + at.target() + "|" + at.location(),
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

  private String attr(String id, String key) {
    CodeNode n = id == null ? null : nodes.get(id);
    return n == null ? "" : n.attributes().getOrDefault(key, "");
  }

  /** 에이전트가 쓰는 도구 하나: 이름과(있으면) 그래프의 도구 함수. */
  private record Use(String name, Tool tool) {
    String id() {
      return tool == null ? null : tool.id();
    }
  }

  /** 에이전트 하나에서 모은 것: 동작 도구 이름, 바깥 입력 근거, 몸체 근거가 있는가. */
  private static final class Seen {
    final List<String> acts = new ArrayList<>();
    final List<String> inputs = new ArrayList<>();
    boolean stated;
  }

  private List<Use> uses(Agent a) {
    List<Use> u = new ArrayList<>();
    for (String name : a.tools()) {
      Tool hit = null;
      for (Tool t : parts.tools()) {
        if (t.name().equals(name) && t.agents().contains(a.name())) {
          hit = t;
          break;
        }
      }
      u.add(new Use(name, hit));
    }
    return u;
  }

  // ── 에이전트 하나 ──

  private void agent(Agent a, Set<String> inAgents) {
    Seen seen = new Seen();
    for (Use u : uses(a)) {
      if (u.id() != null) {
        inAgents.add(u.id()); // 도구 함수 안 모델 호출은 이 에이전트 소견에 든다
      }
      tool(a, u, seen);
    }
    nodeInputs(a, inAgents, seen);
    String guard = attr(a.id(), "agent.guard");
    At at = new At(a.id(), a.name(), a.location(), a.name());
    String acts = String.join(", ", seen.acts);
    if (!seen.inputs.isEmpty() && guard.isEmpty()) {
      add(
          AgentRule.GUARD_INJECTION,
          acts.isEmpty() ? null : "act",
          seen.stated ? Certainty.STATEMENT : Certainty.INFERRED,
          at,
          "바깥 입력 "
              + String.join(", ", seen.inputs)
              + " · 입력 가드레일 안 보임"
              + (acts.isEmpty() ? "" : " · 같은 에이전트의 동작 도구 " + acts));
    }
    if (guard.isEmpty() && attr(a.id(), "agent.structured").isEmpty()) {
      add(
          AgentRule.OUTPUT_GUARD,
          acts.isEmpty() ? null : "act",
          Certainty.INFERRED,
          at,
          "구조화 출력(with_structured_output·response_format)·출력 가드레일(개인정보 가리기·내용 검사) 안 보임"
              + (acts.isEmpty() ? "" : " · 동작 도구 " + acts + " 의 인자도 모델이 만든다"));
    }
  }

  /** 도구 하나: 실행 도구면 tool.exec, 몸체만 바깥 동작이면 tool.hitl(effect), 바깥 입력이면 모은다. */
  private void tool(Agent a, Use u, Seen seen) {
    String exec = attr(u.id(), "agent.tool.exec");
    if (!exec.isEmpty() || hit(u.name(), cfg.words("words.exec"))) {
      exec(a, u, exec);
      seen.acts.add(u.name());
      return;
    }
    boolean risky = hit(u.name(), cfg.words("words.risky"));
    String effect = effect(u.id());
    if (risky || !effect.isEmpty()) {
      seen.acts.add(u.name());
    }
    if (!risky && !effect.isEmpty() && a.hitl().isEmpty()) {
      add(
          AgentRule.TOOL_HITL,
          "effect",
          Certainty.STATEMENT,
          new At(u.id(), u.name(), u.tool().location(), a.name()),
          "도구 몸체에서 " + effect + " · 에이전트에 interrupt·승인 단계 안 보임");
    }
    String in = attr(u.id(), "agent.tool.input");
    if (!in.isEmpty()) {
      seen.inputs.add("도구 " + u.name() + "(" + in + ")");
      seen.stated = true;
    } else if (hit(u.name(), cfg.words("words.untrusted"))) {
      seen.inputs.add("도구 " + u.name() + "(이름)");
    }
  }

  /** 노드 함수가 바깥 내용을 읽고 모델을 부른다. */
  private void nodeInputs(Agent a, Set<String> inAgents, Seen seen) {
    for (CodeEdge e : out.getOrDefault(a.id(), List.of())) {
      if (e.kind() == EdgeKind.ROUTES_TO && !e.attributes().containsKey("agent.tool")) {
        inAgents.add(e.to());
        String in = attr(e.to(), "agent.untrusted");
        if (!in.isEmpty()) {
          seen.inputs.add(
              "노드 " + e.attributes().getOrDefault("agent.node", e.to()) + "(" + in + ")");
        }
      }
    }
  }

  private void exec(Agent a, Use u, String exec) {
    boolean stated = !exec.isEmpty();
    add(
        AgentRule.TOOL_EXEC,
        a.hitl().isEmpty() ? null : "hitl",
        stated ? Certainty.STATEMENT : Certainty.INFERRED,
        new At(
            u.id() == null ? a.id() : u.id(),
            u.name(),
            u.tool() == null ? a.location() : u.tool().location(),
            a.name()),
        (stated ? "도구 몸체에서 " + exec : "이름으로 본 실행 도구 " + u.name())
            + (a.hitl().isEmpty() ? " · 사람 승인 안 보임" : " · 승인 " + a.hitl()));
  }

  /** 도구 함수의 바깥 동작 근거: 몸체 호출, 없으면 표 쓰기(EXECUTES → QUERY → WRITES, 한 단계 CALLS 까지). */
  private String effect(String toolId) {
    if (toolId == null) {
      return "";
    }
    String body = attr(toolId, "agent.tool.effect");
    if (!body.isEmpty()) {
      return body;
    }
    Set<String> tables = new TreeSet<>();
    writes(toolId, tables, 0, new HashSet<>());
    return tables.isEmpty() ? "" : "표 쓰기 " + String.join(", ", tables);
  }

  private void writes(String from, Set<String> tables, int depth, Set<String> seen) {
    if (depth > 2 || !seen.add(from)) {
      return;
    }
    for (CodeEdge e : out.getOrDefault(from, List.of())) {
      CodeNode to = nodes.get(e.to());
      if (e.kind() == EdgeKind.WRITES) {
        String crud = e.attributes().getOrDefault("crud", "");
        tables.add(e.to().replaceFirst("^table:", "") + (crud.isEmpty() ? "" : "(" + crud + ")"));
      } else if (e.kind() == EdgeKind.EXECUTES
          || (e.kind() == EdgeKind.CALLS && to != null && to.kind() != NodeKind.QUERY)) {
        writes(e.to(), tables, depth + 1, seen);
      }
    }
  }

  // ── 에이전트 밖 ──

  /** 에이전트 노드가 아닌 함수(체인·RAG)가 바깥 내용을 읽어 모델에 넘긴다. */
  private void looseFunctions(Set<String> inAgents) {
    for (CodeNode n : nodes.values()) {
      String in = n.attributes().get("agent.untrusted");
      if (in != null && !inAgents.contains(n.id())) {
        add(
            AgentRule.GUARD_INJECTION,
            null,
            Certainty.INFERRED,
            new At(n.id(), n.name(), n.location(), ""),
            "바깥 입력 " + in + " 을 읽는 함수에서 모델 호출 · 입력 가드레일 안 보임");
      }
    }
  }

  /** 어느 에이전트에도 안 붙었지만 몸체가 셸·코드를 실행하는 도구. */
  private void looseExecTools() {
    for (Tool t : parts.tools()) {
      String exec = attr(t.id(), "agent.tool.exec");
      if (!exec.isEmpty() && t.agents().isEmpty()) {
        add(
            AgentRule.TOOL_EXEC,
            null,
            Certainty.STATEMENT,
            new At(t.id(), t.name(), t.location(), ""),
            "도구 몸체에서 " + exec);
      }
    }
  }

  // ── MCP ──

  private void mcpServers() {
    for (CodeNode n : nodes.values()) {
      if (n.kind() != NodeKind.CONTAINER || !n.id().startsWith("mcp:")) {
        continue;
      }
      Map<String, String> m = n.attributes();
      List<String> agents = new ArrayList<>();
      boolean whole = false;
      for (Agent a : parts.agents()) {
        if (AgentTuning.split(attr(a.id(), "agent.mcp"), ",").contains(n.id())) {
          agents.add(a.name());
          whole |= "true".equals(attr(a.id(), "agent.mcp.all"));
        }
      }
      List<String> ev = new ArrayList<>();
      String variant = mcpVariant(m, ev);
      if (whole) {
        ev.add("서버 도구 전부를 거르지 않고 붙임");
      }
      add(
          AgentRule.MCP_SERVER,
          variant,
          Certainty.STATEMENT,
          new At(n.id(), n.name(), n.location(), String.join(",", agents)),
          String.join(" · ", ev));
    }
  }

  private static String mcpVariant(Map<String, String> m, List<String> ev) {
    String cmd = m.getOrDefault("mcp.command", "");
    if (!cmd.isEmpty()) {
      return stdio(cmd, ev);
    }
    String url = m.getOrDefault("mcp.url", "");
    String transport = m.getOrDefault("mcp.transport", "");
    if (!url.isEmpty()) {
      return remote(url, transport, "true".equals(m.get("mcp.auth")), ev);
    }
    String conf = m.getOrDefault("mcp.config", "");
    ev.add(
        conf.isEmpty()
            ? "MCP 연결(" + (transport.isEmpty() ? "방식 모름" : transport) + ")"
            : "연결 설정이 " + conf + " 에 있어 원문으로 확인");
    return null;
  }

  private static String stdio(String cmd, List<String> ev) {
    ev.add("stdio: " + cmd + " · 이 프로세스 권한으로 로컬 명령을 띄움");
    String first = cmd.split(" ", 2)[0].toLowerCase(Locale.ROOT);
    if (FETCHERS.contains(first.replaceFirst(".*/", ""))) {
      ev.add(first + " 는 실행 때 패키지를 내려받는다(판 고정·사내 저장소 확인)");
    }
    return "stdio";
  }

  private static String remote(String url, String transport, boolean auth, List<String> ev) {
    boolean local = LOCAL.matcher(url).matches();
    boolean plain = url.toLowerCase(Locale.ROOT).startsWith("http://") || url.startsWith("ws://");
    ev.add(
        (transport.isEmpty() ? "원격" : transport)
            + ": "
            + url
            + (auth ? " · 인증 머리 있음" : " · 인증 머리 안 보임")
            + (plain && !local ? " · 평문 http" : ""));
    if (local) {
      return "local";
    }
    return !auth || plain ? "open" : null;
  }

  /** 이름을 밑줄·대소문자 바뀜으로 가른 낱말 중 하나가 목록 낱말과 같거나(5자 이상이면) 그 낱말로 시작한다. */
  static boolean hit(String name, List<String> words) {
    if (words.isEmpty()) {
      return false;
    }
    Set<String> parts = new LinkedHashSet<>();
    for (String p : CAMEL.matcher(name).replaceAll("_").split("[_\\-\\s.()]+")) {
      if (!p.isEmpty()) {
        parts.add(p.toLowerCase(Locale.ROOT));
      }
    }
    for (String w : words) {
      for (String p : parts) {
        if (p.equals(w) || (w.length() >= 5 && p.startsWith(w))) {
          return true;
        }
      }
    }
    return false;
  }
}
