package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModules.FuncSym;
import io.github.drsmin.sysmri.lang.python.PyModules.Sym;
import io.github.drsmin.sysmri.lang.python.PyModules.VarSym;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * LangChain·LangGraph 밖 파이썬 에이전트 프레임워크(D-116) 공용 도움과 CrewAI·OpenAI Agents SDK. 같은 에이전트 속성(D-108)으로
 * 싣는다: 에이전트·크루 = ENTRYPOINT {@code agent:}, 모델 = CONTAINER {@code llm:}, 역할·지시문 = CONTAINER {@code
 * prompt:}. 프레임워크가 안에 품은 모델 ↔ 도구 순환은 {@code agent.looping}, 원문에 상한이 없으면 프레임워크 기본 상한을 그대로 적는다(core 가
 * 지어내지 않게).
 */
abstract class PyAgentKits extends PyAgentGraphs {

  PyAgentKits(PyModules mods) {
    super(mods);
  }

  /** 모든 에이전트를 모은 뒤에 풀 일(다른 에이전트·과제 참조). */
  final List<Runnable> later = new ArrayList<>();

  /** CrewAI 과제 id → 과제. */
  final Map<String, Task> tasks = new LinkedHashMap<>();

  /** CrewAI 과제 하나: 맡은 에이전트와 승인·검증·구조화 근거. */
  static final class Task {
    String name;
    String agent;
    final Map<String, String> marks = new TreeMap<>();
    String structured;
  }

  // ── 공용 ──

  /** 프레임워크 에이전트 하나를 연다(이름은 받는 변수 → 둘러싼 함수). */
  Agent kitAgent(Scope s, Call c, String kind, boolean looping) {
    Agent ag = newAgent(s, kind, c.line());
    ag.looping = looping;
    register(ag, callName(s, c));
    edges.add(new Edge(s.owner(), ag.id, EdgeKind.DEPENDS_ON, Map.of("agent.use", "create")));
    return ag;
  }

  /** 이름 → 에이전트·과제 id({@code self.x}·지역·모듈 변수·만드는 함수). 모르면 null. */
  String refId(Scope s, String d, String prefix) {
    if (d == null) {
      return null;
    }
    if (d.startsWith("self.") && s.fn() != null && s.fn().cls() != null) {
      return prefix + ":" + s.module() + "." + s.fn().cls() + "." + d.substring(5);
    }
    if (s.fn() != null && s.local(d) != null) {
      Call made = s.local(d).call();
      String via = made == null ? null : viaCall(s, made.target(), prefix);
      return via != null ? via : prefix + ":" + s.module() + "." + s.fn().qual() + "." + d;
    }
    Sym sym = mods.dotted(s.module(), d);
    if (sym instanceof VarSym v) {
      return prefix + ":" + v.module() + "." + v.assign().name();
    }
    if (sym instanceof FuncSym f) {
      return prefix + ":" + f.module() + "." + f.func().qual();
    }
    return null;
  }

  /** {@code x = agents.city_agent()}(agents 는 지역 {@code TripAgents()}) → 그 메서드가 만든 것. */
  private String viaCall(Scope s, String target, String prefix) {
    int dot = target.indexOf('.');
    if (dot < 0 || target.startsWith("?")) {
      return null;
    }
    String type = s.fn().types().get(target.substring(0, dot));
    if (type != null && mods.dotted(s.module(), type) instanceof PyModules.ClassSym c) {
      return prefix + ":" + c.module() + "." + c.cls().qual() + "." + target.substring(dot + 1);
    }
    return null;
  }

  /** 인자 하나(이름·{@code self.x()}·{@code handoff(x)}) → id. */
  String refOf(Scope s, List<Tok> t, String prefix) {
    if (t == null || t.isEmpty()) {
      return null;
    }
    String d = PyFileParser.dotted(t, 0, t.size());
    if (d != null) {
      return refId(s, d, prefix);
    }
    Call c = first(t);
    if (c == null) {
      return null;
    }
    if (c.args().isEmpty()) {
      return refId(s, c.target(), prefix);
    }
    Arg inner = arg(c, 0, "agent");
    return inner == null ? null : refId(s, inner.dotted(), prefix); // handoff(agent, ...)
  }

