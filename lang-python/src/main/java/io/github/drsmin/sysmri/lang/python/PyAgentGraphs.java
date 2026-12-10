package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModules.ClassSym;
import io.github.drsmin.sysmri.lang.python.PyModules.FuncSym;
import io.github.drsmin.sysmri.lang.python.PyModules.Sym;
import io.github.drsmin.sysmri.lang.python.PyModules.VarSym;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 에이전트 추출(D-108): StateGraph 빌더(노드·엣지·조건 엣지·compile)와 프리빌트 에이전트. */
abstract class PyAgentGraphs extends PyAgentTools {

  PyAgentGraphs(PyModules mods) {
    super(mods);
  }

  // ── StateGraph 빌더 ──

  void builders(Scope s) {
    for (Assign b : s.assigns()) {
      if (b.call() == null || b.name().contains(".")) {
        continue;
      }
      String last = b.call().last();
      if (last.equals("StateGraph") || last.equals("MessageGraph")) {
        builder(s, b, last);
      }
    }
  }

  Agent newAgent(Scope s, String kind, int line) {
    Agent ag = new Agent();
    ag.kind = kind;
    ag.module = s.module();
    ag.path = s.file().path();
    ag.location = s.where(line);
    return ag;
  }

  /** {@code builder = StateGraph(State)} 하나와 그 위의 add_node·add_edge·compile. */
  private void builder(Scope s, Assign b, String last) {
    Agent ag = newAgent(s, "langgraph", b.line());
    ag.builder = b.name();
    Arg state = b.call().positional(0);
    if (state == null) {
      state = b.call().keyword("state_schema");
    }
    String st = state == null ? null : state.dotted();
    if (last.equals("MessageGraph")) {
      ag.attrs.put("agent.messages", "MessageGraph");
    }
    if (st != null) {
      ag.attrs.put("agent.state", st);
      state(s.module(), st, ag);
    }
    String name = null;
    for (Call c : s.calls()) {
      if (c.receiver().equals(b.name())) {
        for (Call x : PyLoops.expand(s.file(), c)) { // 목록·반복문으로 등록한 노드·엣지(D-126)
          String n = builderCall(s, ag, b, x);
          name = n != null ? n : name;
        }
      }
    }
    if (s.fn() != null) {
      name = s.fn().qual();
    } else if (name == null) {
      name = b.name();
    }
    register(ag, name);
  }

  /** 빌더 메서드 하나. compile 결과를 받는 변수 이름이 있으면 돌려준다. */
  private String builderCall(Scope s, Agent ag, Assign b, Call c) {
    switch (c.last()) {
      case "add_node" -> addNode(s, ag, c);
      case "add_edge" -> addEdge(ag, c);
      case "add_conditional_edges" ->
          conditional(s, ag, str(c.positional(0)), c.positional(1), arg(c, 2, "path_map"));
      case "set_entry_point" -> ag.edges.add("START>" + norm(str(c.positional(0))));
      case "set_finish_point" -> ag.edges.add(norm(str(c.positional(0))) + ">END");
      case "set_conditional_entry_point" ->
          conditional(s, ag, "START", c.positional(0), arg(c, 1, "path_map"));
      case "add_sequence" -> sequence(s, ag, c);
      case "compile" -> {
        compileArgs(s, ag, c);
        Assign to = s.assignAt(c.line());
        if (to != null && to.call() != null && to.call().target().equals(b.name() + ".compile")) {
          return to.name();
        }
      }
      default -> {}
    }
    return null;
  }

  void register(Agent ag, String name) {
    String id = "agent:" + ag.module + "." + name;
    if (agents.containsKey(id)) {
      id = id + "@" + ag.location.substring(ag.location.lastIndexOf(':') + 1);
    }
    ag.id = id;
    if (ag.name == null) {
      ag.name = name;
    }
    agents.put(id, ag);
  }

  void state(String m, String type, Agent ag) {
    Sym s = mods.dotted(m, type);
    if (!(s instanceof ClassSym c)) {
      return;
    }
    for (ClassSym x : mods.lineage(c)) {
      if (x.cls().bases().stream()
          .anyMatch(b -> b.endsWith("MessagesState") || b.endsWith("AgentState"))) {
        ag.attrs.put("agent.messages", "MessagesState");
        return;
      }
      PyFile f = mods.files().get(x.module());
      if (f != null && f.marks().containsKey("add_messages")) {
        ag.attrs.put("agent.messages", "add_messages");
        return;
      }
    }
    if (c.cls().bases().stream().anyMatch(b -> b.endsWith("MessagesState"))) {
      ag.attrs.put("agent.messages", "MessagesState");
    }
  }

