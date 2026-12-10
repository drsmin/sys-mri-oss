package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 파일 하나의 LangChain.js·LangGraph.js 에이전트 선언(D-116). 원문에 적힌 것만 모은다: 채팅 모델 {@code new
 * ChatOpenAI({…})}· {@code initChatModel('openai:gpt-4o')}, 도구 {@code tool(fn, {name, description,
 * schema})}·{@code new DynamicStructuredTool({…})}, 그래프 {@code new
 * StateGraph(S).addNode().addEdge().addConditionalEdges().compile()}, 프리빌트 {@code
 * createReactAgent({llm, tools})}·{@code createAgent({model, tools, middleware})}, 노드 함수의 {@code
 * bindTools([...])}, 도구 목록 배열, MCP {@code new MultiServerMCPClient({mcpServers})}. 이름 풀기·판정 속성은
 * {@link JsAgents} 가 한다.
 */
final class JsAgentScan {

  /** 모델 하나. {@code attrs} 는 {@code llm.*}. */
  record Llm(String var, String cls, int line, Map<String, String> attrs) {}

  /** 도구 하나. {@code fn} 은 첫 인자가 이름이면 그 함수 이름. */
  record Tool(
      String var, String name, String desc, int line, int params, int paramsDoc, String fn) {}

  /** 그래프 하나. 노드 값은 함수 이름·{@code tools:[…]}·빈 값. */
  record Graph(
      String var,
      int line,
      Map<String, String> nodes,
      List<String> edges,
      Map<String, String> routers,
      Map<String, String> attrs,
      Map<String, String> marks,
      Map<String, List<String>> toolNodes) {}

  /** 프리빌트 에이전트 하나. */
  record Prebuilt(
      String var,
      String kind,
      int line,
      String model,
      String tools,
      Map<String, String> attrs,
      Map<String, String> marks,
      List<String> agents) {}

  /** 프롬프트 리터럴. */
  record Prompt(String name, int line, String text, String role) {}

  /** MCP 서버 연결. */
  record Mcp(String name, int line, Map<String, String> attrs) {}

  /** 파일 하나에서 모은 것. {@code lists} 는 배열 변수 → 항목(이름·{@code new:클래스}·{@code ...이름}). */
  record Decls(
      List<Llm> llms,
      List<Tool> tools,
      List<Graph> graphs,
      List<Prebuilt> prebuilts,
      Map<Integer, List<String>> binds,
      Map<String, List<String>> lists,
      Map<String, Integer> marks,
      List<Prompt> prompts,
      List<Mcp> mcps,
      Set<String> mcpTools) {
    static final Decls EMPTY =
        new Decls(
            List.of(), List.of(), List.of(), List.of(), Map.of(), Map.of(), Map.of(), List.of(),
            List.of(), Set.of());

    boolean any() {
      return !llms.isEmpty() || !tools.isEmpty() || !graphs.isEmpty() || !prebuilts.isEmpty();
    }
  }

  /** 값이 식이라 모르는 문자열. */
  static final String EXPR = "\u0000식";

  static final Set<String> PREBUILT =
      Set.of(
          "createReactAgent", "createAgent", "createSupervisor", "createSwarm", "createDeepAgent");