  /** 목록 인자 {@code [a, b()]} → id 들(모르는 것은 뺀다). */
  List<String> refsOf(Scope s, Arg a, String prefix) {
    List<String> out = new ArrayList<>();
    if (a == null || a.toks().isEmpty()) {
      return out;
    }
    List<Tok> t = a.toks();
    if (!t.get(0).is("[") && !t.get(0).is("(")) {
      String one = refOf(s, t, prefix);
      if (one != null) {
        out.add(one);
      }
      return out;
    }
    for (Arg x : PyCalls.args(t, 0, PyCalls.close(t, 0))) {
      String id = refOf(s, x.toks(), prefix);
      if (id != null) {
        out.add(id);
      }
    }
    return out;
  }

  /** 모은 에이전트 중 이 id(만드는 함수 id 면 그 안 변수)에 맞는 것. */
  Agent known(String id) {
    if (id == null) {
      return null;
    }
    Agent a = agents.get(id);
    if (a != null) {
      return a;
    }
    for (Map.Entry<String, Agent> e : agents.entrySet()) {
      if (e.getKey().startsWith(id + ".") || e.getKey().startsWith(id + "@")) {
        return e.getValue();
      }
    }
    return null;
  }

  /** 토큰이 호출 하나로 시작하면 그 호출. */
  static Call first(List<Tok> t) {
    if (t == null || t.isEmpty() || !t.get(0).name()) {
      return null;
    }
    List<Call> cs = PyCalls.calls(t, 0, t.size(), t.get(0).line(), null);
    return cs.isEmpty() ? null : cs.get(0);
  }

  /** 프롬프트 인자: 문자열이면 프롬프트 노드, 프롬프트 상수 이름이면 그것. 처음 것을 {@code agent.prompt} 로. */
  void promptArgs(Scope s, Agent ag, Call c, String role, String... kws) {
    StringBuilder text = new StringBuilder();
    int line = c.line();
    for (String k : kws) {
      Arg a = c.keyword(k);
      if (a == null || a.toks().isEmpty()) {
        continue;
      }
      String str = strOf(a);
      if (str != null) {
        line = text.length() == 0 ? a.toks().get(0).line() : line;
        text.append(text.length() == 0 ? "" : "\n").append(str.strip());
      } else if (a.dotted() != null && promptRef(s.module(), a.dotted()) != null) {
        ag.attrs.putIfAbsent("agent.prompt", promptRef(s.module(), a.dotted()));
      }
    }
    if (text.length() >= 20) {
      String id = prompt(s, line, ag.name + " " + String.join("·", kws), text.toString(), role);
      ag.attrs.putIfAbsent("agent.prompt", id);
    }
  }

  /** 문자열 리터럴(괄호로 감싸 이어 붙인 것 포함)이면 그 내용. */
  static String strOf(Arg a) {
    List<Tok> t = a.toks();
    if (t.size() > 2 && t.get(0).is("(") && PyCalls.close(t, 0) == t.size() - 1) {
      return new Arg(null, t.subList(1, t.size() - 1)).str();
    }
    return a.str();
  }

  /** 모델 인자(이름·문자열·생성 호출) 중 처음 있는 것. */
  void modelKw(Scope s, Agent ag, Call c, String... kws) {
    for (String k : kws) {
      Arg a = c.keyword(k);
      if (a != null) {
        int before = ag.llms.size();
        modelArg(s, ag, c, a);
        if (ag.llms.size() == before) {
          inlineModel(s, ag, a);
        }
      }
    }
  }

  /** {@code llm=LLM(model=...)} 처럼 인자 안에서 바로 만든 모델(모델 생성 호출 자리로 id 를 맞춘다). */
  private void inlineModel(Scope s, Agent ag, Arg a) {
    Call m = first(a.toks());
    if (m != null && isModel(s.file(), m)) {
      String id = "llm:" + s.where(m.line());
      if (llmAttrs.containsKey(id)) {
        ag.llms.add(id);
      }
    }
  }

  /** 상한 키워드 인자를 표식으로. */
  void limitKw(Scope s, Agent ag, Call c, String... kws) {
    for (String k : kws) {
      Arg a = c.keyword(k);
      if (a != null && !"None".equals(text(a))) {
        ag.marks.putIfAbsent("limit", k + "=" + text(a) + "@" + s.where(c.line()));
        return;
      }
    }
  }

  static boolean truthy(Arg a) {
    if (a == null) {
      return false;
    }
    String v = text(a);
    return !v.equals("False") && !v.equals("None") && !v.equals("0") && !v.equals("[]");
  }

  /** MCP 서버 도구를 통째로 붙인 에이전트(같은 모듈의 MCP 연결로 잇는다). */
  static void mcpAll(Agent ag) {
    ag.tools.putIfAbsent("get_tools", new ToolRef("get_tools", ""));
  }