  void addNode(Scope s, Agent ag, Call c) {
    Arg first = c.positional(0);
    if (first == null) {
      first = c.keyword("node");
    }
    Arg second = c.positional(1);
    if (second == null) {
      second = c.keyword("action");
    }
    second = branch(second);
    String name;
    Arg target;
    if (first != null && first.str() != null) {
      name = first.str();
      target = second;
    } else {
      target = first;
      String d = first == null ? null : first.dotted();
      name = d == null ? "?" : d.substring(d.lastIndexOf('.') + 1);
    }
    for (Arg x : c.args()) {
      if ("retry_policy".equals(x.kw()) || "retry".equals(x.kw())) {
        ag.marks.putIfAbsent("retry_policy", s.where(c.line()));
      }
    }
    ag.nodes.put(name, nodeTarget(s, ag, name, target));
  }

  /**
   * {@code trace.node(n, fn) if cond else fn} 같은 조건식이면 이름 하나인 쪽(대개 {@code else} 뒤 원래 함수)을
   * 고른다(D-126).
   */
  static Arg branch(Arg a) {
    if (a == null) {
      return null;
    }
    List<Tok> t = a.toks();
    int[] at = ifElse(t);
    if (at[0] <= 0 || at[1] <= at[0]) {
      return a;
    }
    Arg tail = new Arg(a.kw(), t.subList(at[1] + 1, t.size()));
    return tail.dotted() != null ? tail : new Arg(a.kw(), t.subList(0, at[0]));
  }

  private static int nest(Tok k) {
    return k.is("(") || k.is("[") || k.is("{") ? 1 : k.is(")") || k.is("]") || k.is("}") ? -1 : 0;
  }

  /** 괄호 밖 첫 {@code if} 와 마지막 {@code else} 자리(없으면 -1). */
  private static int[] ifElse(List<Tok> t) {
    int depth = 0;
    int[] at = {-1, -1};
    for (int i = 0; i < t.size(); i++) {
      Tok k = t.get(i);
      depth += nest(k);
      if (depth == 0 && k.name()) {
        at[0] = k.text().equals("if") && at[0] < 0 ? i : at[0];
        at[1] = k.text().equals("else") ? i : at[1];
      }
    }
    return at;
  }

  /** 노드 대상 → 함수 id·에이전트 id·{@code tools}(ToolNode). 모르면 빈 값. */
  String nodeTarget(Scope s, Agent ag, String name, Arg target) {
    if (target == null) {
      return "";
    }
    List<Tok> t = target.toks();
    List<Call> cs = PyCalls.calls(t, 0, t.size(), t.get(0).line(), null);
    if (!cs.isEmpty()
        && cs.get(0).line() == t.get(0).line()
        && PyCalls.chainEnd(t, 0, t.size()) > 0
        && t.get(PyCalls.chainEnd(t, 0, t.size())).is("(")) {
      return callTarget(s, ag, cs.get(0));
    }
    String d = target.dotted();
    if (d == null) {
      return "";
    }
    Assign local = s.fn() == null ? null : s.local(d);
    if (local != null && local.call() != null) {
      return callTarget(s, ag, local.call());
    }
    Sym sym = mods.dotted(s.module(), d);
    return symTarget(ag, sym, s);
  }

  String symTarget(Agent ag, Sym sym, Scope s) {
    if (sym instanceof FuncSym f) {
      return PyLinker.funcId(f.module(), f.func());
    }
    if (sym instanceof VarSym v && v.assign().call() != null) {
      Call c = v.assign().call();
      if (c.last().equals("compile")) {
        return "agent:" + v.module() + "." + v.assign().name();
      }
      if (PREBUILT.contains(c.last())) {
        return "agent:" + v.module() + "." + v.assign().name();
      }
      return callTarget(
          new Scope(v.module(), mods.files().get(v.module()), null, List.of(), List.of()), ag, c);
    }
    if (sym instanceof ClassSym c) {
      Func call = mods.func(c.module(), c.cls().qual() + ".__call__");
      if (call != null) {
        return PyLinker.funcId(c.module(), call);
      }
    }
    return "";
  }