  /** 표식 낱말(파이썬 PyMarks 와 같은 뜻, JS 이름). */
  static final Map<String, String> MARKS =
      Map.ofEntries(
          Map.entry("recursionLimit", "limit"),
          Map.entry("modelCallLimitMiddleware", "limit"),
          Map.entry("toolCallLimitMiddleware", "limit"),
          Map.entry("trimMessages", "trim"),
          Map.entry("RemoveMessage", "trim"),
          Map.entry("REMOVE_ALL_MESSAGES", "trim"),
          Map.entry("summarizationMiddleware", "trim"),
          Map.entry("preModelHook", "trim"),
          Map.entry("filterMessages", "trim"),
          Map.entry("interrupt", "hitl"),
          Map.entry("interruptBefore", "hitl"),
          Map.entry("interruptAfter", "hitl"),
          Map.entry("humanInTheLoopMiddleware", "hitl"),
          Map.entry("withStructuredOutput", "structured"),
          Map.entry("responseFormat", "structured"),
          Map.entry("StructuredOutputParser", "structured"),
          Map.entry("JsonOutputParser", "structured"),
          Map.entry("withRetry", "retry"),
          Map.entry("withFallbacks", "retry"),
          Map.entry("retryPolicy", "retry"),
          Map.entry("piiMiddleware", "guard"),
          Map.entry("piiRedactionMiddleware", "guard"),
          Map.entry("OpenAIModerationChain", "guard"),
          Map.entry("moderation", "guard"),
          Map.entry("guardrails", "guard"),
          Map.entry("sanitize", "guard"),
          Map.entry("MessagesAnnotation", "messages"),
          Map.entry("messagesStateReducer", "messages"),
          Map.entry("MessagesZodState", "messages"));

  private final JsToks t;
  private final List<Import> imports;
  private final List<Llm> llms = new ArrayList<>();
  private final List<Tool> tools = new ArrayList<>();
  private final List<Graph> graphs = new ArrayList<>();
  private final List<Prebuilt> prebuilts = new ArrayList<>();
  private final Map<Integer, List<String>> binds = new TreeMap<>();
  private final Map<String, List<String>> lists = new HashMap<>();
  private final Map<String, Integer> marks = new TreeMap<>();
  private final List<Prompt> prompts = new ArrayList<>();
  private final List<Mcp> mcps = new ArrayList<>();
  private final java.util.Set<String> mcpTools = new java.util.HashSet<>();

  private final JsAgentGraphs graphScan;

  JsAgentScan(JsToks t, List<Import> imports) {
    this.t = t;
    this.imports = imports;
    this.graphScan = new JsAgentGraphs(t, this);
  }

  /** LangChain·LangGraph 를 가져온 파일인가. */
  static boolean agentic(List<Import> imports) {
    for (Import im : imports) {
      String s = im.source();
      if (s.startsWith("@langchain/") || s.equals("langchain") || s.startsWith("langchain/")) {
        return true;
      }
    }
    return false;
  }

  Decls scan() {
    boolean agentic = agentic(imports);
    for (int k = 0; k < t.size(); k++) {
      if (agentic) {
        at(k);
      } else if ((t.is(k, "const") || t.is(k, "let")) && t.at(k + 1) != null && t.is(k + 2, "=")) {
        constPrompt(k + 1); // 프롬프트만 모은 파일(prompts.ts)
      }
    }
    if (!agentic && prompts.isEmpty()) {
      return Decls.EMPTY;
    }
    return new Decls(
        llms, tools, graphs, prebuilts, binds, lists, marks, prompts, mcps, Set.copyOf(mcpTools));
  }

  private void at(int k) {
    JsToken x = t.at(k);
    declared(k, x);
    if (x.is("[") && t.is(k - 1, "=")) {
      list(k);
      return;
    }
    if (x.kind() != Kind.IDENT || !t.is(k + 1, "(") && !t.is(k + 1, "<")) {
      return;
    }
    int open = t.skipAngles(k + 1);
    if (t.is(open, "(")) {
      call(k, x.text(), open);
    }
  }

  /** 표식 낱말·{@code const x = …} 프롬프트 상수. */
  private void declared(int k, JsToken x) {
    if (x.kind() == Kind.IDENT && MARKS.containsKey(x.text())) {
      marks.putIfAbsent(x.text(), x.line());
    }
    if ((x.is("const") || x.is("let")) && t.at(k + 1) != null && t.is(k + 2, "=")) {
      constPrompt(k + 1);
    }
  }

