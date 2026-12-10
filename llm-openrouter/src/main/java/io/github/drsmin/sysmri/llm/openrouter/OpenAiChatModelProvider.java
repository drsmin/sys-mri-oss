package io.github.drsmin.sysmri.llm.openrouter;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.function.Function;

/**
 * {@code --llm openai --llm-model <모델명>}(D-135): OpenRouter 어댑터와 같은 몸통을 OpenAI 형식 서버 이름으로 연다. 주소는
 * {@code OPENAI_BASE_URL}(사내 게이트웨이·vLLM·Ollama 의 {@code …/v1}, 기본 {@code
 * https://api.openai.com/v1}), 키는 {@code OPENAI_API_KEY}. 예전 설정을 그대로 쓰도록 {@code OPENAI_BASE_URL} 이
 * 없고 {@code OPENROUTER_BASE_URL} 이 있으면 그 주소와 키({@code OPENAI_API_KEY} 없을 때 {@code
 * OPENROUTER_API_KEY})를 쓴다 — OpenRouter 키를 다른 곳으로 보내지 않게 주소와 키를 짝으로만 넘겨받는다. 주소를 직접 준 내부 서버는 키가 없어도
 * 된다(인증 머리를 빼고 보낸다).
 */
public final class OpenAiChatModelProvider implements ChatModelProvider {

  @Override
  public String id() {
    return Dialect.OPENAI.id();
  }

  @Override
  public ChatModel create(Map<String, String> settings) {
    return create(settings, System::getenv);
  }

  ChatModel create(Map<String, String> settings, Function<String, String> env) {
    OpenRouterSettings s = OpenRouterSettings.of(settings);
    Endpoint e = endpoint(env);
    HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
    return new OpenRouterChatModel(
        URI.create(e.base()), e.key(), s, http, Duration.ofSeconds(10), Dialect.OPENAI);
  }

  /** 주소와 키(없으면 null). */
  record Endpoint(String base, String key) {}

  static Endpoint endpoint(Function<String, String> env) {
    String base = blank(env.apply("OPENAI_BASE_URL"));
    String key = blank(env.apply("OPENAI_API_KEY"));
    if (base == null) {
      String legacy = blank(env.apply("OPENROUTER_BASE_URL"));
      if (legacy != null) {
        return new Endpoint(legacy, key != null ? key : blank(env.apply("OPENROUTER_API_KEY")));
      }
      if (key == null) {
        throw new IllegalArgumentException(
            "--llm openai 는 OPENAI_BASE_URL(사내 게이트웨이·vLLM·Ollama 의 …/v1 주소)이나"
                + " OPENAI_API_KEY(api.openai.com) 가 필요하다");
      }
      return new Endpoint(Dialect.OPENAI.defaultBase(), key);
    }
    return new Endpoint(base, key);
  }

  private static String blank(String v) {
    return v == null || v.isBlank() ? null : v.strip();
  }
}