  String callTarget(Scope s, Agent ag, Call c) {
    if (c.last().equals("ToolNode") || c.last().equals("ToolExecutor")) {
      for (ToolRef t : tools(s, c.positional(0) != null ? c.positional(0) : c.keyword("tools"))) {
        ag.tools.putIfAbsent(t.name(), t);
      }
      return "tools";
    }
    if (c.last().equals("RunnableLambda")) {
      String d = c.positional(0) == null ? null : c.positional(0).dotted();
      return d == null ? "" : symTarget(ag, mods.dotted(s.module(), d), s);
    }
    if (PREBUILT.contains(c.last())) {
      return "";
    }
    Sym sym = mods.dotted(s.module(), c.target());
    if (sym instanceof ClassSym cls) {
      return symTarget(ag, cls, s);
    }
    return "";
  }

  void addEdge(Agent ag, Call c) {
    Arg from = c.positional(0);
    if (from == null) {
      from = c.keyword("start_key");
    }
    Arg to = c.positional(1);
    if (to == null) {
      to = c.keyword("end_key");
    }
    String target = norm(str(to));
    if (from != null && from.toks().size() > 1 && from.toks().get(0).is("[")) {
      for (String f : from.strings()) {
        ag.edges.add(norm(f) + ">" + target);
      }
      return;
    }
    ag.edges.add(norm(str(from)) + ">" + target);
  }

  void conditional(Scope s, Agent ag, String source, Arg router, Arg map) {
    String src = norm(source);
    List<String> targets = new ArrayList<>();
    if (map != null) {
      targets.addAll(mapTargets(map));
    }
    String r = router == null ? null : router.dotted();
    if (r != null) {
      if (r.endsWith("tools_condition")) {
        if (targets.isEmpty()) {
          targets.add("tools");
          targets.add("END");
        }
      } else {
        Sym sym = mods.dotted(s.module(), r);
        if (sym instanceof FuncSym f) {
          ag.routers.put(PyLinker.funcId(f.module(), f.func()), src);
          if (targets.isEmpty()) {
            f.func().extra().retLits().forEach(x -> targets.add(norm(x)));
          }
        }
      }
    }
    if (targets.isEmpty()) {
      targets.add("*");
    }
    targets.forEach(t -> ag.edges.add(src + "?>" + norm(t)));
  }

  /** {@code {"a": "x", "b": END}} 의 값·{@code ["x", "y"]} 의 문자열. */
  /** {@code ["tools", END]} 꼴 목록: 문자열과 END 이름. */
  private static List<String> listTargets(List<Tok> t) {
    List<String> out = new ArrayList<>();
    for (Tok x : t) {
      if (x.kind() == Kind.STRING || x.is("END")) {
        out.add(norm(x.text()));
      }
    }
    return out;
  }

  static List<String> mapTargets(Arg map) {
    List<Tok> t = map.toks();
    List<String> out = new ArrayList<>();
    if (t.isEmpty()) {
      return out;
    }
    if (t.get(0).is("[")) {
      return listTargets(t);
    }
    if (!t.get(0).is("{")) {
      return out;
    }
    int close = PyCalls.close(t, 0);
    for (Arg a : PyCalls.args(t, 0, close)) {
      List<Tok> p = a.toks();
      for (int i = 0; i < p.size(); i++) {
        if (p.get(i).is(":") && i + 1 < p.size()) {
          List<Tok> v = p.subList(i + 1, p.size());
          if (v.size() == 1 && v.get(0).kind() == Kind.STRING) {
            out.add(norm(v.get(0).text()));
          } else {
            String d = PyFileParser.dotted(v, 0, v.size());
            out.add(norm(d));
          }
          break;
        }
      }
    }
    return out;
  }

  void sequence(Scope s, Agent ag, Call c) {
    Arg a = c.positional(0);
    if (a == null || a.toks().isEmpty() || !a.toks().get(0).is("[")) {
      return;
    }
    String prev = null;
    for (Arg x : PyCalls.args(a.toks(), 0, PyCalls.close(a.toks(), 0))) {
      String d = x.dotted();
      if (d == null) {
        continue;
      }
      String name = d.substring(d.lastIndexOf('.') + 1);
      ag.nodes.put(name, symTarget(ag, mods.dotted(s.module(), d), s));
      if (prev != null) {
        ag.edges.add(prev + ">" + name);
      }
      prev = name;
    }
  }

