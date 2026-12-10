package io.github.drsmin.sysmri.llm.openrouter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import io.github.drsmin.sysmri.agent.LlmJson;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 키 없이: 로컬 가짜 chat completions(SSE)에 붙여 요청 모양·응답 모으기·토큰·오류 안내·재시도를 본다. */
class OpenRouterChatModelTest {

  private record Canned(int status, String contentType, String body) {}

  private static final String CUT = "cut";

  private HttpServer server;
  private final AtomicReference<String> body = new AtomicReference<>();
  private final AtomicReference<String> auth = new AtomicReference<>();
  private final AtomicReference<String> path = new AtomicReference<>();
  private final AtomicReference<String> title = new AtomicReference<>();
  private final AtomicInteger calls = new AtomicInteger();
  private final Deque<Canned> replies = new ArrayDeque<>();

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        ex -> {
          calls.incrementAndGet();
          path.set(ex.getRequestURI().getPath());
          body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          auth.set(ex.getRequestHeaders().getFirst("Authorization"));
          title.set(ex.getRequestHeaders().getFirst("X-Title"));
          Canned c = replies.size() > 1 ? replies.poll() : replies.peek();
          byte[] out = c.body().getBytes(StandardCharsets.UTF_8);
          boolean cut = c.contentType().equals(CUT);
          ex.getResponseHeaders().add("Content-Type", cut ? "text/event-stream" : c.contentType());
          // CUT: 약속한 길이보다 적게 보내고 닫는다 = 받는 도중 연결이 끊김
          ex.sendResponseHeaders(c.status(), cut ? out.length + 1000 : out.length);
          OutputStream os = ex.getResponseBody();
          os.write(out);
          os.flush();
          if (cut) {
            ex.close();
            return;
          }
          os.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private OpenRouterChatModel model(Map<String, String> settings) {
    return new OpenRouterChatModel(
        URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/"),
        "test-key",
        OpenRouterSettings.of(settings),
        HttpClient.newHttpClient(),
        Duration.ZERO);
  }

  private static String data(Object json) {
    return "data: " + LlmJson.write(json) + "\n\n";
  }

  private static Map<String, Object> delta(String model, String content, String finish) {
    Map<String, Object> choice = new java.util.LinkedHashMap<>();
    choice.put("index", 0);
    choice.put("delta", Map.of("role", "assistant", "content", content));
    choice.put("finish_reason", finish);
    Map<String, Object> m = new java.util.LinkedHashMap<>();
    m.put("id", "gen-1");
    m.put("model", model);
    m.put("choices", List.of(choice));
    return m;
  }

  /** OpenRouter 모양: 처리 중 알림(: 줄) → 내용 조각 → 멈춤 이유 → 빈 choices + usage → [DONE]. */
  private static Canned stream(String model, String finish, String... texts) {
    StringBuilder sb = new StringBuilder(": OPENROUTER PROCESSING\n\n");
    for (String t : texts) {
      sb.append(data(delta(model, t, null)));
    }
    sb.append(data(delta(model, "", finish)));
    sb.append(
        data(
            Map.of(
                "id",
                "gen-1",
                "model",
                model,
                "choices",
                List.of(),
                "usage",
                Map.of(
                    "prompt_tokens", 5000,
                    "completion_tokens", 321,
                    "prompt_tokens_details", Map.of("cached_tokens", 3400)))));
    sb.append("data: [DONE]\n\n");
    return new Canned(200, "text/event-stream", sb.toString());
  }

  private static Canned error(int status, String message) {
    return new Canned(
        status,
        "application/json",
        LlmJson.write(Map.of("error", Map.of("code", status, "message", message))));
  }

  @Test
  void 대화를_시스템부터_순서대로_보내고_스트리밍_응답을_하나로_모은다() throws IOException {
    replies.add(
        stream("qwen/qwen3-coder:free", "stop", "<file path=\"A.java\">", "class A {}</file>"));
    OpenRouterChatModel m = model(Map.of("model", "qwen/qwen3-coder:free"));

    ChatReply r =
        m.reply(
            "시스템",
            List.of(ChatTurn.user("# 브리프"), ChatTurn.assistant("첫 답"), ChatTurn.user("피드백")));

    assertThat(r.text()).isEqualTo("<file path=\"A.java\">class A {}</file>");
    assertThat(r.stopReason()).isEqualTo("end_turn");
    assertThat(r.refused()).isFalse();
    assertThat(r.model()).isEqualTo("qwen/qwen3-coder:free");
    assertThat(r.inputTokens()).isEqualTo(1600);
    assertThat(r.cacheReadTokens()).isEqualTo(3400);
    assertThat(r.outputTokens()).isEqualTo(321);
    assertThat(m.name()).isEqualTo("openrouter:qwen/qwen3-coder:free");

    assertThat(path.get()).isEqualTo("/api/v1/chat/completions");
    assertThat(auth.get()).isEqualTo("Bearer test-key");
    assertThat(body.get())
        .contains("\"model\":\"qwen/qwen3-coder:free\"", "\"stream\":true")
        .contains("\"include_usage\":true")
        .contains(
            "\"messages\":[{\"role\":\"system\",\"content\":\"시스템\"},"
                + "{\"role\":\"user\",\"content\":\"# 브리프\"},"
                + "{\"role\":\"assistant\",\"content\":\"첫 답\"},"
                + "{\"role\":\"user\",\"content\":\"피드백\"}]")
        .doesNotContain("max_tokens", "reasoning");
  }

  @Test
  void 출력_상한과_추론_깊이는_줄_때만_보낸다() throws IOException {
    replies.add(stream("openai/gpt-oss-120b", "length", "잘린"));
    ChatReply r =
        model(Map.of("model", "openai/gpt-oss-120b", "max-tokens", "8000", "effort", "low"))
            .reply("s", List.of(ChatTurn.user("u")));
    assertThat(r.truncated()).isTrue();
    assertThat(body.get()).contains("\"max_tokens\":8000", "\"reasoning\":{\"effort\":\"low\"}");
  }

  @Test
  void 내용_필터는_거절로_넘긴다() throws IOException {
    replies.add(stream("m", "content_filter"));
    ChatReply r = model(Map.of("model", "m")).reply("s", List.of(ChatTurn.user("u")));
    assertThat(r.refused()).isTrue();
    assertThat(r.text()).isEmpty();
  }

  @Test
  void 인증_실패는_고칠_방법을_말한다() {
    replies.add(error(401, "No auth credentials found"));
    assertThatThrownBy(() -> model(Map.of("model", "m")).reply("s", List.of(ChatTurn.user("u"))))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("OPENROUTER_API_KEY")
        .hasMessageContaining("No auth credentials found");
    assertThat(calls.get()).isEqualTo(1);
  }

  @Test
  void 호출_제한은_다시_보내고_계속되면_안내한다() throws IOException {
    replies.add(error(429, "Rate limit exceeded: free-models-per-min"));
    replies.add(stream("m", "stop", "ok"));
    assertThat(model(Map.of("model", "m")).reply("s", List.of(ChatTurn.user("u"))).text())
        .isEqualTo("ok");
    assertThat(calls.get()).isEqualTo(2);

    replies.clear();
    calls.set(0);
    replies.add(error(429, "Rate limit exceeded: free-models-per-day"));
    assertThatThrownBy(
            () ->
                model(Map.of("model", "m", "max-retries", "1"))
                    .reply("s", List.of(ChatTurn.user("u"))))
        .hasMessageContaining("호출 제한")
        .hasMessageContaining("free-models-per-day");
    assertThat(calls.get()).isEqualTo(2);
  }

  @Test
  void 스트림_중간_오류를_알린다() {
    replies.add(
        new Canned(
            200,
            "text/event-stream",
            data(delta("m", "반쯤", null))
                + data(
                    Map.of(
                        "error",
                        Map.of("code", "server_error", "message", "Provider disconnected")))));
    assertThatThrownBy(() -> model(Map.of("model", "m")).reply("s", List.of(ChatTurn.user("u"))))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("Provider disconnected");
  }

  @Test
  void 스트림_안의_과부하는_다시_보낸다() throws IOException {
    replies.add(
        new Canned(
            200,
            "text/event-stream",
            data(
                Map.of(
                    "error", Map.of("code", 503, "message", "Service temporarily overloaded")))));
    replies.add(stream("m", "stop", "ok"));
    assertThat(model(Map.of("model", "m")).reply("s", List.of(ChatTurn.user("u"))).text())
        .isEqualTo("ok");
    assertThat(calls.get()).isEqualTo(2);
  }

  @Test
  void 받는_도중_끊기면_다시_보낸다() throws IOException {
    replies.add(new Canned(200, CUT, data(delta("m", "반쯤", null))));
    replies.add(stream("m", "stop", "ok"));
    assertThat(model(Map.of("model", "m")).reply("s", List.of(ChatTurn.user("u"))).text())
        .isEqualTo("ok");
    assertThat(calls.get()).isEqualTo(2);
  }

  @Test
  void 설정값을_검사한다() {
    assertThatThrownBy(() -> OpenRouterSettings.of(Map.of()))
        .hasMessageContaining("--llm-model")
        .hasMessageContaining(":free");
    assertThatThrownBy(() -> OpenRouterSettings.of(Map.of("model", "m", "effort", "max")))
        .hasMessageContaining("effort");
    assertThatThrownBy(() -> OpenRouterSettings.of(Map.of("model", "m", "fallbacks", "off")))
        .hasMessageContaining("anthropic 전용");
  }

  @Test
  void ServiceLoader_로_발견된다() {
    assertThat(ChatModelProvider.installed())
        .extracting(ChatModelProvider::id)
        .contains("openrouter");
  }

  // ── --llm openai 별칭(D-135) ──

  private OpenRouterChatModel openai(String key, Map<String, String> settings) {
    return new OpenRouterChatModel(
        URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1"),
        key,
        OpenRouterSettings.of(settings),
        HttpClient.newHttpClient(),
        Duration.ZERO,
        Dialect.OPENAI);
  }

  @Test
  void openai_별칭은_OpenRouter_전용_머리와_필드를_빼고_표준_reasoning_effort_를_보낸다() throws IOException {
    replies.add(stream("gpt-oss-120b", "stop", "답"));
    OpenRouterChatModel m = openai("k", Map.of("model", "gpt-oss-120b", "effort", "low"));

    ChatReply r = m.reply("시스템", List.of(ChatTurn.user("질문")));

    assertThat(r.text()).isEqualTo("답");
    assertThat(path.get()).isEqualTo("/v1/chat/completions");
    assertThat(auth.get()).isEqualTo("Bearer k");
    assertThat(title.get()).isNull();
    assertThat(body.get())
        .contains("\"reasoning_effort\":\"low\"")
        .doesNotContain("\"reasoning\":");
    assertThat(m.name()).isEqualTo("openai:gpt-oss-120b");
  }

  @Test
  void openrouter_는_예전대로_X_Title_과_reasoning_객체를_보낸다() throws IOException {
    replies.add(stream("m", "stop", "답"));
    model(Map.of("model", "m", "effort", "low")).reply("s", List.of(ChatTurn.user("q")));

    assertThat(title.get()).isEqualTo("SYS-MRI");
    assertThat(body.get()).contains("\"reasoning\":{\"effort\":\"low\"}");
  }

  @Test
  void 키_없는_내부_서버는_인증_머리_없이_보낸다() throws IOException {
    replies.add(stream("llama3", "stop", "답"));
    openai(null, Map.of("model", "llama3")).reply("s", List.of(ChatTurn.user("q")));

    assertThat(auth.get()).isNull();
  }

  @Test
  void openai_오류_안내는_OPENAI_환경_변수를_가리킨다() {
    replies.add(error(401, "bad key"));
    assertThatThrownBy(
            () -> openai("k", Map.of("model", "m")).reply("s", List.of(ChatTurn.user("q"))))
        .hasMessageContaining("OPENAI_API_KEY")
        .hasMessageNotContaining("OpenRouter");
  }

  @Test
  void openai_주소와_키는_OPENAI_를_먼저_보고_OPENROUTER_는_짝으로만_넘겨받는다() {
    Map<String, String> env =
        Map.of("OPENAI_BASE_URL", "http://gw/v1", "OPENROUTER_API_KEY", "or-key");
    assertThat(OpenAiChatModelProvider.endpoint(env::get))
        .isEqualTo(new OpenAiChatModelProvider.Endpoint("http://gw/v1", null));

    Map<String, String> legacy =
        Map.of("OPENROUTER_BASE_URL", "http://old-gw/v1", "OPENROUTER_API_KEY", "or-key");
    assertThat(OpenAiChatModelProvider.endpoint(legacy::get))
        .isEqualTo(new OpenAiChatModelProvider.Endpoint("http://old-gw/v1", "or-key"));

    // OpenRouter 키만 있고 주소가 없으면 api.openai.com 으로 OpenRouter 키를 보내지 않는다
    Map<String, String> onlyOr = Map.of("OPENROUTER_API_KEY", "or-key");
    assertThatThrownBy(() -> OpenAiChatModelProvider.endpoint(onlyOr::get))
        .hasMessageContaining("OPENAI_BASE_URL");

    Map<String, String> official = Map.of("OPENAI_API_KEY", "sk");
    assertThat(OpenAiChatModelProvider.endpoint(official::get))
        .isEqualTo(new OpenAiChatModelProvider.Endpoint("https://api.openai.com/v1", "sk"));
  }

  @Test
  void openai_어댑터가_ServiceLoader_로_보인다() {
    assertThat(ChatModelProvider.installed().stream().map(ChatModelProvider::id))
        .contains("openrouter", "openai");
  }
}