  /** {@code name(…)}·{@code new name(…)} 하나. */
  private void call(int k, String name, int open) {
    boolean isNew = t.is(k - 1, "new");
    boolean member = t.is(k - 1, ".");
    if (PROMPT_CALLS.contains(name) || isNew && name.equals("SystemMessage")) {
      messages(open);
    }
    if (isNew) {
      created(k, name, open);
    } else if (name.equals("initChatModel")) {
      llm(k, name, open);
    } else if (name.equals("tool") && imported("tool")) {
      tool(k, open);
    } else if (PREBUILT.contains(name)) {
      prebuilt(k, name, open);
    } else if (member) {
      member(k, name, open);
    }
  }

  private static final Set<String> PROMPT_CALLS = Set.of("fromMessages", "fromTemplate");

  /** {@code x.bindTools([...])}·{@code const tools = await client.getTools()}. */
  private void member(int k, String name, int open) {
    if (name.equals("bindTools")) {
      binds.put(t.at(k).line(), items(open + 1));
    } else if (name.equals("getTools")) {
      String v = assigned(k - 2);
      if (v != null) {
        mcpTools.add(v);
      }
    }
  }

  private void created(int k, String name, int open) {
    if (name.startsWith("Chat")
        || name.equals("AzureChatOpenAI")
        || name.equals("ChatBedrockConverse")) {
      llm(k, name, open);
    } else if (name.equals("DynamicStructuredTool") || name.equals("DynamicTool")) {
      objectTool(k, open);
    } else if (name.equals("StateGraph")) {
      graphs.add(graphScan.graph(k, open));
    } else if (name.equals("MultiServerMCPClient")) {
      mcp(open);
    }
  }

  // ── 공용 ──

  private boolean imported(String local) {
    for (Import im : imports) {
      if (local.equals(im.local())
          && (im.source().startsWith("@langchain/") || im.source().startsWith("langchain"))) {
        return true;
      }
    }
    return false;
  }

  /** {@code const x = [await] [new] f(…)} 의 x(없으면 null). */
  String assigned(int k) {
    int p = k - 1;
    if (t.is(p, "new")) {
      p--;
    }
    if (t.is(p, "await")) {
      p--;
    }
    if (!t.is(p, "=")) {
      return null;
    }
    String declared = declaredBefore(p);
    if (declared != null) {
      return declared.isEmpty() ? null : declared;
    }
    JsToken n = t.at(p - 1);
    return n != null && n.ident() && !t.is(p - 2, ".") ? n.text() : null;
  }

  /** {@code =} 앞 {@code const x: T} 의 x(선언 낱말이 이름 아닌 것 앞이면 빈 값, 선언이 아니면 null). */
  private String declaredBefore(int eq) {
    for (int q = eq - 1; q >= Math.max(0, eq - 12); q--) {
      if (t.is(q, "const") || t.is(q, "let") || t.is(q, "var")) {
        JsToken n = t.at(q + 1);
        return n != null && n.ident() ? n.text() : "";
      }
      if (t.is(q, ";") || t.is(q, "{") || t.is(q, "}")) {
        return null;
      }
    }
    return null;
  }

  /** 객체 리터럴 {@code {a: v, b}} → 키 → [시작, 끝). */
  Map<String, int[]> object(int open) {
    Map<String, int[]> out = new LinkedHashMap<>();
    if (!t.is(open, "{")) {
      return out;
    }
    for (int[] r : t.split(open, t.close(open))) {
      JsToken key = t.at(r[0]);
      if (key == null) {
        continue;
      }
      if (r[1] - r[0] == 1 && key.ident()) {
        out.put(key.text(), r); // 줄임 {llm, tools}
      } else if ((key.ident() || key.kind() == Kind.STRING) && t.is(r[0] + 1, ":")) {
        out.put(key.text(), new int[] {r[0] + 2, r[1]});
      }
    }
    return out;
  }

  /** 값 범위의 문자열(이어 붙인 것 포함), 아니면 null. */
  String str(int[] r) {
    if (r == null) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    for (int k = r[0]; k < r[1]; k++) {
      JsToken x = t.at(k);
      if (x.literal()) {
        sb.append(x.text());
      } else if (!x.is("+")) {
        return null;
      }
    }
    return sb.length() == 0 ? null : sb.toString();
  }

