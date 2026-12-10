package io.github.drsmin.sysmri.llm.openrouter;

import java.util.Map;
import java.util.Set;

/**
 * 어댑터 설정. 키·주소는 여기 없다 — 환경({@code OPENROUTER_API_KEY}·{@code OPENROUTER_BASE_URL})에서 읽는다.
 *
 * @param model OpenRouter 모델 id(필수, 예 {@code qwen/qwen3-coder:free}). 무료 모델이 자주 바뀌어 기본값을 두지 않는다
 * @param effort 추론 깊이({@code reasoning.effort}). null 이면 보내지 않는다(모델 기본)
 * @param maxTokens 출력 상한({@code max_tokens}). null 이면 보내지 않는다 — 모델마다 상한이 달라 큰 기본값은 400 을 부른다
 * @param maxRetries 429·5xx·연결 실패 때 다시 보낼 횟수(기본 3 — 대기 10·20·40초)
 */
public record OpenRouterSettings(String model, String effort, Long maxTokens, int maxRetries) {

  /** OpenRouter {@code reasoning.effort} 값. */
  static final Set<String> EFFORTS = Set.of("none", "minimal", "low", "medium", "high", "xhigh");

  public OpenRouterSettings {
    if (model == null || model.isBlank()) {
      throw new IllegalArgumentException(
          "--llm openrouter|openai 는 --llm-model <모델 id> 가 필요하다(예 qwen/qwen3-coder:free,"
              + " 사내 게이트웨이면 그 모델명). 무료 고르기: https://openrouter.ai/models?q=free");
    }
    if (effort != null && !EFFORTS.contains(effort)) {
      throw new IllegalArgumentException("effort 는 " + EFFORTS + " 중 하나: " + effort);
    }
    if (maxTokens != null && maxTokens < 1) {
      throw new IllegalArgumentException("max-tokens 는 1 이상: " + maxTokens);
    }
    if (maxRetries < 0) {
      throw new IllegalArgumentException("max-retries 는 0 이상: " + maxRetries);
    }
  }

  /**
   * {@code model}·{@code effort}·{@code max-tokens}·{@code max-retries}. {@code fallbacks} 는
   * Anthropic 전용이라 거절한다.
   */
  public static OpenRouterSettings of(Map<String, String> s) {
    if (s.containsKey("fallbacks")) {
      throw new IllegalArgumentException(
          "--llm-fallbacks 는 anthropic 전용이다 — openrouter·openai 는 다른 모델을 --llm-model 로 고른다");
    }
    String mt = s.get("max-tokens");
    return new OpenRouterSettings(
        s.get("model"),
        s.get("effort"),
        mt == null ? null : Long.parseLong(mt),
        Integer.parseInt(s.getOrDefault("max-retries", "3")));
  }
}
