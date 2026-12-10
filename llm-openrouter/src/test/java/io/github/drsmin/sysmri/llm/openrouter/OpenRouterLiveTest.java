package io.github.drsmin.sysmri.llm.openrouter;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import io.github.drsmin.sysmri.agent.FileBlocks;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 실제 OpenRouter 한 번. {@code SYSMRI_LIVE_LLM=1} 이고 {@code OPENROUTER_API_KEY}·{@code
 * SYSMRI_OPENROUTER_MODEL} 이 있을 때만 돈다: {@code SYSMRI_LIVE_LLM=1
 * SYSMRI_OPENROUTER_MODEL=qwen/qwen3-coder:free ./gradlew :llm-openrouter:test --tests '*Live*'}.
 * 무료 모델이면 과금 없음(호출 수 제한에는 센다).
 */
@EnabledIfEnvironmentVariable(named = "SYSMRI_LIVE_LLM", matches = "1")
@EnabledIfEnvironmentVariable(named = "SYSMRI_OPENROUTER_MODEL", matches = ".+")
class OpenRouterLiveTest {

  @Test
  void 실제_모델이_file_블록으로_답한다() throws IOException {
    ChatModel m =
        ChatModelProvider.open(
            "openrouter",
            Map.of("model", System.getenv("SYSMRI_OPENROUTER_MODEL"), "max-tokens", "4000"));
    ChatReply r =
        m.reply(
            "응답은 <file path=\"…\"> 와 </file> 블록만 낸다.",
            List.of(
                ChatTurn.user(
                    "src/main/java/demo/Hello.java 에 문자열 \"hi\" 를 돌려주는 정적 메서드 hello() 를 가진"
                        + " public final class Hello 를 써라(package demo).")));
    assertThat(r.stopReason())
        .as("model=%s out=%d", r.model(), r.outputTokens())
        .isEqualTo("end_turn");
    assertThat(FileBlocks.parse(r.text()))
        .hasEntrySatisfying("src/main/java/demo/Hello.java", s -> assertThat(s).contains("hello"));
  }
}
