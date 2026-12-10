package io.github.drsmin.sysmri.llm.openrouter;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/**
 * {@code --llm openrouter --llm-model <모델 id>}. 키는 {@code OPENROUTER_API_KEY}, 주소는 {@code
 * OPENROUTER_BASE_URL}(기본 {@value #DEFAULT_BASE_URL} — 사내 OpenAI 호환 게이트웨이면 그 {@code /v1} 주소).
 */
public final class OpenRouterChatModelProvider implements ChatModelProvider {

  static final String DEFAULT_BASE_URL = "https://openrouter.ai/api/v1";

  // OpenAI 형식 서버 이름으로 같은 어댑터를 열려면 --llm openai(OpenAiChatModelProvider, D-135)

  @Override
  public String id() {
    return "openrouter";
  }

  @Override
  public ChatModel create(Map<String, String> settings) {
    OpenRouterSettings s = OpenRouterSettings.of(settings);
    String key = System.getenv("OPENROUTER_API_KEY");
    if (key == null || key.isBlank()) {
      throw new IllegalArgumentException(
          "OPENROUTER_API_KEY 가 없다 — https://openrouter.ai/keys 에서 만들어 같은 셸에서 export 한다");
    }
    String base = System.getenv("OPENROUTER_BASE_URL");
    HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
    return new OpenRouterChatModel(
        URI.create(base == null || base.isBlank() ? DEFAULT_BASE_URL : base),
        key,
        s,
        http,
        Duration.ofSeconds(10));
  }
}
