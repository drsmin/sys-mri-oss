package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModules.FuncSym;
import io.github.drsmin.sysmri.lang.python.PyModules.Sym;
import io.github.drsmin.sysmri.lang.python.PyModules.VarSym;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 에이전트 추출(D-108)의 공용 상태·모델·프롬프트 읽기. 판정은 core. 나머지는 {@link PyAgentTools}·{@link
 * PyAgentGraphs}·{@link PyAgents}.
 */
abstract class PyAgentBase {

  PyAgentBase(PyModules mods) {
    this.mods = mods;
  }

  /** 채팅 모델 클래스·만드는 함수. */
  static final Set<String> MODELS =
      Set.of(
          "ChatOpenAI",
          "AzureChatOpenAI",
          "ChatAnthropic",
          "ChatAnthropicVertex",
          "ChatGoogleGenerativeAI",
          "ChatVertexAI",
          "ChatBedrock",
          "ChatBedrockConverse",
          "ChatOllama",
          "ChatGroq",
          "ChatMistralAI",
          "ChatCohere",
          "ChatFireworks",
          "ChatTogether",
          "ChatDeepSeek",
          "ChatXAI",
          "ChatPerplexity",
          "ChatHuggingFace",
          "ChatLiteLLM",
          "ChatNVIDIA",
          "ChatUpstage",
          "ChatDatabricks",
          "ChatOpenRouter",
          "ChatClovaX",
          "init_chat_model");

  /** 프리빌트 에이전트를 만드는 호출. */
  static final Set<String> PREBUILT =
      Set.of(
          "create_react_agent",
          "create_agent",
          "AgentExecutor",
          "create_supervisor",
          "create_swarm",
          "create_deep_agent");

  /** 모델·체인을 실제로 부르는 메서드. */
  static final Set<String> INVOKE =
      Set.of(
          "invoke",
          "ainvoke",
          "predict",
          "apredict",
          "generate",
          "agenerate",
          "stream",
          "astream",
          "run",
          "arun");

  /** 응답 문자열을 손으로 푸는 호출. */
  static final Set<String> PARSE =
      Set.of("json.loads", "re.search", "re.findall", "re.match", "ast.literal_eval");

  /** 모델 객체에 이어 붙이는 것. */
  static final Set<String> CHAIN =
      Set.of("bind_tools", "with_retry", "with_fallbacks", "with_structured_output", "bind");

  static final Pattern PROMPT_NAME =
      Pattern.compile("(?i).*(prompt|instruction|system_message|persona|template).*");

  static final Pattern RUNNABLE_NAME =
      Pattern.compile("(?i).*(llm|model|chain|chat|runnable|agent_executor).*");

  static final Pattern PLACEHOLDER =
      Pattern.compile("(?<!\\{)\\{([A-Za-z_][A-Za-z0-9_]*)(?:![rsa])?(?::[^{}]*)?\\}(?!\\})");

  /** 프롬프트 본문을 속성에 싣는 길이 상한. */
  static final int PROMPT_TEXT_MAX = 4000;

  /** 키 이름이 키처럼 보이는 키워드 인자. */
  static final Pattern KEY_KW = Pattern.compile("(?i).*api_key$");

  final PyModules mods;

  /** 노드 id → 덧붙일 속성(함수·클래스·파일 노드). */
  final Map<String, Map<String, String>> extra = new HashMap<>();

  final Map<String, CodeNode> nodes = new LinkedHashMap<>();

  final List<Edge> edges = new ArrayList<>();

  /** (모듈, 변수) → 모델 노드 id(모듈 수준 변수). */
  final Map<String, String> llmVars = new HashMap<>();

  /** 모델을 만드는 함수·파일 id → 모델 노드 id들. */
  final Map<String, LinkedHashSet<String>> llmOwners = new HashMap<>();

  /** (모듈, 변수) → 프롬프트 노드 id(모듈 수준 변수). */
  final Map<String, String> promptVars = new HashMap<>();

  final Map<String, Agent> agents = new LinkedHashMap<>();

  /** 모델 노드 id → 속성(쓰는 쪽에서 bind_tools·with_retry 를 보면 더한다). */
  final Map<String, Map<String, String>> llmAttrs = new LinkedHashMap<>();

  /** 프로젝트 어디서든 본 recursion_limit 위치(없으면 null). */
  String projectLimit;

  record Edge(String from, String to, EdgeKind kind, Map<String, String> attrs) {}

