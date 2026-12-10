package io.github.drsmin.sysmri.llm.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.sun.net.httpserver.HttpServer;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 키 없이: 로컬 가짜 Messages API(SSE)에 붙여 요청 모양과 응답 모으기를 본다. */
class AnthropicChatModelTest {

  private HttpServer server;
  private final AtomicReference<String> body = new AtomicReference<>();
  private final AtomicReference<String> beta = new AtomicReference<>();
  private volatile int status = 200;
  private volatile String sse = "";

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/v1/messages",
        ex -> {
          body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          beta.set(ex.getRequestHeaders().getFirst("anthropic-beta"));
          byte[] out =
              (status == 200
                      ? sse
                      : "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\","
                          + "\"message\":\"invalid x-api-key\"}}")
                  .getBytes(StandardCharsets.UTF_8);
          ex.getResponseHeaders()
              .add("Content-Type", status == 200 ? "text/event-stream" : "application/json");
          ex.sendResponseHeaders(status, out.length);
          try (OutputStream os = ex.getResponseBody()) {
            os.write(out);
          }
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private AnthropicClient client() {
    return AnthropicOkHttpClient.builder()
        .apiKey("test-key")
        .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
        .maxRetries(0)
        .build();
  }

  private static String event(String type, String json) {
    return "event: " + type + "\ndata: " + json + "\n\n";
  }

  private static String stream(String model, String stopReason, String... texts) {
    StringBuilder sb = new StringBuilder();
    sb.append(
        event(
            "message_start",
            "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"type\":\"message\","
                + "\"role\":\"assistant\",\"model\":\""
                + model
                + "\",\"content\":[],\"stop_reason\":null,\"stop_sequence\":null,"
                + "\"usage\":{\"input_tokens\":12,\"output_tokens\":1,"
                + "\"cache_read_input_tokens\":3400}}}"));
    sb.append(
        event(
            "content_block_start",
            "{\"type\":\"content_block_start\",\"index\":0,"
                + "\"content_block\":{\"type\":\"text\",\"text\":\"\"}}"));
    for (String t : texts) {
      sb.append(
          event(
              "content_block_delta",
              "{\"type\":\"content_block_delta\",\"index\":0,"
                  + "\"delta\":{\"type\":\"text_delta\",\"text\":\""
                  + t
                  + "\"}}"));
    }
    sb.append(event("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}"));
    sb.append(
        event(
            "message_delta",
            "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\""
                + stopReason
                + "\",\"stop_sequence\":null},\"usage\":{\"output_tokens\":321}}"));
    sb.append(event("message_stop", "{\"type\":\"message_stop\"}"));
    return sb.toString();
  }

  @Test
  void 대화를_순서대로_보내고_스트리밍_응답을_하나로_모은다() throws IOException {
    sse = stream("claude-opus-5-5", "end_turn", "<file path=\\\"A.java\\\">", "class A {}</file>");
    AnthropicChatModel m = new AnthropicChatModel(client(), AnthropicSettings.of(Map.of()));

    ChatReply r =
        m.reply(
            "시스템",
            List.of(ChatTurn.user("# 브리프"), ChatTurn.assistant("첫 답"), ChatTurn.user("피드백")));

    assertThat(r.text()).isEqualTo("<file path=\"A.java\">class A {}</file>");
    assertThat(r.stopReason()).isEqualTo("end_turn");
    assertThat(r.model()).isEqualTo("claude-opus-5-5");
    assertThat(r.outputTokens()).isEqualTo(321);
    assertThat(r.cacheReadTokens()).isEqualTo(3400);
    assertThat(m.name()).isEqualTo("anthropic:claude-opus-5-5");

    String b = body.get().replace(" ", "");
    assertThat(b)
        .contains("\"model\":\"claude-opus-5-5\"", "\"max_tokens\":64000", "\"stream\":true")
        .contains("\"effort\":\"high\"", "\"fallbacks\":\"default\"")
        .contains("\"cache_control\":{\"type\":\"ephemeral\"}")
        .contains(
            "\"messages\":[{\"content\":\"#브리프\",\"role\":\"user\"},"
                + "{\"content\":\"첫답\",\"role\":\"assistant\"},"
                + "{\"content\":\"피드백\",\"role\":\"user\"}]")
        .doesNotContain("budget_tokens", "temperature");
    assertThat(beta.get()).contains(AnthropicChatModel.FALLBACK_BETA);
  }

  @Test
  void 대체_모델을_끄면_베타_헤더도_fallbacks_도_없다() throws IOException {
    sse = stream("claude-sonnet-5-5", "end_turn", "ok");
    AnthropicChatModel m =
        new AnthropicChatModel(
            client(),
            AnthropicSettings.of(
                Map.of("model", "claude-sonnet-5-5", "effort", "medium", "fallbacks", "off")));
    m.reply("s", List.of(ChatTurn.user("u")));
    assertThat(body.get().replace(" ", ""))
        .contains("\"model\":\"claude-sonnet-5-5\"", "\"effort\":\"medium\"")
        .doesNotContain("fallbacks");
    assertThat(beta.get()).isNull();
  }

  @Test
  void 거절_멈춤_이유를_그대로_넘긴다() throws IOException {
    sse = stream("claude-opus-5-5", "refusal");
    ChatReply r =
        new AnthropicChatModel(client(), AnthropicSettings.of(Map.of()))
            .reply("s", List.of(ChatTurn.user("u")));
    assertThat(r.refused()).isTrue();
    assertThat(r.text()).isEmpty();
  }

  @Test
  void 인증_실패는_고칠_방법을_말한다() {
    status = 401;
    AnthropicChatModel m = new AnthropicChatModel(client(), AnthropicSettings.of(Map.of()));
    assertThatThrownBy(() -> m.reply("s", List.of(ChatTurn.user("u"))))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("ANTHROPIC_API_KEY");
  }

  @Test
  void 설정값을_검사한다() {
    assertThatThrownBy(() -> AnthropicSettings.of(Map.of("effort", "turbo")))
        .hasMessageContaining("effort");
    assertThatThrownBy(() -> AnthropicSettings.of(Map.of("fallbacks", "maybe")))
        .hasMessageContaining("fallbacks");
  }

  @Test
  void ServiceLoader_로_발견된다() {
    assertThat(ChatModelProvider.installed())
        .extracting(ChatModelProvider::id)
        .contains("anthropic");
  }
}
