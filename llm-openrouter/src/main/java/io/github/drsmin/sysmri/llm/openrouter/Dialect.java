package io.github.drsmin.sysmri.llm.openrouter;

/**
 * 같은 {@code /chat/completions} 어댑터를 어떤 이름으로 부르나(D-135). OpenRouter 만의 것(머리 {@code X-Title}·{@code
 * reasoning} 객체·402 크레딧 안내)은 {@link #OPENROUTER} 에서만 쓴다. {@link #OPENAI} 는 OpenAI 표준 필드({@code
 * reasoning_effort})만 보내 사내 게이트웨이·vLLM·Ollama 같은 OpenAI 형식 서버에 붙는다.
 *
 * @param id {@code --llm} 값
 * @param label 오류 문구에 쓰는 이름
 * @param keyEnv 키 환경 변수
 * @param baseEnv 주소 환경 변수
 * @param defaultBase 주소 환경 변수가 없을 때
 * @param openRouterExtras OpenRouter 전용 머리·필드·안내를 쓰나
 */
public record Dialect(
    String id,
    String label,
    String keyEnv,
    String baseEnv,
    String defaultBase,
    boolean openRouterExtras) {

  public static final Dialect OPENROUTER =
      new Dialect(
          "openrouter",
          "OpenRouter",
          "OPENROUTER_API_KEY",
          "OPENROUTER_BASE_URL",
          "https://openrouter.ai/api/v1",
          true);

  public static final Dialect OPENAI =
      new Dialect(
          "openai",
          "OpenAI 형식 LLM",
          "OPENAI_API_KEY",
          "OPENAI_BASE_URL",
          "https://api.openai.com/v1",
          false);
}
