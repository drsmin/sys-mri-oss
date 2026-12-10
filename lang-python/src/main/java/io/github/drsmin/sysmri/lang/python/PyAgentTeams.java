package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * AutoGen(AgentChat 0.4·옛 0.2)·LlamaIndex 에이전트(D-116)와 프레임워크 호출 나눠 주기. 팀(그룹 채팅·워크플로)은 참가 에이전트를 노드로
 * 둔 에이전트 하나로 싣는다 — 라운드 로빈은 고정 순환, 선택형·스웜·핸드오프는 조건 엣지 {@code *}(모르는 대상).
 */
abstract class PyAgentTeams extends PyAgentKits {

  PyAgentTeams(PyModules mods) {
    super(mods);
  }

  private static final Set<String> AUTOGEN_AGENTS =
      Set.of("AssistantAgent", "ConversableAgent", "CodeExecutorAgent", "UserProxyAgent");

  private static final Set<String> AUTOGEN_TEAMS =
      Set.of(
          "RoundRobinGroupChat",
          "SelectorGroupChat",
          "Swarm",
          "MagenticOneGroupChat",
          "GraphFlow",
          "GroupChat");

  private static final Set<String> LLAMA_AGENTS =
      Set.of("FunctionAgent", "ReActAgent", "CodeActAgent");

  /** 사람이 끼는 참가자 id(AutoGen {@code UserProxyAgent}). */
  private final Set<String> humans = new HashSet<>();

  /** 범위들을 세 번 돈다: 에이전트 → 과제 → 팀·실행 호출(앞 것을 이름으로 찾으므로). */
  void kits(List<Scope> scopes) {
    pass(scopes, this::kitAgent);
    pass(
        scopes,
        (s, c, k) -> {
          if (PyKits.CREWAI.equals(k) && c.last().equals("Task")) {
            crewTask(s, c);
          }
        });
    pass(scopes, this::kitTeam);
    for (Scope s : scopes) {
      for (Call c : s.calls()) {
        if (c.last().equals("run") && !c.receiver().isEmpty()) {
          llamaRun(s, c);
        }
      }
    }
    later.forEach(Runnable::run);
  }

  /** 프레임워크 호출 하나를 받는 일. */
  private interface Step {
    void at(Scope s, Call c, String kit);
  }

  /** 모든 범위의 프레임워크 호출에 한 번씩. */
  private void pass(List<Scope> scopes, Step step) {
    for (Scope s : scopes) {
      for (Call c : s.calls()) {
        String k = PyKits.kit(mods, s.file(), c.target());
        if (k != null) {
          step.at(s, c, k);
        }
      }
    }
  }

  private void kitAgent(Scope s, Call c, String kit) {
    String last = c.last();
    switch (kit) {
      case PyKits.CREWAI -> {
        if (last.equals("Agent") && !c.target().contains(".")) {
          crewAgent(s, c);
        }
      }
      case PyKits.OPENAI -> {
        if (last.equals("Agent") && !c.target().contains(".")) {
          openaiAgent(s, c);
        }
      }
      case PyKits.AUTOGEN -> {
        if (AUTOGEN_AGENTS.contains(last)) {
          autogenAgent(s, c);
        }
      }
      case PyKits.LLAMA -> llamaAgent(s, c);
      default -> {}
    }
  }

  private void kitTeam(Scope s, Call c, String kit) {
    String last = c.last();
    if (kit.equals(PyKits.CREWAI) && last.equals("Crew") && !c.target().contains(".")) {
      crew(s, c);
    } else if (kit.equals(PyKits.OPENAI) && c.target().startsWith("Runner.")) {
      runner(s, c);
    } else if (kit.equals(PyKits.AUTOGEN) && AUTOGEN_TEAMS.contains(last)) {
      team(s, c);
    } else if (kit.equals(PyKits.LLAMA) && c.target().equals("AgentWorkflow")) {
      workflow(s, c);
    }
  }

  // ── AutoGen ──

  private void autogenAgent(Scope s, Call c) {
    String last = c.last();
    String exec = codeExecution(c);
    if (last.equals("UserProxyAgent") && exec == null) {
      if (!"NEVER".equals(argString(c.keyword("human_input_mode"), s.module()))) {
        humans.add("agent:" + s.module() + "." + callName(s, c));
      }
      return;
    }
    Agent ag = kitAgent(s, c, "autogen." + last, false);
    String name = argString(arg(c, 0, "name"), s.module());
    if (name != null) {
      ag.name = name;
    }
    addTools(s, ag, c.keyword("tools"));
    modelKw(s, ag, c, "model_client");
    llmConfig(s, ag, c);
    promptArgs(s, ag, c, "system", "system_message", "description");
    autogenOptions(s, ag, c, exec);
  }