  /** 도구 함수에 사람 승인 표지가 있으면 에이전트 승인으로 본다(Agents SDK {@code needs_approval}). */
  void toolApprovals(Agent ag) {
    for (ToolRef t : ag.tools.values()) {
      String v = extra.getOrDefault(t.nodeId(), Map.of()).get("agent.tool.approval");
      if (v != null) {
        ag.marks.putIfAbsent("hitl", "needs_approval@" + t.name());
      }
    }
  }

  // ── CrewAI ──

  /** {@code Agent(role=, goal=, backstory=, tools=, llm=, max_iter=, allow_code_execution=)}. */
  void crewAgent(Scope s, Call c) {
    Agent ag = kitAgent(s, c, "crewai.Agent", true);
    String role = c.keyword("role") == null ? null : strOf(c.keyword("role"));
    if (role != null && !role.isBlank() && role.strip().length() <= 60) {
      ag.name = role.strip(); // CrewAI 트레이스는 역할을 에이전트 이름으로 쓴다
    }
    addTools(s, ag, c.keyword("tools"));
    modelKw(s, ag, c, "llm", "function_calling_llm");
    limitKw(s, ag, c, "max_iter", "max_execution_time");
    ag.fallbackLimit = "max_iter 기본 20(CrewAI)";
    if (truthy(c.keyword("allow_code_execution"))) {
      ag.tools.putIfAbsent("CodeInterpreterTool", new ToolRef("CodeInterpreterTool", ""));
    }
    promptArgs(s, ag, c, "system", "role", "goal", "backstory");
  }

  /** {@code Task(description=, agent=, human_input=, output_pydantic=, guardrail=, tools=)}. */
  void crewTask(Scope s, Call c) {
    String name = callName(s, c);
    Task t = new Task();
    t.name = name.substring(name.lastIndexOf('.') + 1);
    Arg agent = c.keyword("agent");
    t.agent = agent == null ? null : refOf(s, agent.toks(), "agent");
    String where = s.where(c.line());
    if (truthy(c.keyword("human_input"))) {
      t.marks.put("hitl", "human_input@" + where);
    }
    for (String k : List.of("guardrail", "guardrails")) {
      if (truthy(c.keyword(k))) {
        t.marks.put("guard", k + "@" + where);
      }
    }
    for (String k : List.of("output_pydantic", "output_json")) {
      if (truthy(c.keyword(k))) {
        t.structured = k;
      }
    }
    Arg d = c.keyword("description");
    if (d != null && d.str() != null && d.str().length() >= 20) {
      prompt(s, d.toks().get(0).line(), "Task@" + c.line(), d.str().strip(), "template");
    }
    Agent ag = known(t.agent);
    if (ag != null) {
      t.agent = ag.id;
      t.marks.forEach(ag.marks::putIfAbsent);
      if (t.structured != null) {
        ag.attrs.put("agent.structured", t.structured);
      }
      addTools(s, ag, c.keyword("tools"));
    }
    tasks.put("task:" + s.module() + "." + name, t);
  }

  /** {@code Crew(agents=, tasks=, process=Process.sequential|hierarchical, manager_llm=)}. */
  void crew(Scope s, Call c) {
    Agent ag = newAgent(s, "crewai.Crew", c.line());
    List<Task> ts = new ArrayList<>();
    for (String id : members(s, c.keyword("tasks"), "task")) {
      Task t = tasks.get(id);
      if (t != null) {
        ts.add(t);
      }
    }
    List<Agent> as = new ArrayList<>();
    for (String id : members(s, c.keyword("agents"), "agent")) {
      Agent a = known(id);
      if (a != null) {
        as.add(a);
        ag.subagents.add(a.id);
      }
    }
    modelKw(s, ag, c, "manager_llm", "planning_llm");
    Arg process = c.keyword("process");
    if (process != null && text(process).contains("hierarchical")) {
      hierarchical(ag, as);
    } else {
      sequential(ag, ts);
    }
    for (Task t : ts) {
      t.marks.forEach(ag.marks::putIfAbsent);
      if (t.structured != null) {
        ag.attrs.put("agent.structured", t.structured);
      }
    }
    register(ag, callName(s, c));
    edges.add(new Edge(s.owner(), ag.id, EdgeKind.DEPENDS_ON, Map.of("agent.use", "create")));
  }

  private static void sequential(Agent ag, List<Task> ts) {
    String prev = "START";
    for (Task t : ts) {
      ag.nodes.put(t.name, t.agent == null ? "" : t.agent);
      ag.edges.add(prev + ">" + t.name);
      prev = t.name;
    }
    if (!ts.isEmpty()) {
      ag.edges.add(prev + ">END");
    }
  }

