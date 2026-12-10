package io.github.drsmin.sysmri.llm.anthropic;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.helpers.BetaMessageAccumulator;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent;
import com.anthropic.models.beta.messages.MessageCreateParams;
import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Anthropic Messages API 어댑터(D-027). 스트리밍으로 받아 한 응답으로 모은다(긴 출력이 HTTP 시간 제한에 걸리지 않게). 사고는 모델
 * 기본(적응형), 깊이는 effort 로 정한다. 대화 앞부분(시스템 + 브리프)은 자동 캐시 — 재시도 때 브리프를 다시 읽지 않는다. 서버 측 대체 모델(refusal
 * 시)을 기본으로 켠다.
 */
public final class AnthropicChatModel implements ChatModel {

  /** 서버 측 대체 모델 베타. 사내 게이트웨이·다른 플랫폼이 모르면 {@code fallbacks=off}. */
  static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

  private final AnthropicClient client;
  private final AnthropicSettings settings;

  public AnthropicChatModel(AnthropicClient client, AnthropicSettings settings) {
    this.client = client;
    this.settings = settings;
  }

  MessageCreateParams params(String system, List<ChatTurn> turns) {
    MessageCreateParams.Builder b =
        MessageCreateParams.builder()
            .model(settings.model())
            .maxTokens(settings.maxTokens())
            .system(system)
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.of(settings.effort()))
                    .build())
            .cacheControl(BetaCacheControlEphemeral.builder().build());
    if (settings.fallbacks()) {
      b.addBeta(FALLBACK_BETA).fallbacksDefault();
    }
    for (ChatTurn t : turns) {
      if (t.role() == ChatTurn.Role.USER) {
        b.addUserMessage(t.text());
      } else {
        b.addAssistantMessage(t.text());
      }
    }
    return b.build();
  }

  @Override
  public ChatReply reply(String system, List<ChatTurn> turns) throws IOException {
    MessageCreateParams params = params(system, turns);
    BetaMessageAccumulator acc = BetaMessageAccumulator.create();
    try (StreamResponse<BetaRawMessageStreamEvent> stream =
        client.beta().messages().createStreaming(params)) {
      stream.stream().forEach(acc::accumulate);
    } catch (UnauthorizedException e) {
      throw new IOException(
          "Anthropic 인증 실패 — ANTHROPIC_API_KEY(또는 ant auth login)를 확인한다: " + e.getMessage(), e);
    } catch (AnthropicServiceException e) {
      throw new IOException("Anthropic API 오류 " + e.statusCode() + ": " + e.getMessage(), e);
    } catch (AnthropicException e) {
      throw new IOException("Anthropic 호출 실패(키·네트워크·ANTHROPIC_BASE_URL 확인): " + e.getMessage(), e);
    }
    BetaMessage m = acc.message();
    String text =
        m.content().stream()
            .flatMap(c -> c.text().stream())
            .map(t -> t.text())
            .collect(Collectors.joining());
    return new ChatReply(
        text,
        m.stopReason().map(r -> r.asString()).orElse(""),
        m.model().asString(),
        m.usage().inputTokens(),
        m.usage().outputTokens(),
        m.usage().cacheReadInputTokens().orElse(0L));
  }

  @Override
  public String name() {
    return "anthropic:" + settings.model();
  }
}