  /** 값 범위 원문(짧게). */
  String text(int[] r) {
    if (r == null) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    for (int k = r[0]; k < r[1] && sb.length() < 160; k++) {
      if (k > r[0] && t.at(k).ident() && t.at(k - 1).ident()) {
        sb.append(' ');
      }
      sb.append(t.at(k).text());
    }
    return sb.toString();
  }

  /** 값이 이름 하나({@code a}·{@code a.b})면 그 이름. */
  String ident(int[] r) {
    if (r == null || r[1] <= r[0] || !t.at(r[0]).ident()) {
      return null;
    }
    StringBuilder sb = new StringBuilder(t.at(r[0]).text());
    for (int k = r[0] + 1; k < r[1]; k += 2) {
      if (!t.is(k, ".") || t.at(k + 1) == null || !t.at(k + 1).ident()) {
        return null;
      }
      sb.append('.').append(t.at(k + 1).text());
    }
    return sb.toString();
  }

  /** 배열 {@code [a, new B(), ...c]} 의 항목. {@code at} 은 여는 괄호. 배열이 아니면 이름 하나. */
  List<String> items(int at) {
    List<String> out = new ArrayList<>();
    if (!t.is(at, "[")) {
      String one = ident(new int[] {at, at + 1});
      if (one != null) {
        out.add(one);
      }
      return out;
    }
    for (int[] r : t.split(at, t.close(at))) {
      JsToken x = t.at(r[0]);
      if (x.is("...") && t.at(r[0] + 1) != null) {
        out.add("..." + t.at(r[0] + 1).text());
      } else if (x.is("new") && t.at(r[0] + 1) != null) {
        out.add("new:" + t.at(r[0] + 1).text());
      } else if (ident(r) != null) {
        out.add(ident(r));
      } else if (x.ident() && t.is(r[0] + 1, "(")) {
        out.add("call:" + x.text());
      }
    }
    return out;
  }

  private void list(int open) {
    String v = assigned(open);
    if (v != null) {
      lists.put(v, items(open));
    }
  }

  // ── 프롬프트 ──

  private static final java.util.regex.Pattern PROMPT_NAME =
      java.util.regex.Pattern.compile(
          "(?i).*(prompt|instruction|system_?message|persona|template).*");

  /** {@code const SYSTEM_PROMPT = `...`}: 이름이 프롬프트 같거나 아주 긴 문자열 상수. */
  private void constPrompt(int name) {
    int end = t.stmtEnd(name + 2, t.size());
    String s = str(new int[] {name + 2, end});
    if (s == null) {
      return;
    }
    String n = t.at(name).text();
    if (PROMPT_NAME.matcher(n).matches() && s.length() >= 20 || s.length() >= 400) {
      prompts.add(new Prompt(n, t.at(name).line(), s, "constant"));
    }
  }

  /** {@code fromMessages([["system", "..."], ...])}·{@code new SystemMessage("...")}. */
  private void messages(int open) {
    int close = t.close(open);
    String role = null;
    for (int k = open + 1; k < close; k++) {
      JsToken x = t.at(k);
      if (!x.literal()) {
        continue;
      }
      if (role == null
          && List.of("system", "human", "user", "ai", "assistant").contains(x.text())) {
        role = x.text();
      } else if (x.text().length() >= 20) {
        prompts.add(
            new Prompt("prompt@" + x.line(), x.line(), x.text(), role == null ? "system" : role));
        role = null;
      }
    }
  }

  // ── 모델 ──