  private void autogenOptions(Scope s, Agent ag, Call c, String exec) {
    if (exec != null) {
      ag.tools.putIfAbsent("code_executor", new ToolRef("code_executor", ""));
    }
    Arg iters = c.keyword("max_tool_iterations");
    if (iters != null && !"1".equals(text(iters))) {
      ag.looping = true;
      limitKw(s, ag, c, "max_tool_iterations");
    }
    limitKw(s, ag, c, "max_consecutive_auto_reply");
    context(s, ag, c);
    if (truthy(c.keyword("output_content_type"))) {
      ag.attrs.put("agent.structured", "output_content_type");
    }
    Arg wb = c.keyword("workbench");
    if (wb != null && text(wb).contains("Mcp")) {
      mcpAll(ag);
    }
  }

  /** 코드 실행기: {@code code_executor=}·0.2 {@code code_execution_config}(False 가 아니면). */
  private static String codeExecution(Call c) {
    Arg a = c.keyword("code_executor");
    if (a != null && truthy(a)) {
      return text(a);
    }
    Arg conf = c.keyword("code_execution_config");
    return conf != null && truthy(conf) ? text(conf) : null;
  }

  /** 대화가 모델 문맥에 계속 쌓이는가: 0.4 기본은 무제한 문맥, 버퍼·앞뒤·토큰 제한 문맥이면 자른다. */
  private void context(Scope s, Agent ag, Call c) {
    if (!ag.kind.endsWith("AssistantAgent") && !ag.kind.endsWith("ConversableAgent")) {
      return;
    }
    ag.attrs.put("agent.messages", "model_context");
    Arg ctx = c.keyword("model_context");
    if (ctx != null && !text(ctx).contains("Unbounded")) {
      ag.marks.putIfAbsent("trim", "model_context=" + text(ctx) + "@" + s.where(c.line()));
    }
  }

  /** 0.2 {@code llm_config={"config_list": [{"model": "gpt-4o"}], "temperature": 0}}. */
  private void llmConfig(Scope s, Agent ag, Call c) {
    Arg a = c.keyword("llm_config");
    if (a == null || a.toks().isEmpty() || !a.toks().get(0).is("{")) {
      return;
    }
    Map<String, String> m = new TreeMap<>();
    m.put("llm.class", "llm_config");
    List<Tok> t = a.toks();
    for (int i = 0; i + 2 < t.size(); i++) {
      if (t.get(i).kind() == Kind.STRING && t.get(i + 1).is(":")) {
        configKey(m, t.get(i).text(), t.get(i + 2));
      }
    }
    m.put("llm.scope", s.fn() == null ? "module" : s.fn().qual());
    String id = "llm:" + s.where(a.toks().get(0).line());
    llmAttrs.putIfAbsent(id, m);
    ag.llms.add(id);
  }

  private static void configKey(Map<String, String> m, String key, Tok value) {
    String v = value.text();
    switch (key) {
      case "model" -> m.putIfAbsent("llm.model", v);
      case "temperature" -> m.putIfAbsent("llm.temperature", v);
      case "timeout" -> m.putIfAbsent("llm.timeout", v);
      case "max_tokens" -> m.putIfAbsent("llm.max_tokens", v);
      case "api_key" -> {
        if (value.kind() == Kind.STRING) {
          m.put("llm.key", "literal");
        }
      }
      default -> {}
    }
  }

  /** 팀: 참가자를 노드로, 라운드 로빈이면 고정 순환, 나머지는 다음 발화자를 모델·핸드오프가 고른다. */
  private void team(Scope s, Call c) {
    String last = c.last();
    Agent ag = newAgent(s, "autogen." + last, c.line());
    Arg members = c.keyword("participants");
    if (members == null) {
      members = arg(c, 0, "agents");
    }
    List<String> ids = refsOf(s, members, "agent");
    modelKw(s, ag, c, "model_client");
    promptArgs(s, ag, c, "system", "selector_prompt");
    limitKw(s, ag, c, "max_turns", "max_round");
    Arg term = c.keyword("termination_condition");
    if (term != null) {
      String tx = text(term);
      if (tx.matches(".*(MaxMessage|TokenUsage|Timeout|External)Termination.*")) {
        ag.marks.putIfAbsent("limit", "termination_condition@" + s.where(c.line()));
      } else {
        ag.attrs.put("agent.termination", tx.length() > 120 ? tx.substring(0, 120) : tx);
      }
    }
    boolean ring = last.equals("RoundRobinGroupChat");
    register(ag, callName(s, c));
    later.add(() -> members(ag, ids, ring, s.where(c.line())));
  }

  /** 참가자 노드와 엣지(사람 참가자면 승인 단계로 본다). */
  private void members(Agent ag, List<String> ids, boolean ring, String where) {
    List<String> names = new ArrayList<>();
    for (String id : ids) {
      Agent a = known(id);
      String n = a != null ? a.name : id.substring(id.lastIndexOf('.') + 1);
      if (human(id, a)) {
        ag.marks.putIfAbsent("hitl", "UserProxyAgent@" + where);
        n = "user";
      }
      names.add(n);
      ag.nodes.put(n, a == null ? "" : a.id);
      if (a != null) {
        ag.subagents.add(a.id);
      }
    }
    turns(ag, names, ring);
  }