  /** 한 범위(모듈 수준 또는 함수 하나). */
  record Scope(String module, PyFile file, Func fn, List<Assign> assigns, List<Call> calls) {
    String owner() {
      return fn == null ? "file:" + file.path() : PyLinker.funcId(module, fn);
    }

    String where(int line) {
      return file.path() + ":" + line;
    }

    Assign assignAt(int line) {
      for (Assign a : assigns) {
        if (a.line() == line) {
          return a;
        }
      }
      return null;
    }

    Assign local(String name) {
      Assign last = null;
      for (Assign a : assigns) {
        if (a.name().equals(name)) {
          last = a;
        }
      }
      return last;
    }
  }

  /** 도구 하나. */
  record ToolRef(String name, String nodeId) {}

  /** 모으는 중인 에이전트. */
  static final class Agent {
    String id;
    String name;
    String kind;
    String location;
    String module;
    String path;
    final Map<String, String> nodes = new LinkedHashMap<>(); // 노드 이름 → 대상 id(모르면 빈 값)
    final Map<String, String> routers = new LinkedHashMap<>(); // 라우터 함수 id → 출발 노드
    final LinkedHashSet<String> edges = new LinkedHashSet<>();
    final Map<String, ToolRef> tools = new LinkedHashMap<>();
    final LinkedHashSet<String> llms = new LinkedHashSet<>();
    final LinkedHashSet<String> subagents = new LinkedHashSet<>();
    final Map<String, String> attrs = new TreeMap<>();
    final Map<String, String> marks = new TreeMap<>(); // 표식 → 위치
    String builder; // StateGraph 변수(빌더형)
    boolean looping; // 모델 → 도구 → 모델 순환을 안에 품은 프레임워크 에이전트(D-116)
    String fallbackLimit; // 원문에 상한이 없을 때 프레임워크 기본 상한(D-116)
  }

  /** 채팅 모델을 만드는 호출인가(LangChain 클래스 + 다른 프레임워크 모델, D-116). */
  boolean isModel(PyFile f, Call c) {
    return MODELS.contains(c.last()) || PyKits.model(mods, f, c);
  }

  // ── 모델 ──

  void llms(Scope s) {
    List<Call> calls = s.calls();
    for (int i = 0; i < calls.size(); i++) {
      Call c = calls.get(i);
      if (!isModel(s.file(), c) || c.target().startsWith("?.")) {
        continue;
      }
      String id = "llm:" + s.where(c.line());
      Map<String, String> a = new TreeMap<>();
      a.put("llm.class", c.last());
      model(c, a, s.module());
      for (String chained : chain(calls, i)) {
        a.put("llm." + chainKey(chained), "true");
      }
      Assign v = s.assignAt(c.line());
      if (v != null && !v.name().contains(".")) {
        a.put("llm.var", v.name());
        if (s.fn() == null) {
          llmVars.put(s.module() + "#" + v.name(), id);
        }
      }
      a.put("llm.scope", s.fn() == null ? "module" : s.fn().qual());
      llmAttrs.put(id, a);
      llmOwners.computeIfAbsent(s.owner(), k -> new LinkedHashSet<>()).add(id);
      edges.add(new Edge(s.owner(), id, EdgeKind.DEPENDS_ON, Map.of("llm.use", "create")));
    }
  }

  /** 모델 생성 호출의 인자 → {@code llm.*}. */
  void model(Call c, Map<String, String> a, String module) {
    modelName(c, a, module);
    num(c, a, "llm.temperature", "temperature");
    num(
        c,
        a,
        "llm.max_tokens",
        "max_tokens",
        "max_output_tokens",
        "max_completion_tokens",
        "num_predict");
    num(c, a, "llm.timeout", "timeout", "request_timeout", "default_request_timeout");
    num(c, a, "llm.max_retries", "max_retries");
    if (c.keyword("configurable_fields") != null) {
      a.put("llm.configurable", "true");
    }
    for (Arg x : c.args()) {
      if (x.kw() != null) {
        connection(x, a, module);
      }
    }
  }

  /** 모델 이름·공급자({@code "openai:gpt-4o"} 꼴은 나눈다). */
  private void modelName(Call c, Map<String, String> a, String module) {
    String model =
        kwString(
            c, module, "model", "model_name", "model_id", "deployment_name", "azure_deployment");
    if (model == null && c.last().equals("init_chat_model")) {
      model = argString(c.positional(0), module);
    }
    if (model != null) {
      int colon = model.indexOf(':');
      if (colon > 0 && !model.contains("/") && c.keyword("model_provider") == null) {
        a.put("llm.provider", model.substring(0, colon));
        model = model.substring(colon + 1);
      }
      a.put("llm.model", model);
    }
    String provider = kwString(c, module, "model_provider");
    if (provider != null) {
      a.put("llm.provider", provider);
    }
  }

