package io.github.drsmin.sysmri.llm.openrouter;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import io.github.drsmin.sysmri.agent.LlmJson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * OpenRouter(OpenAI 호환 {@code /chat/completions}) 어댑터(D-092). SDK 없이 JDK HttpClient 로 스트리밍(SSE)을 받아
 * 한 응답으로 모은다 — 긴 출력이 HTTP 시간 제한에 걸리지 않게, Anthropic 어댑터와 같은 이유다. 멈춤 이유는 에이전트가 아는 말로 바꾼다({@code
 * stop}→{@code end_turn}·{@code length}→{@code max_tokens}·{@code content_filter}→{@code refusal}).
 * 429·5xx·연결 실패는 {@code Retry-After}(최대 60초) 또는 지수 대기로 몇 번 다시 보낸다. 200 으로 시작한 스트림 안에 온 과부하·호출 제한
 * 오류(무료 모델 upstream 503·429)도 같다.
 */
public final class OpenRouterChatModel implements ChatModel {

  private final URI base;
  private final String apiKey;
  private final OpenRouterSettings settings;
  private final HttpClient http;
  private final Duration retryDelay;
  private final Dialect dialect;

  /**
   * @param base API 주소({@code …/v1} 까지, 끝 {@code /} 는 있어도 없어도)
   * @param retryDelay 첫 재시도 대기(다음은 두 배씩). 시험은 0
   */
  public OpenRouterChatModel(
      URI base, String apiKey, OpenRouterSettings settings, HttpClient http, Duration retryDelay) {
    this(base, apiKey, settings, http, retryDelay, Dialect.OPENROUTER);
  }

  /**
   * @param apiKey null 이면 인증 머리를 보내지 않는다(키 없는 내부 서버)
   * @param dialect OpenRouter 전용 머리·필드를 쓸지(D-135)
   */
  public OpenRouterChatModel(
      URI base,
      String apiKey,
      OpenRouterSettings settings,
      HttpClient http,
      Duration retryDelay,
      Dialect dialect) {
    this.dialect = dialect;
    this.base = base;
    this.apiKey = apiKey;
    this.settings = settings;
    this.http = http;
    this.retryDelay = retryDelay;
  }

  String body(String system, List<ChatTurn> turns) {
    List<Object> messages = new ArrayList<>();
    messages.add(message("system", system));
    for (ChatTurn t : turns) {
      messages.add(message(t.role() == ChatTurn.Role.USER ? "user" : "assistant", t.text()));
    }
    Map<String, Object> b = new LinkedHashMap<>();
    b.put("model", settings.model());
    b.put("messages", messages);
    b.put("stream", true);
    b.put("stream_options", Map.of("include_usage", true));
    if (settings.maxTokens() != null) {
      b.put("max_tokens", settings.maxTokens());
    }
    if (settings.effort() != null) {
      if (dialect.openRouterExtras()) {
        b.put("reasoning", Map.of("effort", settings.effort()));
      } else {
        b.put("reasoning_effort", settings.effort());
      }
    }
    return LlmJson.write(b);
  }

