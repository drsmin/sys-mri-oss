package io.github.drsmin.sysmri.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.stream.Stream;

/** 정해 둔 응답을 차례로 내고, 받은 대화를 기록하는 모델(키 없이 LLM 생성기를 시험한다). */
final class FakeChatModel implements ChatModel {

  final List<List<ChatTurn>> calls = new ArrayList<>();
  final List<String> systems = new ArrayList<>();
  private final Deque<ChatReply> replies = new ArrayDeque<>();

  FakeChatModel reply(String text) {
    return reply(text, "end_turn");
  }

  FakeChatModel reply(String text, String stopReason) {
    replies.add(new ChatReply(text, stopReason, "fake-model", 100, 50, 0));
    return this;
  }

  @Override
  public ChatReply reply(String system, List<ChatTurn> turns) {
    systems.add(system);
    calls.add(turns);
    return replies.remove();
  }

  @Override
  public String name() {
    return "fake";
  }

  /** 폴더의 파일 전부(또는 고른 것)를 {@code <file>} 블록으로. */
  static String blocks(Path dir, String... only) throws java.io.IOException {
    StringBuilder sb = new StringBuilder("가정: 원본 규칙을 따른다.\n");
    try (Stream<Path> s = Files.walk(dir)) {
      for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
        String rel = dir.relativize(p).toString().replace('\\', '/');
        if (only.length == 0 || List.of(only).stream().anyMatch(rel::endsWith)) {
          sb.append("<file path=\"")
              .append(rel)
              .append("\">\n```java\n")
              .append(Files.readString(p, StandardCharsets.UTF_8))
              .append("```\n</file>\n");
        }
      }
    }
    return sb.toString();
  }
}
