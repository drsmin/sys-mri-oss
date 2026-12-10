package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModel.Import;
import io.github.drsmin.sysmri.lang.python.PyModules.FuncSym;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * LangChain·LangGraph 에이전트 구조 추출(D-108). 새 노드 종류 없이 속성으로 싣는다:
 *
 * <ul>
 *   <li>에이전트 = ENTRYPOINT {@code agent:<모듈>.<이름>}({@code entry.type=agent}) — {@code StateGraph}
 *       빌더(노드·엣지·조건 엣지·{@code Command} 이동·{@code compile})와 프리빌트({@code create_react_agent}·{@code
 *       create_agent}·{@code AgentExecutor} 등). 노드 함수·라우터·도구 함수로 ROUTES_TO.
 *   <li>도구 = 그 함수(클래스) 노드에 {@code agent.tool*} 속성 — {@code @tool}·도구 목록·{@code ToolNode}·{@code
 *       bind_tools}.
 *   <li>모델 = CONTAINER {@code llm:<경로>:<줄>}(클래스·모델명·temperature·timeout·재시도·키), 쓰는 함수에서 DEPENDS_ON.
 *   <li>프롬프트 = CONTAINER {@code prompt:<경로>:<줄>}(길이·자리 표시자·본문 앞부분).
 * </ul>
 *
 * 판정(튜닝 소견)은 core 가 이 속성으로 한다. 여기서는 원문에 있는 것만 적는다.
 */
final class PyAgents extends PyAgentTeams {

  static final String MCP_ALL = "(MCP 서버 도구 전체)";

  /** MCP 서버 연결(D-115). */
  final PyMcp mcp = new PyMcp();

  /** RAG 파이프라인 부품(D-118). */
  final PyRag rag = new PyRag();

  PyAgents(PyModules mods) {
    super(mods);
  }

  /** 모두 모은다(노드 선언 전에 — 함수 노드 속성을 {@link #extra} 로 넘긴다). */
  void collect() {
    mods.files()
        .forEach(
            (m, f) -> {
              f.marks()
                  .forEach(
                      (k, line) -> {
                        if (k.equals("recursion_limit") && projectLimit == null) {
                          projectLimit = f.path() + ":" + line;
                        }
                      });
              secrets(f);
              rag.scan(m, f);
              mcp.scan(m, f.path(), moduleCalls(f));
              f.funcs()
                  .forEach(
                      fn -> mcp.scan(m, f.path(), withAssigns(fn.calls(), fn.extra().assigns())));
            });
    boolean any = mods.files().values().stream().anyMatch(this::agentic);
    List<Scope> scopes = new ArrayList<>();
    mods.files()
        .forEach(
            (m, f) -> {
              if (any && !agentic(f)) {
                prompts(new Scope(m, f, null, f.assigns(), List.of())); // 프롬프트만 모은 파일(prompts.py)
                return;
              }
              if (!any) {
                return;
              }
              scopes.add(new Scope(m, f, null, f.assigns(), moduleCalls(f)));
              f.funcs()
                  .forEach(fn -> scopes.add(new Scope(m, f, fn, fn.extra().assigns(), fn.calls())));
            });
    scopes.forEach(this::llms);
    scopes.forEach(this::prompts);
    mods.files()
        .forEach(
            (m, f) -> {
              if (agentic(f)) {
                decoratedTools(m, f);
              }
            });
    scopes.forEach(this::builders);
    scopes.forEach(this::prebuilt);
    kits(scopes);
    scopes.forEach(this::uses);
    agents.values().forEach(this::finish);
  }

  /** 모듈 수준 호출 + 대입 오른쪽 호출 하나와 그 인자 안 호출(파서는 {@code x = f(...)} 의 호출을 대입으로만 남긴다). */
  static List<Call> moduleCalls(PyFile f) {
    return withAssigns(f.calls(), f.assigns());
  }