  void compileArgs(Scope s, Agent ag, Call c) {
    for (Arg x : c.args()) {
      if (x.kw() == null) {
        continue;
      }
      switch (x.kw()) {
        case "checkpointer" -> ag.attrs.put("agent.checkpointer", text(x));
        case "interrupt_before", "interrupt_after" ->
            ag.marks.putIfAbsent("hitl", x.kw() + "=" + String.join(",", x.strings()));
        case "name" -> {
          if (x.str() != null) {
            ag.name = x.str();
          }
        }
        case "store" -> ag.attrs.put("agent.store", text(x));
        default -> {}
      }
    }
  }

  // ── 프리빌트 ──

  void prebuilt(Scope s) {
    for (Call c : s.calls()) {
      if (PREBUILT.contains(c.last()) && !c.target().startsWith("?.")) {
        prebuilt(s, c);
      }
    }
  }

  private void prebuilt(Scope s, Call c) {
    Agent ag = newAgent(s, c.last(), c.line());
    ag.attrs.put("agent.messages", "prebuilt");
    Arg tools = c.keyword("tools");
    if (tools == null
        && (c.last().equals("create_react_agent") || c.last().equals("create_agent"))) {
      tools = c.positional(1);
    }
    addTools(s, ag, tools);
    Arg model = c.keyword("model");
    if (c.last().equals("AgentExecutor")) {
      model = executor(s, ag, c);
    } else if (model == null) {
      model = c.positional(0);
    }
    modelArg(s, ag, c, model);
    for (Arg x : c.args()) {
      if (x.kw() != null) {
        prebuiltArg(s, ag, x);
      }
    }
    register(ag, callName(s, c));
    edges.add(new Edge(s.owner(), ag.id, EdgeKind.DEPENDS_ON, Map.of("agent.use", "create")));
  }

  void addTools(Scope s, Agent ag, Arg tools) {
    for (ToolRef t : tools(s, tools)) {
      ag.tools.putIfAbsent(t.name(), t);
    }
  }

  /** {@code AgentExecutor(agent=create_tool_calling_agent(llm, tools, prompt))} 의 안쪽 정의 → 모델 인자. */
  private Arg executor(Scope s, Agent ag, Call c) {
    Arg inner = c.keyword("agent");
    String d = inner == null ? null : inner.dotted();
    Assign def = d == null ? null : s.local(d);
    if (def == null && d != null && mods.dotted(s.module(), d) instanceof VarSym v) {
      def = v.assign();
    }
    if (def == null || def.call() == null) {
      return null;
    }
    if (ag.tools.isEmpty()) {
      addTools(s, ag, arg(def.call(), 1, "tools"));
    }
    return arg(def.call(), 0, "llm");
  }

  private void prebuiltArg(Scope s, Agent ag, Arg x) {
    switch (x.kw()) {
      case "checkpointer" -> ag.attrs.put("agent.checkpointer", text(x));
      case "interrupt_before", "interrupt_after" ->
          ag.marks.putIfAbsent("hitl", x.kw() + "=" + String.join(",", x.strings()));
      case "max_iterations", "max_execution_time" ->
          ag.marks.putIfAbsent("limit", x.kw() + "=" + text(x));
      case "pre_model_hook" -> ag.marks.putIfAbsent("trim", "pre_model_hook=" + text(x));
      case "response_format" -> ag.attrs.put("agent.structured", "response_format");
      case "name" -> ag.name = x.str() != null ? x.str() : ag.name;
      case "agents" -> subagents(s, ag, x);
      case "prompt", "system_prompt", "state_modifier" -> {
        String p = x.dotted() == null ? null : promptRef(s.module(), x.dotted());
        if (p != null) {
          ag.attrs.put("agent.prompt", p);
        }
      }
      default -> {}
    }
    Map<String, Integer> found = new HashMap<>();
    PyMarks.scan(x.toks(), found);
    found.forEach((k, line) -> ag.marks.putIfAbsent(group(k), k + "@" + s.where(line)));
  }

  private void subagents(Scope s, Agent ag, Arg x) {
    for (String n : PyCalls.listNames(x.toks())) {
      if (mods.dotted(s.module(), n) instanceof VarSym v) {
        ag.subagents.add("agent:" + v.module() + "." + v.assign().name());
      }
    }
  }

  /** 프리빌트 에이전트 이름: 받는 변수 → 둘러싼 함수 → 호출 자리. */
  static String callName(Scope s, Call c) {
    Assign v = s.assignAt(c.line());
    if (v != null && !v.name().contains(".")) {
      return s.fn() == null ? v.name() : s.fn().qual() + "." + v.name();
    }
    return s.fn() != null ? s.fn().qual() : c.last() + "@" + c.line();
  }
}