  private void llm(int k, String cls, int open) {
    Map<String, String> a = new TreeMap<>();
    a.put("llm.class", cls);
    List<int[]> args = t.split(open, t.close(open));
    int objAt = -1;
    for (int[] r : args) {
      if (t.is(r[0], "{")) {
        objAt = r[0];
      } else if (cls.equals("initChatModel") && str(r) != null) {
        model(a, str(r));
      }
    }
    Map<String, int[]> o = object(objAt);
    for (String key :
        List.of("model", "modelName", "deploymentName", "azureOpenAIApiDeploymentName")) {
      if (str(o.get(key)) != null) {
        model(a, str(o.get(key)));
        break;
      }
    }
    options(a, o);
    llms.add(new Llm(assigned(k), cls, t.at(k).line(), a));
  }

  /** 모델 생성 객체의 설정 값. */
  private void options(Map<String, String> a, Map<String, int[]> o) {
    put(a, "llm.provider", str(o.get("modelProvider")));
    put(a, "llm.temperature", text(o.get("temperature")));
    put(
        a,
        "llm.max_tokens",
        text(o.containsKey("maxTokens") ? o.get("maxTokens") : o.get("maxOutputTokens")));
    put(a, "llm.timeout", text(o.get("timeout")));
    put(a, "llm.max_retries", text(o.get("maxRetries")));
    for (String key : List.of("apiKey", "openAIApiKey", "anthropicApiKey")) {
      if (str(o.get(key)) != null) {
        a.put("llm.key", "literal");
      }
    }
    if (o.containsKey("configuration") || o.containsKey("baseURL") || o.containsKey("baseUrl")) {
      a.put("llm.base_url", "(식)");
    }
  }

  private static void model(Map<String, String> a, String m) {
    int colon = m.indexOf(':');
    if (colon > 0 && !m.contains("/")) {
      a.put("llm.provider", m.substring(0, colon));
      m = m.substring(colon + 1);
    }
    a.put("llm.model", m);
  }

  static void put(Map<String, String> a, String k, String v) {
    if (v != null && !v.isEmpty()) {
      a.put(k, v);
    }
  }

  // ── 도구 ──

  private void tool(int k, int open) {
    List<int[]> args = t.split(open, t.close(open));
    if (args.size() < 2) {
      return;
    }
    Map<String, int[]> o = object(args.get(1)[0]);
    String fn = ident(args.get(0));
    addTool(k, o, fn);
  }

  private void objectTool(int k, int open) {
    List<int[]> args = t.split(open, t.close(open));
    if (args.isEmpty()) {
      return;
    }
    Map<String, int[]> o = object(args.get(0)[0]);
    addTool(k, o, ident(o.get("func")));
  }

  private void addTool(int k, Map<String, int[]> o, String fn) {
    String var = assigned(k);
    String name = str(o.get("name"));
    if (name == null) {
      name = var != null ? var : "tool@" + t.at(k).line();
    }
    int[] schema = o.get("schema");
    int params = 0;
    int doc = 0;
    if (schema != null) {
      int obj = t.find(schema[0], schema[1], "(");
      int inner = obj < 0 ? -1 : obj + 1;
      if (inner > 0 && t.is(inner, "{")) {
        for (Map.Entry<String, int[]> e : object(inner).entrySet()) {
          params++;
          if (t.any(e.getValue()[0], e.getValue()[1], "describe")) {
            doc++;
          }
        }
      }
    }
    String desc = str(o.get("description"));
    if (desc == null && o.containsKey("description")) {
      desc = EXPR; // 설명을 식으로 넘김(다른 도구의 description 등) — 길이를 모른다
    }
    tools.add(new Tool(var, name, desc, t.at(k).line(), params, doc, fn));
  }

  // ── 프리빌트 ──

