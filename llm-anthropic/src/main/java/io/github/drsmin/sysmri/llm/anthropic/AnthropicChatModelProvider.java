package io.github.drsmin.sysmri.llm.anthropic;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import java.util.Map;

/** {@code --llm anthropic}. 클라이언트는 환경에서 키·주소를 읽는다({@code AnthropicOkHttpClient.fromEnv()}). */
public final class AnthropicChatModelProvider implements ChatModelProvider {

  @Override
  public String id() {
    return "anthropic";
  }

  @Override
  public ChatModel create(Map<String, String> settings) {
    return new AnthropicChatModel(AnthropicOkHttpClient.fromEnv(), AnthropicSettings.of(settings));
  }
}