  private static Map<String, Object> message(String role, String content) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("role", role);
    m.put("content", content);
    return m;
  }

  @Override
  public ChatReply reply(String system, List<ChatTurn> turns) throws IOException {
    HttpRequest req = request(body(system, turns));
    for (int attempt = 0; ; attempt++) {
      boolean last = attempt >= settings.maxRetries();
      HttpResponse<Stream<String>> res;
      try {
        res = http.send(req, HttpResponse.BodyHandlers.ofLines());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException(dialect.label() + " 호출이 중단됐다", e);
      } catch (IOException e) {
        if (last) {
          throw new IOException(
              dialect.label() + " 호출 실패(네트워크·프록시·" + dialect.baseEnv() + " 확인): " + e.getMessage(),
              e);
        }
        pause(attempt, null);
        continue;
      }
      int status = res.statusCode();
      if (status == 200) {
        try {
          return read(res);
        } catch (StreamRetry e) {
          if (last) {
            throw e;
          }
          pause(attempt, null);
          continue;
        }
      }
      String text;
      try (Stream<String> lines = res.body()) {
        text = String.join("\n", lines.toList());
      }
      boolean retryable = status == 429 || status == 408 || status >= 500;
      if (retryable && !last) {
        pause(attempt, res.headers().firstValue("Retry-After").orElse(null));
        continue;
      }
      throw failure(status, errorMessage(text));
    }
  }

  private HttpRequest request(String b) {
    String root = base.toString().replaceAll("/+$", "");
    HttpRequest.Builder rb =
        HttpRequest.newBuilder(URI.create(root + "/chat/completions"))
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream");
    if (apiKey != null) {
      rb.header("Authorization", "Bearer " + apiKey);
    }
    if (dialect.openRouterExtras()) {
      rb.header("X-Title", "SYS-MRI");
    }
    return rb.POST(HttpRequest.BodyPublishers.ofString(b, StandardCharsets.UTF_8)).build();
  }

  /** 200 응답을 끝까지 받는다. 받는 도중 끊김(무료 공급자가 긴 응답 중 자주 끊는다)은 다시 보낼 오류로 바꾼다. */
  private ChatReply read(HttpResponse<Stream<String>> res) throws IOException {
    try (Stream<String> lines = res.body()) {
      return collect(lines.iterator());
    } catch (UncheckedIOException e) {
      throw new StreamRetry(dialect.label() + " 응답을 받는 중 연결이 끊겼다: " + e.getCause());
    }
  }

  private void pause(int attempt, String retryAfter) throws IOException {
    long ms = retryDelay.toMillis() << attempt;
    if (retryAfter != null) {
      try {
        ms = Math.min(60, Long.parseLong(retryAfter.strip())) * 1000;
      } catch (NumberFormatException ignored) {
        // 날짜 형식이면 지수 대기
      }
    }
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException(dialect.label() + " 재시도 대기가 중단됐다", e);
    }
  }

  /** SSE {@code data:} 줄을 모은다. {@code :} 로 시작하는 줄은 OpenRouter 의 처리 중 알림이라 건너뛴다. */
  private ChatReply collect(Iterator<String> lines) throws IOException {
    Acc acc = new Acc(settings.model());
    while (lines.hasNext()) {
      String line = lines.next();
      String data = line.startsWith("data:") ? line.substring(5).strip() : "";
      if (data.equals("[DONE]")) {
        break;
      }
      if (!data.isEmpty()) {
        acc.add(map(LlmJson.parse(data)));
      }
    }
    return acc.reply();
  }

  /** 200 으로 시작한 스트림 안에서 온 과부하·호출 제한(429·408·5xx) — 처음부터 다시 보낸다. */
  private static final class StreamRetry extends IOException {
    private static final long serialVersionUID = 1L;

    StreamRetry(String message) {
      super(message);
    }
  }

  /** 스트림 조각 모으기. */
  private static final class Acc {
    private final StringBuilder text = new StringBuilder();
    private String finish = "";
    private String model;
    private long prompt;
    private long completion;
    private long cached;

    Acc(String model) {
      this.model = model;
    }

    void add(Map<String, Object> chunk) throws IOException {
      if (chunk.get("error") != null) {
        Map<String, Object> err = map(chunk.get("error"));
        String msg = "LLM 응답 중 오류 " + err.getOrDefault("code", "") + ": " + err.get("message");
        long code = number(err.get("code"));
        if (code == 429 || code == 408 || code >= 500) {
          throw new StreamRetry(msg);
        }
        throw new IOException(msg);
      }
      if (chunk.get("model") instanceof String m && !m.isBlank()) {
        model = m;
      }
      if (chunk.get("choices") instanceof List<?> choices && !choices.isEmpty()) {
        choice(map(choices.get(0)));
      }
      if (chunk.get("usage") instanceof Map<?, ?> u) {
        prompt = number(u.get("prompt_tokens"));
        completion = number(u.get("completion_tokens"));
        cached =
            u.get("prompt_tokens_details") instanceof Map<?, ?> d
                ? number(d.get("cached_tokens"))
                : 0;
      }
    }

    private void choice(Map<String, Object> c) {
      if (c.get("delta") instanceof Map<?, ?> delta && delta.get("content") instanceof String s) {
        text.append(s);
      }
      if (c.get("finish_reason") instanceof String f) {
        finish = f;
      }
    }

    ChatReply reply() {
      return new ChatReply(
          text.toString(), stopReason(finish), model, prompt - cached, completion, cached);
    }
  }

  /** OpenAI 멈춤 이유 → 에이전트가 아는 말({@link ChatReply#refused()}·{@link ChatReply#truncated()}). */
  static String stopReason(String finish) {
    return switch (finish) {
      case "stop" -> "end_turn";
      case "length" -> "max_tokens";
      case "content_filter" -> "refusal";
      default -> finish;
    };
  }

  private IOException failure(int status, String message) {
    String hint =
        switch (status) {
          case 401 -> dialect.label() + " 인증 실패 — " + dialect.keyEnv() + " 를 확인한다";
          case 402 ->
              dialect.openRouterExtras()
                  ? "OpenRouter 크레딧 부족 — 유료 모델은 크레딧이 필요하다(무료는 id 끝이 :free)"
                  : dialect.label() + " 결제·한도 문제(402)";
          case 404 ->
              dialect.openRouterExtras()
                  ? "OpenRouter 모델·경로를 못 찾음 — --llm-model id 를 https://openrouter.ai/models 에서 확인한다"
                  : dialect.label()
                      + " 모델·경로를 못 찾음 — --llm-model 과 "
                      + dialect.baseEnv()
                      + "(…/v1 까지)를 확인한다";
          case 429 -> dialect.label() + " 호출 제한(429) — 분당·하루 호출 수를 넘었다. 잠시 뒤 다시 하거나 다른 모델";
          default -> dialect.label() + " API 오류 " + status;
        };
    return new IOException(hint + ": " + message);
  }

  private static String errorMessage(String body) {
    try {
      if (LlmJson.parse(body) instanceof Map<?, ?> m && m.get("error") instanceof Map<?, ?> e) {
        Object meta = e.get("metadata");
        return e.get("message")
            + (meta instanceof Map<?, ?> mm && mm.get("raw") != null
                ? " (" + mm.get("raw") + ")"
                : "");
      }
    } catch (IllegalArgumentException ignored) {
      // JSON 이 아니면 본문 그대로
    }
    return body.length() > 500 ? body.substring(0, 500) + "…" : body;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object o) throws IOException {
    if (o instanceof Map<?, ?> m) {
      return (Map<String, Object>) m;
    }
    throw new IOException("LLM 응답 조각이 JSON 객체가 아니다: " + o);
  }

  private static long number(Object o) {
    return o instanceof BigDecimal d ? d.longValue() : 0;
  }

  @Override
  public String name() {
    return dialect.id() + ":" + settings.model();
  }
}