  /** 호출들 + 대입 오른쪽 호출과 그 인자 안 호출(줄 순). */
  static List<Call> withAssigns(List<Call> calls, List<Assign> assigns) {
    List<Call> out = new ArrayList<>(calls);
    for (Assign a : assigns) {
      if (a.call() == null) {
        continue;
      }
      out.add(a.call());
      for (Arg x : a.call().args()) {
        if (!x.toks().isEmpty()) {
          out.addAll(PyCalls.calls(x.toks(), 0, x.toks().size(), a.line(), null));
        }
      }
    }
    out.sort(java.util.Comparator.comparingInt(Call::line));
    return out;
  }

  /** LangChain·LangGraph·다른 에이전트 프레임워크(D-116)를 import 한 파일인가. */
  boolean agentic(PyFile f) {
    if (PyKits.any(mods, f)) {
      return true;
    }
    for (Import i : f.imports()) {
      String mod = i.module().replaceFirst("^\\.+", "");
      if (mod.startsWith("langgraph")
          || mod.startsWith("langchain")
          || mod.startsWith("deepagents")) {
        return true;
      }
    }
    return false;
  }

  // ── 키 ──

  void secrets(PyFile f) {
    if (f.secrets().isEmpty()) {
      return;
    }
    List<String> s = new ArrayList<>();
    for (PyMarks.Secret x : f.secrets()) {
      s.add(x.line() + ":" + x.masked() + (x.name().isEmpty() ? "" : " " + x.name()));
    }
    attr("file:" + f.path(), "secret.found", String.join("; ", s));
  }

  // ── 함수 안 쓰임: 모델 호출·반복·응답 파싱·프롬프트 참조 ──

  void uses(Scope s) {
    if (s.fn() == null) {
      return;
    }
    String path = s.file().path();
    String invokeAt = null;
    String parseAt = null;
    for (Call c : s.calls()) {
      String recv = c.receiver();
      String llm = recv.isEmpty() || recv.startsWith("?") ? null : llmRef(s, recv);
      useModel(s, c, llm);
      if (invoke(s, c, llm)) {
        invokeAt = invokeAt == null ? path + ":" + c.line() : invokeAt;
      }
      if (PARSE.contains(c.target()) && parseAt == null) {
        parseAt = c.target() + "@" + path + ":" + c.line();
      }
      usePrompts(s, c);
    }
    if (invokeAt != null) {
      afterInvoke(s, parseAt);
    }
  }

  /** 모델을 부르는 함수: 응답 문자열 파싱(구조화 출력 없음)·바깥 내용 읽기(가드레일 없음, D-115). */
  private void afterInvoke(Scope s, String parseAt) {
    Map<String, Integer> marks = s.fn().extra().marks();
    if (parseAt != null && marks.keySet().stream().noneMatch(PyMarks.STRUCT::contains)) {
      attr(s.owner(), "agent.parse", parseAt);
    }
    untrusted(s, marks);
  }

  /** 모델을 부르는 함수가 바깥 내용을 읽고 가드레일 표식이 없으면(D-115). */
  private void untrusted(Scope s, Map<String, Integer> marks) {
    String input = PyGuards.input(s.calls(), s.file().path());
    if (input != null && marks.keySet().stream().noneMatch(PyMarks.GUARD::contains)) {
      attr(s.owner(), "agent.untrusted", input);
    }
  }

  private void useModel(Scope s, Call c, String llm) {
    if (llm == null) {
      return;
    }
    edges.add(new Edge(s.owner(), llm, EdgeKind.DEPENDS_ON, Map.of("llm.use", c.last())));
    if (CHAIN.contains(c.last())) {
      llmAttrs.get(llm).put("llm." + chainKey(c.last()), "true");
    }
  }

