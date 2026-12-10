package io.github.drsmin.sysmri.agent;

/**
 * 모델 응답.
 *
 * @param text 응답 본문(텍스트 블록을 이은 것)
 * @param stopReason 멈춘 이유(공급자 값 그대로, 예 {@code end_turn}·{@code max_tokens}·{@code refusal}). 모르면 빈
 *     문자열
 * @param model 실제로 답한 모델(대체 모델로 넘어갔으면 그 모델)
 * @param inputTokens 입력 토큰(캐시 읽기 제외)
 * @param outputTokens 출력 토큰
 * @param cacheReadTokens 캐시에서 읽은 입력 토큰
 */
public record ChatReply(
    String text,
    String stopReason,
    String model,
    long inputTokens,
    long outputTokens,
    long cacheReadTokens) {

  /** 공급자가 안전 판단으로 답을 거절했다. 같은 요청을 다시 보내도 소용없다. */
  public boolean refused() {
    return "refusal".equals(stopReason);
  }

  /** 출력 상한에 걸려 잘렸다. */
  public boolean truncated() {
    return "max_tokens".equals(stopReason);
  }
}
