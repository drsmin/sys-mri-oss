package io.github.drsmin.sysmri.llm.anthropic;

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
 * 실제 API 한 번(과금). {@code SYSMRI_LIVE_LLM=1} 이고 키가 있을 때만 돈다: {@code SYSMRI_LIVE_LLM=1 ./gradlew
 * :llm-anthropic:test --tests '*Live*'}. 효과는 낮게, 출력은 짧게.
 */
@EnabledIfEnvironmentVariable(named = "SYSMRI_LIVE_LLM", matches = "1")
class AnthropicLiveTest {

  @Test
  void 실제_모델이_file_블록으로_답한다() throws IOException {
    ChatModel m =
        ChatModelProvider.open("anthropic", Map.of("effort", "low", "max-tokens", "2000"));
    ChatReply r =
        m.reply(
            "응답은 <file path=\"…\"> 와 </file> 블록만 낸다.",
            List.of(
                ChatTurn.user(
                    "src/main/java/demo/Hello.java 에 문자열 \"hi\" 를 돌려주는 정적 메서드 hello() 를 가진"
                        + " public final class Hello 를 써라(package demo).")));
    assertThat(r.stopReason()).isEqualTo("end_turn");
    assertThat(FileBlocks.parse(r.text()))
        .containsKey("src/main/java/demo/Hello.java")
        .hasEntrySatisfying("src/main/java/demo/Hello.java", s -> assertThat(s).contains("hello"));
  }
}
