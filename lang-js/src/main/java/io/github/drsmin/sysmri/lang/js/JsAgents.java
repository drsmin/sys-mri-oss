package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.js.JsAgentScan.Graph;
import io.github.drsmin.sysmri.lang.js.JsAgentScan.Llm;
import io.github.drsmin.sysmri.lang.js.JsAgentScan.Prebuilt;
import io.github.drsmin.sysmri.lang.js.JsAgentScan.Prompt;
import io.github.drsmin.sysmri.lang.js.JsAgentScan.Tool;
import io.github.drsmin.sysmri.lang.js.JsModel.Call;
import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Http;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModules.FuncSym;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * LangChain.js·LangGraph.js 에이전트를 파이썬과 같은 속성(D-108·D-115, docs/architecture.md)으로 싣는다(D-116). 판정은
 * core {@code agent.AgentTuning} 이 한다.
 */
final class JsAgents {

  private static final Set<String> INVOKE =
      Set.of("invoke", "stream", "batch", "streamEvents", "call", "predict", "generate");
  private static final Pattern RUNNABLE =
      Pattern.compile("(?i).*(llm|model|chain|chat|runnable|agent).*");
  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_]*)\\}");
  private static final Set<String> EXEC =
      Set.of(
          "exec",
          "execSync",
          "spawn",
          "spawnSync",
          "execFile",
          "execFileSync",
          "eval",
          "Function",
          "runInNewContext",
          "runInThisContext");
  private static final Set<String> EFFECT =
      Set.of(
          "sendMail",
          "unlink",
          "unlinkSync",
          "rm",
          "rmSync",
          "rmdir",
          "writeFile",
          "writeFileSync",
          "deleteOne",
          "deleteMany",
          "destroy");
  private static final Pattern INPUT =
      Pattern.compile(
          "(?i)(fetch|got|ky|axios|axios\\.get|request|cheerio\\.load|.*\\.goto|.*similaritySearch.*|.*Tavily.*|.*loadDocuments|.*Loader\\.load)");

  private final JsLinker l;
  private final JsModules mods;

  /** {@code 경로#변수} → 모델 id·도구·프롬프트 id·에이전트 id. */
  private final Map<String, String> llmVars = new HashMap<>();

  private final Map<String, ToolRef> toolVars = new HashMap<>();
  private final Map<String, String> promptVars = new HashMap<>();
  private final Map<String, String> agentVars = new HashMap<>();

  /** 파일 경로 → MCP 서버 id. */
  private final Map<String, List<String>> mcpByFile = new HashMap<>();

  private record ToolRef(String name, String nodeId) {}

  JsAgents(JsLinker l, JsModules mods) {
    this.l = l;
    this.mods = mods;
  }

  void run() {
    List<JsFile> files =
        mods.files().values().stream().filter(f -> JsAgentScan.agentic(f.imports())).toList();
    if (files.isEmpty()) {
      return;
    }
    mods.files().values().forEach(this::prompts);
    for (JsFile f : files) {
      llms(f);
      tools(f);
      mcps(f);
      secrets(f);
    }
    for (JsFile f : files) {
      for (Prebuilt p : f.agents().prebuilts()) {
        agentVars.put(
            key(f, name(p.var(), p.kind(), p.line())),
            agentId(f, name(p.var(), p.kind(), p.line())));
      }
      for (Graph g : f.agents().graphs()) {
        agentVars.put(key(f, graphName(g)), agentId(f, graphName(g)));
      }
    }
    for (JsFile f : files) {
      f.agents().graphs().forEach(g -> graph(f, g));
      f.agents().prebuilts().forEach(p -> prebuilt(f, p));
      f.funcs().forEach(fn -> uses(f, fn));
    }
  }

  // ── 이름 풀기 ──

  private static String key(JsFile f, String var) {
    return f.path() + "#" + var;
  }

  private static String agentId(JsFile f, String name) {
    return "agent:" + f.module() + "." + name;
  }

  /** 이름 → 그것을 선언한 파일·이름(이 파일 아니면 import 한 곳 한 단계). */
  private String[] where(JsFile f, String name) {
    String head = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
    for (Import im : f.imports()) {
      if (head.equals(im.local()) && im.imported() != null && !im.imported().equals("*")) {
        JsFile target = mods.resolve(f, im.source());
        if (target != null) {
          return new String[] {
            target.path(), im.imported().equals("default") ? head : im.imported()
          };
        }
      }
    }
    return new String[] {f.path(), head};
  }

  private String find(Map<String, String> m, JsFile f, String name) {
    if (name == null) {
      return null;
    }
    String[] w = where(f, name);
    return m.get(w[0] + "#" + w[1]);
  }

  private JsFile file(String path) {
    for (JsFile f : mods.files().values()) {
      if (f.path().equals(path)) {
        return f;
      }
    }
    return null;
  }

  /** 함수 이름 → 함수 노드 id(이 파일·import). */
  private String funcId(JsFile f, String name) {
    if (name == null || name.contains(".")) {
      return null;
    }
    if (mods.local(f, name) instanceof FuncSym s) {
      return JsLinker.funcId(s.file(), s.func());
    }
    return null;
  }

  // ── 모델·프롬프트·도구·MCP ──

  private void llms(JsFile f) {
    for (Llm m : f.agents().llms()) {
      String id = "llm:" + f.path() + ":" + m.line();
      Map<String, String> a = new TreeMap<>(m.attrs());
      a.put("llm.scope", "module");
      if (m.var() != null) {
        a.put("llm.var", m.var());
        llmVars.put(key(f, m.var()), id);
      }
      String model = a.getOrDefault("llm.model", "");
      l.node(
          new CodeNode(
              id,
              NodeKind.CONTAINER,
              JsLinker.LANGUAGE,
              m.cls() + (model.isEmpty() ? "" : " " + model),
              f.path() + ":" + m.line(),
              a));
    }
  }

  private void prompts(JsFile f) {
    for (Prompt p : f.agents().prompts()) {
      String id = "prompt:" + f.path() + ":" + p.line();
      Map<String, String> a = new TreeMap<>();
      String text = p.text();
      a.put("prompt.length", String.valueOf(text.length()));
      a.put("prompt.role", p.role());
      a.put("prompt.text", text.length() > 4000 ? text.substring(0, 4000) : text);
      LinkedHashSet<String> vars = new LinkedHashSet<>();
      var m = PLACEHOLDER.matcher(text);
      int first = -1;
      while (m.find()) {
        vars.add(m.group(1));
        first = first < 0 ? m.start() : first;
      }
      a.put("prompt.vars", String.join(",", vars));
      a.put("prompt.firstvar", String.valueOf(first));
      l.node(
          new CodeNode(
              id, NodeKind.CONTAINER, JsLinker.LANGUAGE, p.name(), f.path() + ":" + p.line(), a));
      if (!p.name().startsWith("prompt@")) {
        promptVars.put(key(f, p.name()), id);
      }
    }
  }

  private void tools(JsFile f) {
    for (Tool t : f.agents().tools()) {
      String id = toolNode(f, t);
      Map<String, String> a = new TreeMap<>();
      a.put("agent.tool", t.name());
      String desc = t.desc() == null ? "" : t.desc().strip();
      if (!JsAgentScan.EXPR.equals(t.desc())) {
        a.put("agent.tool.desc.len", String.valueOf(desc.length()));
      }
      if (!desc.isEmpty() && !JsAgentScan.EXPR.equals(t.desc())) {
        a.put("agent.tool.desc", desc.length() > 300 ? desc.substring(0, 300) : desc);
      }
      a.put("agent.tool.params", String.valueOf(t.params()));
      a.put("agent.tool.params.doc", String.valueOf(t.paramsDoc()));
      Func body = body(f, t);
      if (body != null) {
        guards(f, body, a);
      }
      l.attrs(id, a);
      if (t.var() != null) {
        toolVars.put(key(f, t.var()), new ToolRef(t.name(), id));
      }
    }
  }

  /** 도구 함수 노드: 첫 인자로 넘긴 함수, 아니면 {@code const x = tool(…)} 로 생긴 함수, 그것도 없으면 새로 만든다. */
  private String toolNode(JsFile f, Tool t) {
    String fn = funcId(f, t.fn());
    if (fn != null) {
      return fn;
    }
    Func own = body(f, t);
    if (own != null) {
      return JsLinker.funcId(f, own);
    }
    String id =
        JsLinker.LANGUAGE
            + ":"
            + f.module()
            + "#"
            + (t.var() != null ? t.var() : "tool@" + t.line());
    l.node(
        new CodeNode(
            id,
            NodeKind.FUNCTION,
            JsLinker.LANGUAGE,
            t.name(),
            f.path() + ":" + t.line(),
            Map.of()));
    return id;
  }

  private Func body(JsFile f, Tool t) {
    if (t.fn() != null && mods.local(f, t.fn()) instanceof FuncSym s) {
      return s.func();
    }
    for (Func fn : f.funcs()) {
      if (fn.cls() == null && fn.name().equals(t.var())) {
        return fn;
      }
    }
    return null;
  }

  /** 도구 몸체의 실행·바깥 동작·바깥 입력(D-115 와 같은 속성). */
  private static void guards(JsFile f, Func fn, Map<String, String> a) {
    for (Call c : fn.body().calls()) {
      String last = c.target().substring(c.target().lastIndexOf('.') + 1);
      String at = c.target() + "@" + f.path() + ":" + c.line();
      if (EXEC.contains(last) && !c.target().startsWith("this.")) {
        a.putIfAbsent("agent.tool.exec", at);
      } else if (EFFECT.contains(last)) {
        a.putIfAbsent("agent.tool.effect", at);
      } else if (INPUT.matcher(c.target()).matches() && !c.target().endsWith("JSON.load")) {
        a.putIfAbsent("agent.tool.input", at);
      }
    }
    for (Http h : fn.body().https()) {
      String at = h.via() + "@" + f.path() + ":" + h.line();
      if (h.verb() == null || h.verb().equals("GET")) {
        a.putIfAbsent("agent.tool.input", at);
      } else {
        a.putIfAbsent("agent.tool.effect", h.verb() + " " + at);
      }
    }
  }

  private void mcps(JsFile f) {
    for (JsAgentScan.Mcp m : f.agents().mcps()) {
      String id = "mcp:" + f.path() + ":" + m.line() + "#" + m.name();
      l.node(
          new CodeNode(
              id,
              NodeKind.CONTAINER,
              JsLinker.LANGUAGE,
              "MCP " + m.name(),
              f.path() + ":" + m.line(),
              m.attrs()));
      mcpByFile.computeIfAbsent(f.path(), k -> new ArrayList<>()).add(id);
    }
  }

  private void secrets(JsFile f) {
    List<String> s = new ArrayList<>();
    f.funcs()
        .forEach(
            fn ->
                fn.body()
                    .secrets()
                    .forEach(x -> s.add(x.line() + ":" + x.masked() + " " + x.name())));
    f.module0().secrets().forEach(x -> s.add(x.line() + ":" + x.masked() + " " + x.name()));
    if (!s.isEmpty()) {
      l.attrs(JsLinker.fileId(f), Map.of("secret.found", String.join("; ", s)));
    }
  }

  // ── 에이전트 ──

  private static String name(String var, String kind, int line) {
    return var != null ? var : kind + "@" + line;
  }

  private static String graphName(Graph g) {
    String c = g.attrs().get("compiled");
    return c != null ? c : g.var() != null ? g.var() : "graph@" + g.line();
  }

  private void graph(JsFile f, Graph g) {
    String id = agentId(f, graphName(g));
    Map<String, String> a = new TreeMap<>();
    a.put("entry.type", "agent");
    a.put("agent.kind", "langgraph");
    a.put("agent.nodes", String.join(",", g.nodes().keySet()));
    if (!g.edges().isEmpty()) {
      a.put("agent.edges", String.join(";", g.edges()));
    }
    put(a, "agent.checkpointer", g.attrs().get("agent.checkpointer"));
    put(a, "agent.store", g.attrs().get("agent.store"));
    Map<String, String> marks = new TreeMap<>(g.marks());
    Map<String, ToolRef> tools = new LinkedHashMap<>();
    Set<String> models = new LinkedHashSet<>();
    String loc = f.path() + ":" + g.line();
    g.toolNodes().values().forEach(items -> items.forEach(i -> tool(f, i, tools)));
    g.nodes()
        .forEach(
            (node, fn) -> {
              String target = funcId(f, fn);
              if (target != null) {
                l.edge(id, target, EdgeKind.ROUTES_TO, Map.of("agent.node", node, "location", loc));
                nodeFunc(target, tools, models, marks);
              }
            });
    g.routers()
        .forEach(
            (fn, src) -> {
              String target = funcId(f, fn);
              if (target != null) {
                l.edge(
                    id, target, EdgeKind.ROUTES_TO, Map.of("agent.router", src, "location", loc));
              }
            });
    fileMarks(f, marks, true);
    String display = g.attrs().getOrDefault("name", graphName(g));
    finish(id, display, loc, a, new Parts(marks, tools, models));
  }

  /** 노드 함수: 그 안의 {@code bindTools([...])} 도구·쓰는 모델. */
  private void nodeFunc(
      String funcId, Map<String, ToolRef> tools, Set<String> models, Map<String, String> marks) {
    for (JsFile f : mods.files().values()) {
      for (Func fn : f.funcs()) {
        if (!JsLinker.funcId(f, fn).equals(funcId)) {
          continue;
        }
        f.agents()
            .binds()
            .forEach(
                (line, items) -> {
                  if (line >= fn.line() && line <= fn.line() + fn.lines()) {
                    items.forEach(i -> tool(f, i, tools));
                  }
                });
        for (Call c : fn.body().calls()) {
          String m = find(llmVars, f, receiver(c.target()));
          if (m != null) {
            models.add(m);
          }
          String g = JsAgentScan.MARKS.get(c.target().substring(c.target().lastIndexOf('.') + 1));
          if (g != null && !g.equals("structured") && !g.equals("messages")) {
            marks.putIfAbsent(g, c.target() + "@" + f.path() + ":" + c.line());
          }
        }
        return;
      }
    }
  }

  private static String receiver(String target) {
    int dot = target.lastIndexOf('.');
    return dot < 0 ? null : target.substring(0, dot);
  }

  /** 도구 목록 항목 하나 → 도구들(목록 변수는 펼친다). */
  private void tool(JsFile f, String item, Map<String, ToolRef> out) {
    tool(f, item, out, 0);
  }

  private void tool(JsFile f, String item, Map<String, ToolRef> out, int depth) {
    if (depth > 4 || item == null || item.isEmpty()) {
      return;
    }
    if (item.startsWith("new:") || item.startsWith("call:")) {
      String c = item.substring(item.indexOf(':') + 1);
      out.putIfAbsent(c, new ToolRef(c, ""));
      return;
    }
    String name = item.startsWith("...") ? item.substring(3) : item;
    String[] w = where(f, name);
    ToolRef t = toolVars.get(w[0] + "#" + w[1]);
    if (t != null) {
      out.putIfAbsent(t.name(), t);
    } else if (!expand(file(w[0]), w[1], out, depth)) {
      String fn = funcId(f, name);
      out.putIfAbsent(name, new ToolRef(name, fn == null ? "" : fn));
    }
  }

  /** MCP 도구 변수·목록 변수면 펼친다. */
  private boolean expand(JsFile owner, String var, Map<String, ToolRef> out, int depth) {
    if (owner == null) {
      return false;
    }
    if (owner.agents().mcpTools().contains(var)) {
      out.putIfAbsent("get_tools", new ToolRef("get_tools", ""));
      return true;
    }
    List<String> list = owner.agents().lists().get(var);
    if (list == null) {
      return false;
    }
    list.forEach(i -> tool(owner, i, out, depth + 1));
    return true;
  }

  private void prebuilt(JsFile f, Prebuilt p) {
    String var = name(p.var(), p.kind(), p.line());
    String id = agentId(f, var);
    String loc = f.path() + ":" + p.line();
    Map<String, String> a = new TreeMap<>();
    a.put("entry.type", "agent");
    a.put("agent.kind", p.kind());
    a.put("agent.looping", "true");
    a.put("agent.messages", "prebuilt");
    p.attrs()
        .forEach(
            (k, v) -> {
              if (k.startsWith("agent.") && !k.equals("agent.prompt")) {
                a.put(k, v);
              }
            });
    Map<String, ToolRef> tools = new LinkedHashMap<>();
    if (p.tools() != null) {
      for (String i : p.tools().split(",")) {
        tool(f, i, tools);
      }
    }
    Set<String> models = new LinkedHashSet<>();
    String m = model(f, p, loc);
    if (m != null) {
      models.add(m);
    }
    String pid = promptId(f, p.attrs().get("agent.prompt"));
    if (pid != null) {
      a.put("agent.prompt", pid);
      l.edge(id, pid, EdgeKind.DEPENDS_ON, Map.of("prompt.use", "agent"));
    }
    List<String> subs = new ArrayList<>();
    for (String s : p.agents()) {
      String sid = find(agentVars, f, s);
      if (sid != null) {
        subs.add(sid);
      }
    }
    put(a, "agent.subagents", String.join(",", subs));
    Map<String, String> marks = new TreeMap<>(p.marks());
    fileMarks(f, marks, false);
    finish(id, p.attrs().getOrDefault("name", var), loc, a, new Parts(marks, tools, models));
  }

  private String promptId(JsFile f, String prompt) {
    if (prompt == null) {
      return null;
    }
    return prompt.startsWith("line:")
        ? "prompt:" + f.path() + ":" + prompt.substring(5)
        : find(promptVars, f, prompt);
  }

  /** 프리빌트 모델 인자: 이름·{@code "openai:gpt-4o"}·안에서 만든 모델. */
  private String model(JsFile f, Prebuilt p, String loc) {
    if (p.model() == null) {
      return null;
    }
    if (p.model().startsWith("line:")) {
      return "llm:" + f.path() + ":" + p.model().substring(5);
    }
    if (p.model().startsWith("str:")) {
      String id = "llm:" + loc;
      Map<String, String> a = new TreeMap<>();
      a.put("llm.class", "(문자열)");
      String mv = p.model().substring(4);
      int colon = mv.indexOf(':');
      if (colon > 0) {
        a.put("llm.provider", mv.substring(0, colon));
        mv = mv.substring(colon + 1);
      }
      a.put("llm.model", mv);
      a.put("llm.scope", "module");
      l.node(new CodeNode(id, NodeKind.CONTAINER, JsLinker.LANGUAGE, "(문자열) " + mv, loc, a));
      return id;
    }
    return find(llmVars, f, p.model());
  }

  /** 파일 전체 표식(설정이 같은 파일에 있을 때). */
  private static void fileMarks(JsFile f, Map<String, String> marks, boolean graph) {
    f.agents()
        .marks()
        .forEach(
            (word, line) -> {
              String g = JsAgentScan.MARKS.get(word);
              if (g.equals("messages")) {
                if (graph) {
                  marks.putIfAbsent("messages", word);
                }
              } else if (!g.equals("structured")) {
                marks.putIfAbsent(g, word + "@" + f.path() + ":" + line);
              }
            });
  }

  /** 에이전트 하나에 모은 표식·도구·모델. */
  private record Parts(Map<String, String> marks, Map<String, ToolRef> tools, Set<String> models) {}

  private void finish(String id, String name, String loc, Map<String, String> a, Parts parts) {
    Map<String, String> marks = parts.marks();
    Map<String, ToolRef> tools = parts.tools();
    Set<String> models = parts.models();
    for (String g : List.of("limit", "trim", "hitl", "retry", "guard")) {
      put(a, "agent." + g, marks.get(g));
    }
    if (marks.containsKey("messages") && !a.containsKey("agent.messages")) {
      a.put("agent.messages", marks.get("messages"));
    }
    if (tools.remove("get_tools") != null) {
      tools.put("(MCP 서버 도구 전체)", new ToolRef("(MCP 서버 도구 전체)", ""));
      a.put("agent.mcp.all", "true");
      List<String> all = new ArrayList<>();
      mcpByFile.values().forEach(all::addAll);
      if (!all.isEmpty()) {
        a.put("agent.mcp", String.join(",", all));
        all.forEach(m -> l.edge(id, m, EdgeKind.DEPENDS_ON, Map.of("mcp.use", "agent")));
      }
    }
    put(a, "agent.tools", String.join(",", tools.keySet()));
    put(a, "agent.models", String.join(",", models));
    l.node(new CodeNode(id, NodeKind.ENTRYPOINT, JsLinker.LANGUAGE, name, loc, a));
    tools
        .values()
        .forEach(
            t -> {
              if (!t.nodeId().isEmpty()) {
                l.edge(
                    id,
                    t.nodeId(),
                    EdgeKind.ROUTES_TO,
                    Map.of("agent.tool", t.name(), "location", loc));
              }
            });
    models.forEach(m -> l.edge(id, m, EdgeKind.DEPENDS_ON, Map.of("llm.use", "agent")));
  }

  private static void put(Map<String, String> a, String k, String v) {
    if (v != null && !v.isEmpty()) {
      a.put(k, v);
    }
  }

  // ── 함수 안 쓰임 ──

  /** 모델을 부르는 함수: 쓰는 모델(DEPENDS_ON)·반복 안 호출·응답 문자열 파싱·바깥 내용 읽기. */
  private void uses(JsFile f, Func fn) {
    String id = JsLinker.funcId(f, fn);
    Map<String, String> a = new TreeMap<>();
    boolean invokes = false;
    String parse = null;
    for (Call c : fn.body().calls()) {
      invokes |= use(f, id, c, a);
      if (c.target().equals("JSON.parse") && parse == null) {
        parse = "JSON.parse@" + f.path() + ":" + c.line();
      }
    }
    if (invokes && parse != null && !structured(f)) {
      a.put("agent.parse", parse);
    }
    if (invokes && !guarded(f)) {
      Map<String, String> g = new TreeMap<>();
      guards(f, fn, g);
      put(a, "agent.untrusted", g.get("agent.tool.input"));
    }
    if (!a.isEmpty()) {
      l.attrs(id, a);
    }
  }

  /** 호출 하나: 모델 쓰임 이음·반복 안 호출 표시. 모델·체인 호출이면 참. */
  private boolean use(JsFile f, String id, Call c, Map<String, String> a) {
    String recv = receiver(c.target());
    String last = c.target().substring(c.target().lastIndexOf('.') + 1);
    String llm = recv == null ? null : find(llmVars, f, recv);
    if (llm != null) {
      l.edge(id, llm, EdgeKind.DEPENDS_ON, Map.of("llm.use", last));
    }
    boolean call =
        INVOKE.contains(last) && recv != null && (llm != null || RUNNABLE.matcher(recv).matches());
    if (call && c.loop() != null) {
      a.putIfAbsent(
          llm != null ? "agent.loop.llm" : "agent.loop.invoke",
          f.path() + ":" + c.line() + " (반복 " + c.loop() + ")");
    }
    return call;
  }

  private static boolean guarded(JsFile f) {
    return f.agents().marks().keySet().stream()
        .anyMatch(w -> "guard".equals(JsAgentScan.MARKS.get(w)));
  }

  private static boolean structured(JsFile f) {
    return f.agents().marks().keySet().stream()
        .anyMatch(w -> "structured".equals(JsAgentScan.MARKS.get(w)));
  }
}
