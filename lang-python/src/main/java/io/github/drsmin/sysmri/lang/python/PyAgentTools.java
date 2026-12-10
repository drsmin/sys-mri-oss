package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Cls;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModules.ClassSym;
import io.github.drsmin.sysmri.lang.python.PyModules.FuncSym;
import io.github.drsmin.sysmri.lang.python.PyModules.Sym;
import io.github.drsmin.sysmri.lang.python.PyModules.VarSym;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 에이전트 추출(D-108): 도구(@tool·도구 목록·ToolNode·StructuredTool·BaseTool)와 프리빌트의 모델 인자. */
abstract class PyAgentTools extends PyAgentBase {

  PyAgentTools(PyModules mods) {
    super(mods);
  }

  // ── 도구 ──

  void decoratedTools(String m, PyFile f) {
    for (Func fn : f.funcs()) {
      for (Call d : fn.decos()) {
        String last = d.last();
        if (last.equals("tool") || last.equals("function_tool")) {
          String name = argString(d.positional(0), m);
          if (name == null) {
            name = kwString(d, m, "name_or_callable", "name_override", "name");
          }
          ToolRef t =
              toolFunc(
                  m,
                  fn,
                  name == null ? fn.name() : name,
                  kwString(d, m, "description", "description_override"));
          approval(t, d);
        }
      }
    }
  }

  /** {@code @function_tool(needs_approval=True)}: 그 도구는 사람 승인을 거친다(D-116). */
  void approval(ToolRef t, Call d) {
    Arg a = d.keyword("needs_approval");
    if (a != null && !t.nodeId().isEmpty() && !"False".equals(text(a))) {
      extra.computeIfAbsent(t.nodeId(), k -> new TreeMap<>()).put("agent.tool.approval", text(a));
    }
  }

  /** 함수 하나를 도구로 적는다. */
  ToolRef toolFunc(String m, Func fn, String name, String description) {
    String id = PyLinker.funcId(m, fn);
    Map<String, String> a = extra.computeIfAbsent(id, k -> new TreeMap<>());
    if (a.containsKey("agent.tool") && description == null) {
      return new ToolRef(a.get("agent.tool"), id);
    }
    a.put("agent.tool", name);
    String desc = description != null ? description : fn.extra().doc();
    a.put("agent.tool.desc.len", String.valueOf(desc == null ? 0 : desc.strip().length()));
    if (desc != null) {
      String d = desc.strip();
      a.put("agent.tool.desc", d.length() > 300 ? d.substring(0, 300) : d);
    }
    List<String> params =
        fn.extra().params().stream()
            .filter(
                p ->
                    !p.equals("config")
                        && !p.equals("runtime")
                        && !p.equals("state")
                        && !p.startsWith("_"))
            .toList();
    a.put("agent.tool.params", String.valueOf(params.size()));
    String doc = fn.extra().doc() == null ? "" : fn.extra().doc();
    long documented = params.stream().filter(p -> doc.contains(p)).count();
    a.put("agent.tool.params.doc", String.valueOf(documented));
    guards(m, fn, a);
    return new ToolRef(name, id);
  }

  /** 도구 몸체의 셸·코드 실행·바깥 동작·바깥 내용 읽기(D-115). */
  private void guards(String m, Func fn, Map<String, String> a) {
    PyFile f = mods.files().get(m);
    String path = f == null ? m : f.path();
    List<Call> calls = PyAgents.withAssigns(fn.calls(), fn.extra().assigns());
    putIf(a, "agent.tool.exec", PyGuards.exec(calls, path));
    putIf(a, "agent.tool.effect", PyGuards.effect(calls, path));
    putIf(a, "agent.tool.input", PyGuards.input(calls, path));
  }

  private static void putIf(Map<String, String> a, String k, String v) {
    if (v != null) {
      a.put(k, v);
    }
  }

  /** 도구 목록 인자({@code [a, b]}·이름·{@code a + b}) → 도구들. */
  List<ToolRef> tools(Scope s, Arg arg) {
    List<ToolRef> out = new ArrayList<>();
    if (arg == null) {
      return out;
    }
    toolsOf(s.module(), s, arg.toks(), out, 0);
    return out;
  }

  void toolsOf(String m, Scope s, List<Tok> toks, List<ToolRef> out, int depth) {
    if (toks.isEmpty() || depth > 4) {
      return;
    }
    // a + b
    List<List<Tok>> parts = splitTop(toks, "+");
    if (parts.size() > 1) {
      parts.forEach(p -> toolsOf(m, s, p, out, depth + 1));
      return;
    }
    if (toks.get(0).is("[") || toks.get(0).is("(")) {
      int close = PyCalls.close(toks, 0);
      for (Arg a : PyCalls.args(toks, 0, close)) {
        element(m, s, a.toks(), out, depth);
      }
      return;
    }
    String d = PyFileParser.dotted(toks, 0, toks.size());
    if (d == null) {
      return;
    }
    Assign local = s == null ? null : s.local(d);
    if (local != null) {
      local.items().forEach(n -> out.add(tool(m, n)));
      local.list().forEach(c -> out.add(callTool(m, c)));
      mcpTools(local, out);
      return;
    }
    Sym sym = mods.dotted(m, d);
    if (sym instanceof VarSym v) {
      v.assign().items().forEach(n -> out.add(tool(v.module(), n)));
      v.assign().list().forEach(c -> out.add(callTool(v.module(), c)));
      mcpTools(v.assign(), out);
    }
  }

  /**
   * {@code tools = await client.get_tools()}·{@code load_mcp_tools(session)}: MCP 서버 도구 통째(D-115).
   */
  private static void mcpTools(Assign a, List<ToolRef> out) {
    if (a.call() != null && MCP_TOOLS.contains(a.call().last())) {
      out.add(new ToolRef(a.call().last(), ""));
    }
  }