  /** 모델·체인 실행 호출이면 true(반복문 안이면 표지를 남긴다). */
  private boolean invoke(Scope s, Call c, String llm) {
    String recv = c.receiver();
    if (!INVOKE.contains(c.last())) {
      return false;
    }
    boolean known = llm != null;
    boolean likely =
        !recv.isEmpty() && (recv.startsWith("?") || RUNNABLE_NAME.matcher(recv).matches());
    if (!known && !likely) {
      return false;
    }
    if (c.loop() != null) {
      String at = s.file().path() + ":" + c.line();
      attr(
          s.owner(), known ? "agent.loop.llm" : "agent.loop.invoke", at + " (반복 " + c.loop() + ")");
    }
    return true;
  }

  private void usePrompts(Scope s, Call c) {
    for (Arg a : c.args()) {
      String d = a.dotted();
      String p = d == null ? null : promptRef(s.module(), d);
      if (p != null) {
        edges.add(new Edge(s.owner(), p, EdgeKind.DEPENDS_ON, Map.of("prompt.use", "arg")));
      }
    }
    String recv = c.receiver();
    if (!recv.isEmpty() && !recv.startsWith("?")) {
      String p = promptRef(s.module(), recv);
      if (p != null) {
        edges.add(new Edge(s.owner(), p, EdgeKind.DEPENDS_ON, Map.of("prompt.use", c.last())));
      }
    }
  }

  void finish(Agent ag) {
    for (Map.Entry<String, String> n : ag.nodes.entrySet()) {
      FuncSym f = funcOf(n.getValue());
      if (f != null) {
        nodeFunc(ag, n.getKey(), n.getValue(), f);
      } else if (n.getValue().startsWith("agent:")) {
        ag.subagents.add(n.getValue());
      }
    }
    for (String r : ag.routers.keySet()) {
      FuncSym f = funcOf(r);
      if (f != null) {
        String where = mods.files().get(f.module()).path() + ":";
        f.func()
            .extra()
            .marks()
            .forEach((k, line) -> ag.marks.putIfAbsent(group(k), k + "@" + where + line));
      }
    }
    fileMarks(ag);
    clientMarks(ag);
    mcpOf(ag);
    nodes.put(
        ag.id,
        new CodeNode(
            ag.id, NodeKind.ENTRYPOINT, PyLinker.LANGUAGE, ag.name, ag.location, agentAttrs(ag)));
    agentEdges(ag);
  }

  /** 노드 함수 하나: Command 이동·bind_tools 도구·모델·표지. */
  private void nodeFunc(Agent ag, String node, String fid, FuncSym f) {
    Func fn = f.func();
    if (fn.returns() != null && fn.returns().endsWith("Command")) {
      fn.extra().retLits().forEach(x -> ag.edges.add(node + "!>" + norm(x)));
    }
    PyFile ff = mods.files().get(f.module());
    Scope s = new Scope(f.module(), ff, fn, fn.extra().assigns(), fn.calls());
    for (Call c : fn.calls()) {
      nodeCall(ag, s, c);
    }
    ag.llms.addAll(llmOwners.getOrDefault(fid, new LinkedHashSet<>()));
    String where = ff.path() + ":";
    fn.extra().marks().forEach((k, line) -> ag.marks.putIfAbsent(group(k), k + "@" + where + line));
  }

  private void nodeCall(Agent ag, Scope s, Call c) {
    if (c.last().equals("bind_tools")) {
      for (ToolRef t : tools(s, arg(c, 0, "tools"))) {
        ag.tools.putIfAbsent(t.name(), t);
      }
    }
    if (isModel(s.file(), c) && llmAttrs.containsKey("llm:" + s.file().path() + ":" + c.line())) {
      ag.llms.add("llm:" + s.file().path() + ":" + c.line());
    }
    String recv = c.receiver();
    String id = recv.isEmpty() || recv.startsWith("?") ? null : llmRef(s, recv);
    if (id != null) {
      ag.llms.add(id);
    }
    if (!c.target().startsWith("?")
        && mods.dotted(s.module(), c.target()) instanceof FuncSym helper) {
      ag.llms.addAll(
          llmOwners.getOrDefault(
              PyLinker.funcId(helper.module(), helper.func()), new LinkedHashSet<>()));
    }
  }