  /** 키 문자열·접속 주소 키워드 인자. */
  private void connection(Arg x, Map<String, String> a, String module) {
    String k = x.kw();
    if (KEY_KW.matcher(k).matches() && x.str() != null && !x.str().isBlank()) {
      a.put("llm.key", "literal");
    }
    if (k.equals("base_url") || k.endsWith("api_base") || k.equals("azure_endpoint")) {
      String u = argString(x, module);
      a.put("llm.base_url", u == null ? "(식)" : u);
    }
  }

  /** 키워드 인자 값(숫자·이름·식 그대로, 문자열이면 내용). */
  static void num(Call c, Map<String, String> a, String key, String... kws) {
    for (String k : kws) {
      Arg x = c.keyword(k);
      if (x != null) {
        a.put(key, text(x));
        return;
      }
    }
  }

  static String text(Arg x) {
    String s = x.str();
    if (s != null) {
      return s;
    }
    StringBuilder sb = new StringBuilder();
    for (Tok t : x.toks()) {
      sb.append(t.text());
    }
    return sb.toString();
  }

  String kwString(Call c, String module, String... kws) {
    for (String k : kws) {
      String s = argString(c.keyword(k), module);
      if (s != null) {
        return s;
      }
    }
    return null;
  }

  /** 문자열 리터럴이나 문자열 상수 이름의 값. */
  String argString(Arg a, String module) {
    if (a == null) {
      return null;
    }
    if (a.str() != null) {
      return a.str();
    }
    String d = a.dotted();
    return d == null ? null : mods.constant(module, d);
  }

  /** {@code calls[i]} 바로 뒤에 이어 붙은 {@code ?.x(...)} 들. */
  static List<String> chain(List<Call> calls, int i) {
    List<String> out = new ArrayList<>();
    int last = calls.get(i).line();
    for (int j = i + 1; j < calls.size() && j <= i + 12; j++) {
      Call d = calls.get(j);
      if (d.target().startsWith("?.")) {
        if (d.line() - last > 6) {
          break;
        }
        out.add(d.last());
        last = d.line();
      } else if (d.line() > last) {
        break;
      }
    }
    return out;
  }

  static String chainKey(String m) {
    return switch (m) {
      case "bind_tools" -> "tools";
      case "with_retry" -> "retry";
      case "with_fallbacks" -> "fallbacks";
      case "with_structured_output" -> "structured";
      default -> "chain." + m;
    };
  }

  // ── 프롬프트 ──

  void prompts(Scope s) {
    if (s.fn() == null) {
      for (Assign a : s.assigns()) {
        constantPrompt(s, a);
      }
      returnedPrompts(s);
    }
    for (Call c : s.calls()) {
      promptCall(s, c);
    }
  }

  private void promptCall(Scope s, Call c) {
    String last = c.last();
    if (last.equals("SystemMessage") || last.equals("SystemMessagePromptTemplate")) {
      literal(s, c, arg(c, 0, "content"), "system");
    } else if (last.equals("from_messages")) {
      for (Arg a : c.args()) {
        messages(s, last, a);
      }
    } else if (last.equals("from_template") || last.equals("PromptTemplate")) {
      literal(s, c, arg(c, 0, "template"), "template");
    } else if (PREBUILT.contains(last)) {
      for (String k : List.of("prompt", "system_prompt", "state_modifier", "instructions")) {
        literal(s, c, c.keyword(k), "system");
      }
    }
  }

  /** 모듈 문자열 상수: 이름이 프롬프트 같거나 아주 길면. */
  private void constantPrompt(Scope s, Assign a) {
    if (a.str() == null || a.name().contains(".")) {
      return;
    }
    boolean named = PROMPT_NAME.matcher(a.name()).matches() && a.str().length() >= 20;
    if ((named || a.str().length() >= 400) && !code(a.str(), named)) {
      String id = prompt(s, a.line(), a.name(), a.str(), "constant");
      promptVars.put(s.module() + "#" + a.name(), id);
    }
  }