  static final java.util.Set<String> MCP_TOOLS =
      java.util.Set.of(
          "get_tools",
          "load_mcp_tools",
          "mcp_server_tools",
          "aget_tools_from_mcp_url",
          "get_tools_from_mcp_url");

  void element(String m, Scope s, List<Tok> t, List<ToolRef> out, int depth) {
    if (t.isEmpty()) {
      return;
    }
    if (t.get(0).is("*")) {
      toolsOf(m, s, t.subList(1, t.size()), out, depth + 1);
      return;
    }
    String d = PyFileParser.dotted(t, 0, t.size());
    if (d != null) {
      out.add(tool(m, d));
      return;
    }
    List<Call> cs = PyCalls.calls(t, 0, t.size(), t.get(0).line(), null);
    if (!cs.isEmpty()) {
      out.add(callTool(m, cs.get(0)));
    }
  }

  /** 이름 하나 → 도구. */
  ToolRef tool(String m, String name) {
    Sym sym = mods.dotted(m, name);
    if (sym instanceof FuncSym f) {
      String existing =
          extra.getOrDefault(PyLinker.funcId(f.module(), f.func()), Map.of()).get("agent.tool");
      return toolFunc(f.module(), f.func(), existing != null ? existing : f.func().name(), null);
    }
    if (sym instanceof ClassSym c) {
      return toolClass(c);
    }
    if (sym instanceof VarSym v && v.assign().call() != null) {
      return callTool(v.module(), v.assign().call());
    }
    return new ToolRef(name.substring(name.lastIndexOf('.') + 1), "");
  }

  /**
   * {@code StructuredTool.from_function(func=f, ...)}·{@code Tool(name=, func=)}·{@code
   * TavilySearch(...)}.
   */
  ToolRef callTool(String m, Call c) {
    Arg func = c.keyword("func");
    if (func == null) {
      func = c.keyword("fn");
    }
    if (func == null && FUNC_FIRST.contains(c.last())) {
      func = c.positional(0);
    }
    String fname = func == null ? null : func.dotted();
    String name = kwString(c, m, "name", "tool_name", "name_override");
    if (fname != null && mods.dotted(m, fname) instanceof FuncSym f) {
      ToolRef t =
          toolFunc(
              f.module(),
              f.func(),
              name != null ? name : f.func().name(),
              kwString(c, m, "description", "tool_description", "description_override"));
      approval(t, c);
      return t;
    }
    if (name == null && mods.dotted(m, c.target()) instanceof ClassSym cls) {
      return toolClass(cls); // CalculatorTool() — 프로젝트 안 도구 클래스
    }
    return new ToolRef(name != null ? name : c.last(), "");
  }

  /** 첫 위치 인자가 도구 함수인 호출. */
  static final java.util.Set<String> FUNC_FIRST =
      java.util.Set.of("from_function", "tool", "function_tool", "FunctionTool", "from_defaults");

  ToolRef toolClass(ClassSym c) {
    Cls cls = c.cls();
    String id = PyLinker.typeId(c.module(), cls.qual());
    Map<String, String> a = extra.computeIfAbsent(id, k -> new TreeMap<>());
    String name =
        cls.strs().getOrDefault("name", cls.qual().substring(cls.qual().lastIndexOf('.') + 1));
    a.put("agent.tool", name);
    Func run = runMethod(c);
    String desc = cls.strs().get("description");
    if (desc == null && run != null) {
      desc = run.extra().doc();
    }
    a.put("agent.tool.desc.len", String.valueOf(desc == null ? 0 : desc.strip().length()));
    if (desc != null) {
      a.put("agent.tool.desc", desc.length() > 300 ? desc.substring(0, 300) : desc);
    }
    if (run != null) {
      guards(c.module(), run, a); // 클래스 도구의 실행 메서드 몸체(D-116)
    }
    return new ToolRef(name, id);
  }

  /** 도구 클래스의 실행 메서드({@code _run}·{@code run}·{@code __call__}…, 상속 포함). */
  private Func runMethod(ClassSym c) {
    for (ClassSym x : mods.lineage(c)) {
      for (String n : List.of("_run", "_arun", "run", "arun", "__call__", "forward", "call")) {
        Func f = mods.func(x.module(), x.cls().qual() + "." + n);
        if (f != null) {
          return f;
        }
      }
    }
    return null;
  }

  void modelArg(Scope s, Agent ag, Call c, Arg model) {
    if (model == null) {
      return;
    }
    if (model.str() != null) {
      String id = "llm:" + s.where(c.line());
      Map<String, String> a = new TreeMap<>();
      a.put("llm.class", "(문자열)");
      String mv = model.str();
      int colon = mv.indexOf(':');
      if (colon > 0) {
        a.put("llm.provider", mv.substring(0, colon));
        mv = mv.substring(colon + 1);
      }
      a.put("llm.model", mv);
      a.put("llm.scope", s.fn() == null ? "module" : s.fn().qual());
      llmAttrs.putIfAbsent(id, a);
      ag.llms.add(id);
      return;
    }
    List<Tok> t = model.toks();
    List<Call> cs = PyCalls.calls(t, 0, t.size(), t.get(0).line(), null);
    if (!cs.isEmpty() && isModel(s.file(), cs.get(0))) {
      String id = "llm:" + s.where(cs.get(0).line());
      if (llmAttrs.containsKey(id)) {
        ag.llms.add(id);
      }
      return;
    }
    String d = model.dotted();
    String id = d == null ? null : llmRef(s, d);
    if (id != null) {
      ag.llms.add(id);
    }
  }
}