  private void prebuilt(int k, String kind, int open) {
    List<int[]> args = t.split(open, t.close(open));
    if (args.isEmpty() || !t.is(args.get(0)[0], "{")) {
      return;
    }
    Map<String, int[]> o = object(args.get(0)[0]);
    Map<String, String> a = new TreeMap<>();
    int line = t.at(k).line();
    int[] toolsAt = o.get("tools");
    String toolsRef = toolsAt == null ? null : String.join(",", items(toolsAt[0]));
    put(a, "agent.checkpointer", text(o.getOrDefault("checkpointer", o.get("checkpointSaver"))));
    put(a, "agent.store", text(o.get("store")));
    put(a, "name", str(o.get("name")));
    if (o.containsKey("responseFormat")) {
      a.put("agent.structured", "responseFormat");
    }
    for (String key : List.of("prompt", "systemPrompt", "stateModifier", "messageModifier")) {
      promptArg(a, o.get(key), line);
    }
    List<String> agents = o.containsKey("agents") ? items(o.get("agents")[0]) : List.of();
    prebuilts.add(
        new Prebuilt(
            assigned(k), kind, line, modelRef(o), toolsRef, a, prebuiltMarks(o, line), agents));
  }

  /** {@code llm:}·{@code model:} 값: 이름·{@code str:모델}·{@code line:줄}(안에서 만든 모델). */
  private String modelRef(Map<String, int[]> o) {
    int[] model = o.getOrDefault("llm", o.get("model"));
    if (model == null) {
      return null;
    }
    if (str(model) != null) {
      return "str:" + str(model);
    }
    if (ident(model) != null) {
      return ident(model);
    }
    return t.is(model[0], "new") ? "line:" + t.at(model[0]).line() : null;
  }

  /** 승인·자르기·미들웨어 표식. */
  private Map<String, String> prebuiltMarks(Map<String, int[]> o, int line) {
    Map<String, String> m = new TreeMap<>();
    for (String key : List.of("interruptBefore", "interruptAfter")) {
      if (o.containsKey(key)) {
        m.putIfAbsent("hitl", key + "=" + String.join(",", graphScan.strings(o.get(key))));
      }
    }
    if (o.containsKey("preModelHook")) {
      m.putIfAbsent("trim", "preModelHook@" + line);
    }
    int[] mw = o.get("middleware");
    for (int q = mw == null ? 0 : mw[0]; mw != null && q < mw[1]; q++) {
      String g = MARKS.get(t.at(q).text());
      if (g != null && t.at(q).ident()) {
        m.putIfAbsent(g, t.at(q).text() + "@" + t.at(q).line());
      }
    }
    return m;
  }

  private void promptArg(Map<String, String> a, int[] r, int line) {
    if (r == null || a.containsKey("agent.prompt")) {
      return;
    }
    String s = str(r);
    if (s != null && s.length() >= 20) {
      prompts.add(new Prompt("prompt@" + line, t.at(r[0]).line(), s, "system"));
      a.put("agent.prompt", "line:" + t.at(r[0]).line());
    } else if (ident(r) != null) {
      a.put("agent.prompt", ident(r));
    }
  }

  // ── MCP ──

  private void mcp(int open) {
    List<int[]> args = t.split(open, t.close(open));
    if (args.isEmpty()) {
      return;
    }
    Map<String, int[]> o = object(args.get(0)[0]);
    int[] servers = o.containsKey("mcpServers") ? o.get("mcpServers") : args.get(0);
    if (!t.is(servers[0], "{")) {
      return;
    }
    object(servers[0])
        .forEach(
            (name, r) -> {
              Map<String, int[]> s = object(r[0]);
              Map<String, String> a = new TreeMap<>();
              a.put("mcp.name", name);
              String cmd = str(s.get("command"));
              if (cmd != null) {
                int[] ar = s.get("args");
                a.put(
                    "mcp.command",
                    ar == null ? cmd : cmd + " " + String.join(" ", graphScan.strings(ar)));
              }
              put(a, "mcp.url", str(s.get("url")));
              String tr = str(s.get("transport"));
              a.put("mcp.transport", tr != null ? tr : cmd != null ? "stdio" : "http");
              if (s.containsKey("headers") || s.containsKey("authProvider")) {
                a.put("mcp.auth", "true");
              }
              mcps.add(new Mcp(name, t.at(r[0]).line(), a));
            });
  }
}