  /** 서버 도구 목록을 통째로 받은 에이전트({@code get_tools()})에 같은 모듈(없으면 프로젝트)의 MCP 서버를 잇는다(D-115). */
  private void mcpOf(Agent ag) {
    boolean whole = false;
    for (String k : MCP_TOOLS) {
      whole |= ag.tools.remove(k) != null;
    }
    if (!whole) {
      return;
    }
    ag.tools.put(MCP_ALL, new ToolRef(MCP_ALL, ""));
    ag.attrs.put("agent.mcp.all", "true");
    java.util.Set<String> ids = mcp.byModule.getOrDefault(ag.module, new LinkedHashSet<>());
    if (ids.isEmpty()) {
      ids = new LinkedHashSet<>(mcp.servers.keySet()); // 다른 파일에서 만든 클라이언트 — 프로젝트 전체
    }
    if (!ids.isEmpty()) {
      ag.attrs.put("agent.mcp", String.join(",", ids));
    }
  }

  /**
   * 모델 객체가 안 보이는 그래프(모델을 주입받아 직접 만든 HTTP 클라이언트로 부르는 꼴, D-126): 프로젝트에서 OpenAI 호환 요청 본문을 만드는 파일과
   * 프롬프트를 만드는 파일의 구조화 출력·가드레일·재시도 표지를 이 에이전트 것으로 본다. 어느 파일인지 {@code agent.client} 에 남긴다.
   */
  private void clientMarks(Agent ag) {
    if (!ag.llms.isEmpty() || ag.kind.contains(".")) {
      return;
    }
    java.util.Set<String> promptFiles = new java.util.HashSet<>();
    nodes.keySet().stream()
        .filter(id -> id.startsWith("prompt:"))
        .forEach(id -> promptFiles.add(id.substring(7, id.lastIndexOf(':'))));
    List<String> clients = new ArrayList<>();
    Map<String, String> found = new TreeMap<>();
    mods.files().values().stream()
        .sorted(java.util.Comparator.comparing(PyFile::path))
        .forEach(
            f -> {
              Integer at = f.marks().get(PyMarks.PAYLOAD);
              if (at == null && !promptFiles.contains(f.path())) {
                return;
              }
              if (at != null) {
                clients.add(f.path() + ":" + at);
              }
              f.marks()
                  .forEach(
                      (k, line) -> {
                        String g = group(k);
                        if (g.equals("structured") || g.equals("guard") || g.equals("retry")) {
                          found.putIfAbsent(g, k + "@" + f.path() + ":" + line);
                        }
                      });
            });
    if (clients.isEmpty()) {
      return;
    }
    found.forEach(ag.marks::putIfAbsent);
    ag.attrs.put("agent.client", String.join(",", clients));
  }

  /** 에이전트를 정의한 파일 전체 표지(설정·invoke 가 같은 파일에 있을 때)와 프로젝트 recursion_limit. */
  private void fileMarks(Agent ag) {
    PyFile file = mods.files().get(ag.module);
    if (file != null) {
      file.marks()
          .forEach(
              (k, line) -> {
                String g = group(k);
                boolean kitLimit =
                    ag.kind.contains(".") && g.equals("limit") && !k.endsWith("Termination");
                if (!g.equals("iteration") && !g.equals("structured") && !kitLimit) {
                  ag.marks.putIfAbsent(g, k + "@" + file.path() + ":" + line);
                }
              });
    }
    if (!ag.marks.containsKey("limit") && ag.fallbackLimit != null) {
      ag.marks.put("limit", ag.fallbackLimit); // 프레임워크 기본 상한(D-116)
    }
    if (!ag.marks.containsKey("limit") && projectLimit != null && !ag.kind.contains(".")) {
      ag.marks.put("limit", "recursion_limit@" + projectLimit);
    }
  }

