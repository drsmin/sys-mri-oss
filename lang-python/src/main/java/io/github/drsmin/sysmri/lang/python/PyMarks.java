package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 에이전트 분석(D-108)이 보는 표식 낱말과 키처럼 보이는 문자열. 이름 토큰이나 문자열 토큰 전체가 표식 낱말이면 그 낱말을 남긴다({@code
 * {"recursion_limit": 50}} 의 문자열도 센다). 뜻은 core 규칙이 아니라 여기서 낱말 묶음으로만 정한다: 루프 상한·메시지 자르기·사람 승인·구조화
 * 출력·재시도.
 */
final class PyMarks {

  /** 루프 상한 장치. */
  static final Set<String> LIMIT =
      Set.of(
          "recursion_limit",
          "max_iterations",
          "max_execution_time",
          "is_last_step",
          "remaining_steps",
          "RemainingSteps",
          "ModelCallLimitMiddleware",
          "ToolCallLimitMiddleware",
          // 다른 프레임워크(D-116): Agents SDK·CrewAI·AutoGen·LlamaIndex
          "max_turns",
          "max_iter",
          "max_round",
          "max_consecutive_auto_reply",
          "MaxMessageTermination",
          "TokenUsageTermination",
          "TimeoutTermination");

  /** 메시지 자르기·요약. */
  static final Set<String> TRIM =
      Set.of(
          "trim_messages",
          "RemoveMessage",
          "REMOVE_ALL_MESSAGES",
          "SummarizationNode",
          "summarize_messages",
          "SummarizationMiddleware",
          "pre_model_hook",
          "filter_messages",
          "ConversationSummaryMemory",
          "ConversationSummaryBufferMemory",
          "ConversationBufferWindowMemory",
          "ConversationTokenBufferMemory",
          "BufferedChatCompletionContext",
          "HeadAndTailChatCompletionContext",
          "TokenLimitedChatCompletionContext",
          "ChatSummaryMemoryBuffer");

  /** 사람 승인. */
  static final Set<String> HITL =
      Set.of(
          "interrupt_before",
          "interrupt_after",
          "interrupt",
          "HumanInTheLoopMiddleware",
          "HandoffTermination",
          "InputRequiredEvent",
          "HumanResponseEvent");

  /** 구조화 출력. */
  static final Set<String> STRUCT =
      Set.of(
          "with_structured_output",
          "PydanticOutputParser",
          "JsonOutputParser",
          "PydanticToolsParser",
          "JsonOutputToolsParser",
          "response_format");

  /** 재시도·대체 모델. */
  static final Set<String> RETRY =
      Set.of("with_retry", "with_fallbacks", "RetryPolicy", "retry_policy", "retry");

  /** 입력·출력 가드레일(D-115): 인젝션 탐지·내용 검사·개인정보 거르기. */
  static final Set<String> GUARD =
      Set.of(
          "guardrails",
          "Guard",
          "RunnableRails",
          "LLMRails",
          "nemoguardrails",
          "PIIMiddleware",
          "OpenAIModerationChain",
          "moderation",
          "moderate",
          "sanitize",
          "sanitize_input",
          "AnalyzerEngine",
          "AnonymizerEngine",
          "PromptInjection",
          "scan_prompt",
          "scan_output",
          "detect_injection",
          "validate_output",
          "input_guardrail",
          "output_guardrail",
          "input_guardrails",
          "output_guardrails",
          "InputGuardrail",
          "OutputGuardrail",
          "content_filter",
          // 직접 만든 가림 함수(D-126)
          "redact",
          "anonymize",
          "mask_pii");

  /** 직접 만든 OpenAI 호환 요청 본문({@code {"model": .., "messages": ..}}) 표지(D-126). */
  static final String PAYLOAD = "llm.payload";

  /** 메시지를 쌓는 상태. */
  static final Set<String> MESSAGES = Set.of("add_messages", "MessagesState", "AnyMessage");

  /** 반복 횟수를 세는 이름(루프 노드 안 상한 비교). */
  private static final Pattern ITERATION =
      Pattern.compile("(?i).*(iteration|max_\\w*(step|turn|round|loop|call|attempt)).*");

  /** 표식 낱말 하나의 이름(반복 횟수 이름은 {@code iteration}). */
  static final String ITERATION_MARK = "iteration";

  private static final Set<String> ALL = all();