  private static void hierarchical(Agent ag, List<Agent> as) {
    ag.nodes.put("manager", "");
    ag.edges.add("START>manager");
    for (Agent a : as) {
      String n = a.name.substring(a.name.lastIndexOf('.') + 1);
      ag.nodes.put(n, a.id);
      ag.edges.add("manager?>" + n);
      ag.edges.add(n + ">manager");
    }
    ag.edges.add("manager?>END");
    ag.fallbackLimit = "manager max_iter 기본 20(CrewAI)";
  }

  /** {@code self.agents}·{@code self.tasks}(CrewBase 의 {@code @agent}·{@code @task} 메서드) 또는 목록. */
  private List<String> members(Scope s, Arg a, String prefix) {
    if (a != null && ("self." + prefix + "s").equals(a.dotted()) && s.fn() != null) {
      java.util.LinkedHashSet<String> out =
          new java.util.LinkedHashSet<>(); // 같은 이름 두 번 정의하면 뒤 것이 이긴다
      for (Func f : s.file().funcs()) {
        if (s.fn().cls() != null
            && s.fn().cls().equals(f.cls())
            && f.decos().stream().anyMatch(d -> d.last().equals(prefix))) {
          out.add(prefix + ":" + s.module() + "." + f.qual());
        }
      }
      return new ArrayList<>(out);
    }
    return refsOf(s, a, prefix);
  }

  // ── OpenAI Agents SDK ──

  /**
   * {@code Agent(name=, instructions=, model=, model_settings=, tools=, handoffs=, ...guardrails=,
   * output_type=)}.
   */
  void openaiAgent(Scope s, Call c) {
    Agent ag = kitAgent(s, c, "openai.Agent", true);
    String name = argString(c.keyword("name"), s.module());
    if (name == null) {
      name = argString(c.positional(0), s.module());
    }
    if (name != null) {
      ag.name = name;
    }
    addTools(s, ag, c.keyword("tools"));
    promptArgs(s, ag, c, "system", "instructions");
    modelKw(s, ag, c, "model");
    settings(s, ag, c);
    for (String k : List.of("input_guardrails", "output_guardrails")) {
      if (truthy(c.keyword(k))) {
        ag.marks.putIfAbsent("guard", k + "@" + s.where(c.line()));
      }
    }
    if (truthy(c.keyword("output_type"))) {
      ag.attrs.put("agent.structured", "output_type");
    }
    if (truthy(c.keyword("mcp_servers"))) {
      mcpAll(ag);
    }
    ag.fallbackLimit = "max_turns 기본 10(Agents SDK)";
    List<String> hand = refsOf(s, c.keyword("handoffs"), "agent");
    later.add(
        () -> {
          for (String h : hand) {
            Agent to = known(h);
            if (to != null && to != ag) {
              ag.subagents.add(to.id);
            }
          }
          toolApprovals(ag);
        });
  }

  /** {@code model_settings=ModelSettings(temperature=, max_tokens=, ...)} → 그 에이전트 모델 속성. */
  private void settings(Scope s, Agent ag, Call c) {
    Arg a = c.keyword("model_settings");
    Call ms = a == null ? null : first(a.toks());
    if (ms == null || !ms.last().equals("ModelSettings")) {
      return;
    }
    String id = ag.llms.isEmpty() ? null : ag.llms.getLast();
    if (id == null) {
      id = "llm:" + s.where(c.line());
      Map<String, String> m = new TreeMap<>();
      m.put("llm.class", "(ModelSettings)");
      m.put("llm.scope", s.fn() == null ? "module" : s.fn().qual());
      llmAttrs.putIfAbsent(id, m);
      ag.llms.add(id);
    }
    model(ms, llmAttrs.get(id), s.module());
  }

  /** {@code Runner.run(agent, ..., max_turns=, session=)}: 상한·대화 저장소를 그 에이전트에. */
  void runner(Scope s, Call c) {
    Arg a = arg(c, 0, "starting_agent");
    Agent ag = a == null ? null : known(refOf(s, a.toks(), "agent"));
    if (ag == null) {
      return;
    }
    limitKw(s, ag, c, "max_turns");
    Arg session = c.keyword("session");
    if (session != null && !"None".equals(text(session))) {
      ag.attrs.put("agent.messages", "session");
      ag.attrs.put("agent.checkpointer", text(session));
    }
  }
}