  private static Map<String, String> agentAttrs(Agent ag) {
    Map<String, String> a = new TreeMap<>(ag.attrs);
    a.put("entry.type", "agent");
    a.put("agent.kind", ag.kind);
    if (ag.looping) {
      a.put("agent.looping", "true");
    }
    PyKits.howto(ag.kind).forEach((rule, h) -> a.put("agent.howto." + rule, h));
    joined(a, "agent.nodes", ",", ag.nodes.keySet());
    joined(a, "agent.edges", ";", ag.edges);
    joined(a, "agent.tools", ",", ag.tools.keySet());
    joined(a, "agent.models", ",", ag.llms);
    joined(a, "agent.subagents", ",", ag.subagents);
    for (String g : List.of("limit", "trim", "hitl", "retry", "iteration", "structured", "guard")) {
      String v = ag.marks.get(g);
      if (v != null) {
        a.put("agent." + g, v);
      }
    }
    return a;
  }

  private static void joined(
      Map<String, String> a, String key, String sep, java.util.Collection<String> vs) {
    if (!vs.isEmpty()) {
      a.put(key, String.join(sep, vs));
    }
  }

  private void agentEdges(Agent ag) {
    ag.nodes.forEach(
        (name, target) -> {
          if (!target.isEmpty() && !target.equals("tools")) {
            edges.add(
                new Edge(
                    ag.id,
                    target,
                    EdgeKind.ROUTES_TO,
                    Map.of("agent.node", name, "location", ag.location)));
          }
        });
    ag.routers.forEach(
        (id, src) ->
            edges.add(
                new Edge(
                    ag.id,
                    id,
                    EdgeKind.ROUTES_TO,
                    Map.of("agent.router", src, "location", ag.location))));
    ag.tools
        .values()
        .forEach(
            t -> {
              if (!t.nodeId().isEmpty()) {
                edges.add(
                    new Edge(
                        ag.id,
                        t.nodeId(),
                        EdgeKind.ROUTES_TO,
                        Map.of("agent.tool", t.name(), "location", ag.location)));
              }
            });
    ag.llms.forEach(
        id -> edges.add(new Edge(ag.id, id, EdgeKind.DEPENDS_ON, Map.of("llm.use", "agent"))));
    for (String id : split(ag.attrs.getOrDefault("agent.mcp", ""))) {
      edges.add(new Edge(ag.id, id, EdgeKind.DEPENDS_ON, Map.of("mcp.use", "agent")));
    }
    if (ag.attrs.containsKey("agent.prompt")) {
      edges.add(
          new Edge(
              ag.id,
              ag.attrs.get("agent.prompt"),
              EdgeKind.DEPENDS_ON,
              Map.of("prompt.use", "agent")));
    }
  }

  /** 모은 노드·엣지를 낸다(함수 노드 선언 뒤). */
  void emit(PyLinker out) {
    llmAttrs.forEach(
        (id, a) -> {
          String at = id.substring("llm:".length());
          String model = a.getOrDefault("llm.model", "");
          String name = a.get("llm.class") + (model.isEmpty() ? "" : " " + model);
          out.node(new CodeNode(id, NodeKind.CONTAINER, PyLinker.LANGUAGE, name, at, a));
        });
    nodes.values().forEach(out::node);
    mcp.nodes().forEach(out::node);
    rag.emit(out);
    for (Edge e : edges) {
      if (!e.from().equals(e.to())) {
        out.edge(e.from(), e.to(), e.kind(), e.attrs());
      }
    }
  }

  private static List<String> split(String s) {
    return s.isEmpty() ? List.of() : List.of(s.split(","));
  }

  /** 시험용: 모은 에이전트 id. */
  Set<String> agentIds() {
    return agents.keySet();
  }
}
