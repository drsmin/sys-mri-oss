package io.github.drsmin.sysmri.agent;

/**
 * LLM 어댑터가 HTTP 본문을 직접 짜고 읽을 때 쓰는 작은 JSON(D-092). SDK 없이 붙는 어댑터(OpenRouter 등)가 의존성을 늘리지 않게 에이전트의
 * JSON 쓰기·읽기를 그대로 내보인다. 객체는 키 순서를 지킨 Map, 숫자는 BigDecimal.
 */
public final class LlmJson {

  private LlmJson() {}

  /** 맵·리스트·문자열·숫자·불·null 을 JSON 한 줄로. */
  public static String write(Object v) {
    return AgentJson.write(v);
  }

  /**
   * @throws IllegalArgumentException JSON 이 아니다
   */
  public static Object parse(String text) {
    return JsonText.parse(text);
  }
}
