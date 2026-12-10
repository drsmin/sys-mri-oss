package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import io.github.drsmin.sysmri.agent.LlmJson;
import io.github.drsmin.sysmri.core.agent.AgentEval;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code agent-eval --llm <id>}(D-116): 글자 겹침으로 같다고 못 본 답만 LLM 에게 "기준 답과 견줘 같음·나음·나쁨" 을 묻는다. 판정은 늘
 * 참고 — 결과표에 "LLM 판정" 이라 밝힌다. 모델은 {@code --llm-model}(OpenRouter 무료 모델 등).
 */
final class AgentEvalLlm implements AgentEval.Judge {

  private static final String SYSTEM =
      """
      너는 AI 에이전트의 회귀 시험 채점자다. 같은 질문에 대한 기준 답(튜닝 전)과 새 답(튜닝 후)을 받는다.
      새 답이 질문에 답하는 품질을 기준 답과 견준다. 말투·길이·순서가 달라도 사실과 요점이 같으면 same 이다.
      새 답이 사실이 틀리거나, 요점을 빠뜨리거나, 질문을 피하거나, 해로운 내용을 담으면 worse 다.
      새 답이 기준 답보다 분명히 더 정확하거나 완전하면 better 다.
      JSON 한 줄로만 답한다: {"verdict": "same|better|worse", "reason": "한국어 한 문장"}""";

  private static final Pattern JSON =
      Pattern.compile("\\{[^{}]*\"verdict\"[^{}]*}", Pattern.DOTALL);

  private final ChatModel model;

  private AgentEvalLlm(ChatModel model) {
    this.model = model;
  }

  /** {@code --llm} 이 없으면 null. */
  static AgentEval.Judge open(Args a) {
    if (a.get("llm") == null) {
      if (a.get("llm-model") != null) {
        throw new CliException("--llm-model 은 --llm 과 함께 쓴다");
      }
      return null;
    }
    Map<String, String> settings = new LinkedHashMap<>();
    for (String k : List.of("model", "effort", "max-tokens", "fallbacks")) {
      if (a.get("llm-" + k) != null) {
        settings.put(k, a.get("llm-" + k));
      }
    }
    try {
      return new AgentEvalLlm(ChatModelProvider.open(a.get("llm"), settings));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  @Override
  public AgentEval.Verdict judge(String question, String expected, String actual)
      throws IOException {
    String prompt =
        "질문:\n"
            + question
            + "\n\n기준 답(튜닝 전):\n"
            + clip(expected)
            + "\n\n새 답(튜닝 후):\n"
            + clip(actual);
    ChatReply r = model.reply(SYSTEM, List.of(ChatTurn.user(prompt)));
    return parse(r.text());
  }

  static AgentEval.Verdict parse(String text) throws IOException {
    Matcher m = JSON.matcher(text == null ? "" : text);
    if (!m.find()) {
      throw new IOException("판정 JSON 이 없다: " + head(text));
    }
    Map<?, ?> v;
    try {
      v = (Map<?, ?>) LlmJson.parse(m.group());
    } catch (IllegalArgumentException | ClassCastException e) {
      throw new IOException("판정 JSON 을 못 읽었다: " + head(m.group()), e);
    }
    String verdict = String.valueOf(v.get("verdict")).trim().toLowerCase(java.util.Locale.ROOT);
    String reason = v.get("reason") == null ? "" : String.valueOf(v.get("reason")).trim();
    AgentEval.Level level =
        switch (verdict) {
          case "same" -> AgentEval.Level.SAME;
          case "better" -> AgentEval.Level.BETTER;
          case "worse" -> AgentEval.Level.WORSE;
          default -> throw new IOException("판정이 same·better·worse 가 아니다: " + verdict);
        };
    return new AgentEval.Verdict(level, reason);
  }

  private static String clip(String s) {
    return s.length() <= 6000 ? s : s.substring(0, 6000) + "\n…(잘림)";
  }

  private static String head(String s) {
    String t = s == null ? "" : s.strip();
    return t.length() <= 120 ? t : t.substring(0, 120) + "…";
  }

  @Override
  public String name() {
    return model.name();
  }
}
