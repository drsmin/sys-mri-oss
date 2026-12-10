package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Import;
import java.util.Map;
import java.util.Set;

/**
 * LangChain·LangGraph 밖 에이전트 프레임워크(D-116): 호출 이름이 어느 프레임워크에서 import 한 것인지 가린다. {@code Agent}·{@code
 * OpenAI}·{@code LLM} 처럼 흔한 이름이 많아 import 근거 없이는 프레임워크 호출로 보지 않는다.
 */
final class PyKits {

  static final String CREWAI = "crewai";
  static final String OPENAI = "openai";
  static final String AUTOGEN = "autogen";
  static final String LLAMA = "llama";

  /** 프레임워크 모델 클래스(그 프레임워크에서 import 했을 때만). */
  private static final Set<String> OPENAI_MODELS =
      Set.of("OpenAIChatCompletionsModel", "OpenAIResponsesModel", "LitellmModel");

  /** LangChain 모델 모듈(채팅형 클래스 이름 표 밖의 것도 모델로 본다). */
  private static final java.util.regex.Pattern LANGCHAIN_LLMS =
      java.util.regex.Pattern.compile(
          "langchain(_community)?\\.(llms|chat_models)(\\..*)?|langchain_(openai|anthropic|ollama|google_genai|aws|groq|mistralai)");

  private static final java.util.regex.Pattern LLM_CLASS =
      java.util.regex.Pattern.compile(
          "[A-Z]\\w*(LLM|Chat|OpenAI|Anthropic|Ollama|Bedrock|Gemini|Groq|Mistral|VertexAI|Cohere)\\w*|(LLM|Chat|OpenAI|Anthropic|Ollama|Bedrock|Gemini|Groq|Mistral|Cohere)\\w*");

  private PyKits() {}

  /** 프레임워크별 고치는 법({@code agent.howto.<규칙>}): core 권고는 LangGraph 말이라 그 프레임워크 설정 이름을 덧붙인다. */
  static Map<String, String> howto(String kind) {
    String k = kind.substring(0, Math.max(0, kind.indexOf('.')));
    return switch (k) {
      case CREWAI ->
          Map.of(
              "tool.hitl", "Task(human_input=True) 로 사람 확인",
              "tool.exec", "allow_code_execution 끄기·code_execution_mode=\"safe\"(Docker)",
              "output.guard", "Task(output_pydantic=·guardrail=) 로 응답 형식·검사",
              "guard.injection", "Task(guardrail=)·@before_kickoff 입력 검사",
              "loop.limit", "Agent(max_iter=·max_execution_time=)");
      case OPENAI ->
          Map.of(
              "tool.hitl", "@function_tool(needs_approval=True)·HostedMCPTool require_approval",
              "output.guard", "output_type=·output_guardrails=",
              "guard.injection", "input_guardrails=",
              "loop.limit", "Runner.run(max_turns=)",
              "messages.unbounded", "session 항목 자르기(session.pop_item·오래된 항목 정리)");
      case AUTOGEN ->
          Map.of(
              "tool.hitl", "UserProxyAgent 참가·HandoffTermination 으로 사람에게 넘김",
              "tool.exec", "DockerCommandLineCodeExecutor 로 격리",
              "output.guard", "output_content_type= 로 응답 형식 고정",
              "loop.limit", "termination_condition=MaxMessageTermination(n)·max_turns=",
              "messages.unbounded", "model_context=BufferedChatCompletionContext(buffer_size=)");
      case LLAMA ->
          Map.of(
              "tool.hitl", "InputRequiredEvent·HumanResponseEvent 로 실행 전 확인",
              "output.guard", "output_cls=·structured_output_fn=",
              "loop.limit", "run(max_iterations=)");
      default -> Map.of();
    };
  }

  /** 이 파일이 프레임워크를 import 하는가. */
  static boolean any(PyModules mods, PyFile f) {
    for (Import i : f.imports()) {
      if (of(mods, i) != null) {
        return true;
      }
    }
    return false;
  }

  /** 호출 대상의 첫 이름을 import 한 모듈의 프레임워크(아니면 null). */
  static String kit(PyModules mods, PyFile f, String target) {
    Import i = imported(f, target);
    return i == null ? null : of(mods, i);
  }

  /** 호출 대상의 첫 이름을 들여온 import(없으면 null). */
  static Import imported(PyFile f, String target) {
    if (target == null || target.startsWith("?")) {
      return null;
    }
    int dot = target.indexOf('.');
    String head = dot < 0 ? target : target.substring(0, dot);
    for (Import i : f.imports()) {
      if (head.equals(i.alias())) {
        return i;
      }
    }
    return null;
  }

  static String of(PyModules mods, Import i) {
    String module = i.module();
    if (module == null || module.startsWith(".")) {
      return null;
    }
    if (module.equals("crewai")
        || module.startsWith("crewai.")
        || module.startsWith("crewai_tools")) {
      return CREWAI;
    }
    if ((module.equals("agents") || module.startsWith("agents.")) && !own(mods, i)) {
      return OPENAI;
    }
    if (module.startsWith("autogen")) {
      return AUTOGEN;
    }
    if (module.startsWith("llama_index")) {
      return LLAMA;
    }
    return null;
  }

  /**
   * 프로젝트 안 같은 이름 모듈이 그 이름을 정의하면(그 프로젝트의 {@code agents} 패키지) 프레임워크로 보지 않는다. 같은 이름 패키지가 있어도 {@code
   * Agent} 를 정의하지 않으면 SDK 를 import 한 것이다(Agents SDK 예제가 {@code agents/} 폴더를 둔다).
   */
  private static boolean own(PyModules mods, Import i) {
    String target = i.name() == null ? i.module() : i.module() + "." + i.name();
    PyFile f = mods.files().get(i.module());
    if (f == null) {
      return mods.files().containsKey(target);
    }
    String n = i.name();
    return n == null
        || f.classes().stream().anyMatch(c -> c.qual().equals(n))
        || f.funcs().stream().anyMatch(fn -> fn.qual().equals(n))
        || f.assigns().stream().anyMatch(a -> a.name().equals(n))
        || mods.files().containsKey(target);
  }

  /**
   * 프레임워크 채팅 모델 클래스 호출인가(CrewAI {@code LLM}·AutoGen 모델 클라이언트·LlamaIndex {@code llms}·Agents SDK
   * 모델).
   */
  static boolean model(PyModules mods, PyFile f, Call c) {
    Import i = imported(f, c.target());
    if (i == null || c.target().contains(".") && i.name() != null) {
      return false;
    }
    if (LANGCHAIN_LLMS.matcher(i.module()).matches()
        && LLM_CLASS.matcher(c.last()).matches()
        && !c.last().contains("Embedding")) {
      return true; // langchain_community.llms.Ollama·langchain_openai.OpenAI 같은 완성형 모델
    }
    String k = of(mods, i);
    return k != null && kitModel(k, i, c.last());
  }

  private static boolean kitModel(String k, Import i, String last) {
    return switch (k) {
      case CREWAI -> last.equals("LLM");
      case OPENAI -> OPENAI_MODELS.contains(last);
      case AUTOGEN -> last.endsWith("ChatCompletionClient");
      case LLAMA ->
          i.module().startsWith("llama_index.llms") && Character.isUpperCase(last.charAt(0));
      default -> false;
    };
  }
}