  /**
   * 이름이 프롬프트 같은 함수가 돌려주는 문자열({@code def system_prompt(): return f"""..."""}, D-126). 모듈 범위에서 한 번 —
   * 함수 몸체 줄 범위는 다음 함수 시작 줄까지로 본다.
   */
  private void returnedPrompts(Scope s) {
    PyFile f = s.file();
    if (f == null || f.heads().isEmpty()) {
      return;
    }
    List<Func> fs = new java.util.ArrayList<>(f.funcs());
    fs.sort(java.util.Comparator.comparingInt(Func::line));
    for (int i = 0; i < fs.size(); i++) {
      Func fn = fs.get(i);
      String bare = fn.qual().substring(fn.qual().lastIndexOf('.') + 1);
      if (!PROMPT_NAME.matcher(bare).matches()) {
        continue;
      }
      int end = i + 1 < fs.size() ? fs.get(i + 1).line() : Integer.MAX_VALUE;
      new TreeMap<>(f.heads())
          .subMap(fn.line() + 1, end)
          .forEach((line, t) -> returned(s, line, t, bare));
    }
  }

  private void returned(Scope s, int line, List<Tok> t, String fn) {
    if (!t.get(0).is("return")) {
      return;
    }
    StringBuilder sb = new StringBuilder();
    for (int k = 1; k < t.size() && t.get(k).kind() == Kind.STRING; k++) {
      sb.append(t.get(k).text());
    }
    String text = sb.toString();
    if (text.length() >= 40 && !code(text, true)) {
      prompt(s, line, fn, text, fn.contains("system") ? "system" : "template");
    }
  }

  /**
   * 사람 말이 아니라 코드·마크업인 문자열(CSS·JS·XML·C, D-126) — 화면 스타일·문서 생성 틀이 프롬프트로 잡히지 않게. 글자(한글 포함) 비율이 낮거나
   * {@code ; { }} 가 촘촘하거나 XML 이름공간 태그가 많거나 코드 줄({@code const}·{@code import}…)이 셋 넘으면 코드.
   */
  static boolean code(String text, boolean named) {
    // {이름} 자리 표시자는 코드 표지가 아니다
    int[] c = charCounts(PLACE_BRACES.matcher(text).replaceAll("x"));
    int visible = c[0];
    int letters = c[1];
    int punct = c[2];
    if (visible == 0) {
      return true;
    }
    long nsTags = CODE_TAG.matcher(text).results().count();
    long codeLines = CODE_LINE.matcher(text).results().count();
    boolean markup =
        punct * 100 >= visible * 4 || nsTags >= 3 || text.stripLeading().startsWith("<?xml");
    // 이름이 프롬프트 같으면 코드 예시가 섞인 지시일 수 있어 마크업 표지만 본다
    return markup || (!named && (letters * 100 < visible * 55 || codeLines >= 3));
  }

  /** 보이는 글자·글자(한글 포함)·{@code ; { }} 수. */
  private static int[] charCounts(String text) {
    int[] c = new int[3];
    text.chars()
        .filter(ch -> !Character.isWhitespace(ch))
        .forEach(
            ch -> {
              c[0]++;
              if (Character.isLetter(ch)) {
                c[1]++;
              } else if (ch == ';' || ch == '{' || ch == '}') {
                c[2]++;
              }
            });
    return c;
  }

  private static final Pattern PLACE_BRACES = Pattern.compile("\\{\\{|\\}\\}|\\{\\w*\\}");

  private static final Pattern CODE_LINE =
      Pattern.compile(
          "(?m)^\\s*(?:const|let|var|await|import|function|#include|static|public|private|def|class)\\b");

  private static final Pattern CODE_TAG = Pattern.compile("</?[A-Za-z]+:[A-Za-z]+[\\s>/]");

  /** {@code from_messages([("system", "..."), ...])} 의 원소 하나. */
  private void messages(Scope s, String last, Arg a) {
    String role = null;
    for (Tok t : a.toks()) {
      if (t.kind() != Kind.STRING) {
        continue;
      }
      if (role == null && ROLES.contains(t.text())) {
        role = t.text();
      } else if (t.text().length() >= 20) {
        prompt(s, t.line(), last + "@" + t.line(), t.text(), role == null ? "template" : role);
        role = null;
      }
    }
  }

  static final List<String> ROLES = List.of("system", "human", "user", "ai", "assistant");

  void literal(Scope s, Call c, Arg a, String role) {
    if (a != null && a.str() != null && a.str().length() >= 20) {
      prompt(s, c.line(), c.last() + "@" + c.line(), a.str(), role);
    }
  }