  private boolean human(String id, Agent a) {
    return humans.contains(id) || a == null && humans.stream().anyMatch(h -> h.startsWith(id));
  }

  /** 라운드 로빈은 차례대로 돌고(끝내기 조건에서 END), 나머지는 다음 발화자를 모른다. */
  private static void turns(Agent ag, List<String> names, boolean ring) {
    if (names.isEmpty()) {
      return;
    }
    ag.edges.add("START>" + names.get(0));
    for (int i = 0; i < names.size(); i++) {
      if (ring) {
        ag.edges.add(names.get(i) + "?>" + names.get((i + 1) % names.size()));
        ag.edges.add(names.get(i) + "?>END");
      } else {
        ag.edges.add(names.get(i) + "?>*");
      }
    }
  }

  // ── LlamaIndex ──

  private void llamaAgent(Scope s, Call c) {
    String kind = llamaKind(s, c);
    if (kind == null) {
      return;
    }
    boolean legacy = c.last().equals("from_tools");
    boolean single = c.last().equals("from_tools_or_functions");
    Agent ag = kitAgent(s, c, kind, true);
    String name = argString(c.keyword("name"), s.module());
    if (name != null) {
      ag.name = name;
    }
    Arg tools = c.keyword("tools");
    if (legacy || single) {
      tools = arg(c, 0, single ? "tools_or_functions" : "tools");
    }
    addTools(s, ag, tools);
    modelKw(s, ag, c, "llm");
    promptArgs(s, ag, c, "system", "system_prompt");
    limitKw(s, ag, c, "max_iterations");
    ag.fallbackLimit = "max_iterations 기본 " + (legacy ? "10" : "20") + "(LlamaIndex)";
    if (truthy(c.keyword("code_execute_fn"))) {
      ag.tools.putIfAbsent("code_executor", new ToolRef("code_executor", ""));
    }
    for (String k : List.of("output_cls", "structured_output_fn")) {
      if (truthy(c.keyword(k))) {
        ag.attrs.put("agent.structured", k);
      }
    }
  }

  /** LlamaIndex 에이전트 종류({@code llama.FunctionAgent}·옛 {@code X.from_tools}), 에이전트가 아니면 null. */
  private static String llamaKind(Scope s, Call c) {
    String last = c.last();
    PyModel.Import imp = PyKits.imported(s.file(), c.target());
    String recv = c.receiver();
    if (imp != null && imp.name() != null && !recv.contains(".")) {
      recv = imp.name(); // import X as Y 의 원래 이름
    }
    boolean legacy =
        last.equals("from_tools") && (recv.endsWith("Agent") || recv.endsWith("AgentWorker"));
    boolean single = (recv + "." + last).equals("AgentWorkflow.from_tools_or_functions");
    if (legacy || single) {
      return "llama." + recv.substring(recv.lastIndexOf('.') + 1);
    }
    return LLAMA_AGENTS.contains(last) && !c.target().contains(".") ? "llama." + last : null;
  }

  /** {@code AgentWorkflow(agents=[...], root_agent=...)}: 루트에서 시작해 핸드오프로 넘긴다. */
  private void workflow(Scope s, Call c) {
    Agent ag = newAgent(s, "llama.AgentWorkflow", c.line());
    List<String> ids = refsOf(s, arg(c, 0, "agents"), "agent");
    Arg root = c.keyword("root_agent");
    String rootName = root == null ? null : argString(root, s.module());
    String rootId = root == null || rootName != null ? null : rootRef(s, root);
    ag.fallbackLimit = "max_iterations 기본 20(LlamaIndex)";
    register(ag, callName(s, c));
    later.add(() -> workflowNodes(ag, ids, rootName, rootId));
  }

  /** {@code root_agent=calc}·{@code root_agent=calc.name}. */
  private String rootRef(Scope s, Arg root) {
    String id = refOf(s, root.toks(), "agent");
    if (id == null && root.dotted() != null) {
      id = refId(s, root.dotted().replaceFirst("\\.name$", ""), "agent");
    }
    return id;
  }

  private void workflowNodes(Agent ag, List<String> ids, String rootName, String rootId) {
    String start = null;
    for (String id : ids) {
      Agent a = known(id);
      if (a == null) {
        continue;
      }
      ag.nodes.put(a.name, a.id);
      ag.subagents.add(a.id);
      ag.edges.add(a.name + "?>*");
      if (start == null || a.name.equals(rootName) || a.id.equals(rootId)) {
        start = a.name;
      }
    }
    if (start != null) {
      ag.edges.add("START>" + start);
    }
  }

  /** {@code agent.run(user_msg=..., max_iterations=N)}: 받는 쪽 에이전트에 상한. */
  private void llamaRun(Scope s, Call c) {
    Arg it = c.keyword("max_iterations");
    if (it == null) {
      return;
    }
    Agent ag = known(refId(s, c.receiver(), "agent"));
    if (ag != null && ag.kind.startsWith("llama.")) {
      limitKw(s, ag, c, "max_iterations");
    }
  }
}