  private static Set<String> all() {
    java.util.HashSet<String> s = new java.util.HashSet<>();
    for (Set<String> g : List.of(LIMIT, TRIM, HITL, STRUCT, RETRY, MESSAGES, GUARD)) {
      s.addAll(g);
    }
    return Set.copyOf(s);
  }

  /** 키처럼 보이는 값(앞머리로 아는 것). */
  private static final Pattern KEY =
      Pattern.compile(
          "^(sk-(?:ant-|proj-)?[A-Za-z0-9_\\-]{16,}|AIza[0-9A-Za-z_\\-]{30,}|lsv2_[A-Za-z0-9_]{20,}|tvly-[A-Za-z0-9\\-]{16,}"
              + "|gsk_[A-Za-z0-9]{20,}|hf_[A-Za-z0-9]{30,}|xai-[A-Za-z0-9]{20,}|AKIA[0-9A-Z]{16})$");

  /** 키 이름({@code api_key=}·{@code OPENAI_API_KEY}). */
  private static final Pattern KEY_NAME = Pattern.compile("(?i).*(api_key|apikey|secret|token)$");

  private PyMarks() {}

  /**
   * 키처럼 보이는 문자열 하나.
   *
   * @param line 줄
   * @param masked 앞 몇 글자만 남긴 값({@code sk-a…(51자)})
   * @param name 담긴 이름(키워드 인자·대입 이름·환경 변수 이름, 모르면 빈 값)
   */
  record Secret(int line, String masked, String name) {}

  /** 줄 하나의 표식을 {@code out} 에 더한다(처음 나온 줄만). */
  static void scan(List<Tok> t, Map<String, Integer> out) {
    if (payload(t)) {
      out.putIfAbsent(PAYLOAD, t.get(0).line());
    }
    for (Tok k : t) {
      String w = k.text();
      if (k.kind() == Kind.NAME || k.kind() == Kind.STRING) {
        if (ALL.contains(w)) {
          out.putIfAbsent(w, k.line());
        } else if (k.kind() == Kind.NAME && ITERATION.matcher(w).matches()) {
          out.putIfAbsent(ITERATION_MARK, k.line());
        }
      }
    }
  }

  /** 한 문장 안에 {@code "model":} 과 {@code "messages":} 가 함께 있다. */
  private static boolean payload(List<Tok> t) {
    boolean model = false;
    boolean messages = false;
    for (int i = 0; i + 1 < t.size(); i++) {
      Tok k = t.get(i);
      if (k.kind() == Kind.STRING && t.get(i + 1).is(":")) {
        model |= k.text().equals("model");
        messages |= k.text().equals("messages");
      }
    }
    return model && messages;
  }

  /** 줄 하나의 키처럼 보이는 문자열. */
  static void secrets(List<Tok> t, List<Secret> out) {
    for (int i = 0; i < t.size(); i++) {
      Tok k = t.get(i);
      if (k.kind() != Kind.STRING || k.fstring()) {
        continue;
      }
      String v = k.text().trim();
      String name = nameBefore(t, i);
      boolean byShape = KEY.matcher(v).matches();
      boolean byName =
          !name.isEmpty()
              && KEY_NAME.matcher(name).matches()
              && v.length() >= 16
              && !v.contains(" ")
              && !placeholder(v);
      if (byShape || byName) {
        out.add(new Secret(k.line(), mask(v), name));
      }
    }
  }

  /** {@code name = "v"}·{@code name="v"}·{@code os.environ["NAME"] = "v"} 의 name. */
  private static String nameBefore(List<Tok> t, int i) {
    if (i >= 2 && (t.get(i - 1).is("=") || t.get(i - 1).is(":"))) {
      Tok n = t.get(i - 2);
      if (n.name() || n.kind() == Kind.STRING) {
        return n.text();
      }
      if (n.is("]") && i >= 3 && t.get(i - 3).kind() == Kind.STRING) {
        return t.get(i - 3).text();
      }
    }
    return "";
  }

  private static boolean placeholder(String v) {
    String l = v.toLowerCase(Locale.ROOT);
    return l.contains("your") || l.contains("xxx") || l.contains("...") || l.startsWith("<");
  }

  static String mask(String v) {
    return v.substring(0, Math.min(4, v.length())) + "…(" + v.length() + "자)";
  }
}