  String prompt(Scope s, int line, String name, String text, String role) {
    String id = "prompt:" + s.where(line);
    Map<String, String> a = new TreeMap<>();
    a.put("prompt.length", String.valueOf(text.length()));
    a.put("prompt.role", role);
    a.put(
        "prompt.text", text.length() > PROMPT_TEXT_MAX ? text.substring(0, PROMPT_TEXT_MAX) : text);
    Matcher m = PLACEHOLDER.matcher(text);
    LinkedHashSet<String> vars = new LinkedHashSet<>();
    int first = -1;
    while (m.find()) {
      vars.add(m.group(1));
      if (first < 0) {
        first = m.start();
      }
    }
    a.put("prompt.vars", String.join(",", vars));
    a.put("prompt.firstvar", String.valueOf(first));
    nodes.putIfAbsent(
        id, new CodeNode(id, NodeKind.CONTAINER, PyLinker.LANGUAGE, name, s.where(line), a));
    edges.add(new Edge(s.owner(), id, EdgeKind.DEPENDS_ON, Map.of("prompt.use", "define")));
    return id;
  }

  static Arg arg(Call c, int pos, String kw) {
    Arg a = c.keyword(kw);
    return a != null ? a : c.positional(pos);
  }

  static String str(Arg a) {
    if (a == null) {
      return null;
    }
    if (a.str() != null) {
      return a.str();
    }
    return a.dotted();
  }

  static String norm(String n) {
    if (n == null) {
      return "?";
    }
    return switch (n) {
      case "__start__", "START", "graph.START" -> "START";
      case "__end__", "END", "graph.END" -> "END";
      default -> n;
    };
  }

  /** 이름 → 모델 노드 id(지역 대입 먼저, 그다음 모듈 변수). */
  String llmRef(Scope s, String name) {
    String head = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
    if (s.fn() != null) {
      Assign local = s.local(head);
      if (local != null) {
        String id = "llm:" + s.where(local.line());
        if (llmAttrs.containsKey(id)) {
          return id;
        }
        // x = ChatOpenAI(...).bind_tools(...) 처럼 같은 줄에서 만든 것
        for (String k : llmAttrs.keySet()) {
          if (k.equals("llm:" + s.where(local.line()))) {
            return k;
          }
        }
        return null;
      }
    }
    String direct = llmVars.get(s.module() + "#" + head);
    if (direct != null) {
      return direct;
    }
    Sym sym = mods.dotted(s.module(), head);
    if (sym instanceof VarSym v) {
      return llmVars.get(v.module() + "#" + v.assign().name());
    }
    return null;
  }

  String promptRef(String m, String name) {
    String head = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
    String direct = promptVars.get(m + "#" + head);
    if (direct != null) {
      return direct;
    }
    Sym sym = mods.dotted(m, head);
    return sym instanceof VarSym v ? promptVars.get(v.module() + "#" + v.assign().name()) : null;
  }

  static String group(String mark) {
    if (PyMarks.LIMIT.contains(mark)) {
      return "limit";
    }
    if (PyMarks.TRIM.contains(mark)) {
      return "trim";
    }
    if (PyMarks.HITL.contains(mark)) {
      return "hitl";
    }
    if (PyMarks.STRUCT.contains(mark)) {
      return "structured";
    }
    if (PyMarks.RETRY.contains(mark)) {
      return "retry";
    }
    if (PyMarks.GUARD.contains(mark)) {
      return "guard";
    }
    return mark;
  }

  FuncSym funcOf(String id) {
    if (id == null || !id.startsWith(PyLinker.LANGUAGE + ":")) {
      return null;
    }
    for (Map.Entry<String, PyFile> e : mods.files().entrySet()) {
      for (Func fn : e.getValue().funcs()) {
        if (PyLinker.funcId(e.getKey(), fn).equals(id)) {
          return new FuncSym(e.getKey(), fn);
        }
      }
    }
    return null;
  }

  static List<List<Tok>> splitTop(List<Tok> t, String op) {
    List<List<Tok>> out = new ArrayList<>();
    int depth = 0;
    int start = 0;
    for (int i = 0; i < t.size(); i++) {
      Tok k = t.get(i);
      if (k.kind() == Kind.OP && "([{".contains(k.text())) {
        depth++;
      } else if (k.kind() == Kind.OP && ")]}".contains(k.text())) {
        depth--;
      } else if (depth == 0 && k.is(op)) {
        out.add(t.subList(start, i));
        start = i + 1;
      }
    }
    out.add(t.subList(start, t.size()));
    return out;
  }

  void attr(String id, String key, String value) {
    extra.computeIfAbsent(id, k -> new TreeMap<>()).putIfAbsent(key, value);
  }

  static String lower(String s) {
    return s.toLowerCase(Locale.ROOT);
  }
}
