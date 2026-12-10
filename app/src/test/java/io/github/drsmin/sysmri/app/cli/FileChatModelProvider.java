package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * 시험용 LLM 어댑터 {@code --llm file --llm-model <응답 파일>}: 파일의 응답을 {@code =====} 줄로 나눠 차례로 낸다(키 없이 CLI 를
 * 시험한다). 다 쓰면 호출 실패.
 */
public final class FileChatModelProvider implements ChatModelProvider {

  @Override
  public String id() {
    return "file";
  }

  @Override
  public ChatModel create(Map<String, String> settings) {
    Deque<String> replies;
    try {
      replies =
          new ArrayDeque<>(
              Arrays.asList(
                  Files.readString(Path.of(settings.get("model")), StandardCharsets.UTF_8)
                      .split("\n=====\n")));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return new ChatModel() {
      @Override
      public ChatReply reply(String system, List<ChatTurn> turns) throws IOException {
        if (replies.isEmpty()) {
          throw new IOException("준비한 응답을 다 썼다");
        }
        return new ChatReply(replies.remove(), "end_turn", "file-model", 1, 1, 0);
      }

      @Override
      public String name() {
        return "file";
      }
    };
  }
}
