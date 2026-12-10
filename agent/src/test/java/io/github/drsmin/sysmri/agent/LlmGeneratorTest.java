package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LlmGeneratorTest {

  private static final String A = "<file path=\"src/main/java/a/A.java\">class A {}</file>";
  private static final String B = "<file path=\"src/main/java/a/B.java\">class B {}</file>";
  private static final String A2 =
      "<file path=\"src/main/java/a/A.java\">class A { int x; }</file>";

  @Test
  void 피드백은_같은_대화에_이어_보내고_바뀐_파일만_덮어_쓴다(@TempDir Path rec) throws IOException {
    FakeChatModel m = new FakeChatModel().reply(A + B).reply(A2);
    LlmGenerator g = new LlmGenerator(m, rec);

    GeneratedCode first = g.generate(new GenerationRequest(1, "# 브리프", "")).orElseThrow();
    GeneratedCode second =
        g.generate(new GenerationRequest(2, "# 브리프", "c03 (앞뒤 공백) 원본과 다르다")).orElseThrow();

    assertThat(first.files()).containsOnlyKeys("src/main/java/a/A.java", "src/main/java/a/B.java");
    assertThat(second.files())
        .containsEntry("src/main/java/a/A.java", "class A { int x; }\n")
        .containsEntry("src/main/java/a/B.java", "class B {}\n");
    assertThat(m.calls.get(1))
        .extracting(ChatTurn::role)
        .containsExactly(ChatTurn.Role.USER, ChatTurn.Role.ASSISTANT, ChatTurn.Role.USER);
    assertThat(m.calls.get(1).get(0).text()).isEqualTo("# 브리프");
    assertThat(m.calls.get(1).get(2).text()).contains("시도 1", "c03 (앞뒤 공백)");
    assertThat(m.systems).allMatch(LlmGenerator.SYSTEM::equals);
    assertThat(second.note()).contains("fake", "파일 1개");
    assertThat(g.name()).isEqualTo("llm:fake");
  }

  @Test
  void 녹화한_폴더를_폴더_생성기로_다시_돌리면_같은_파일이_나온다(@TempDir Path rec) throws IOException {
    FakeChatModel m = new FakeChatModel().reply(A + B).reply(A2);
    LlmGenerator g = new LlmGenerator(m, rec);
    GeneratedCode live1 = g.generate(new GenerationRequest(1, "b", "")).orElseThrow();
    GeneratedCode live2 = g.generate(new GenerationRequest(2, "b", "f")).orElseThrow();

    DirectoryGenerator replay = new DirectoryGenerator(rec);
    assertThat(replay.generate(new GenerationRequest(1, "b", "")).orElseThrow().files())
        .isEqualTo(live1.files());
    assertThat(replay.generate(new GenerationRequest(2, "b", "f")).orElseThrow().files())
        .isEqualTo(live2.files());
    assertThat(rec.resolve("attempt-2.response.md")).content(StandardCharsets.UTF_8).isEqualTo(A2);
    assertThat(Files.readString(rec.resolve("attempt-1.usage.json"), StandardCharsets.UTF_8))
        .contains("\"model\":\"fake-model\"", "\"outputTokens\":50");
  }

  @Test
  void 거절하면_더_내지_않는다(@TempDir Path rec) throws IOException {
    LlmGenerator g = new LlmGenerator(new FakeChatModel().reply("", "refusal"), rec);
    assertThat(g.generate(new GenerationRequest(1, "b", ""))).isEqualTo(Optional.empty());
    assertThat(rec.resolve("attempt-1.usage.json"))
        .content(StandardCharsets.UTF_8)
        .contains("refusal");
  }

  @Test
  void 출력_상한에_잘리면_메모에_남긴다() throws IOException {
    LlmGenerator g = new LlmGenerator(new FakeChatModel().reply(A, "max_tokens"), null);
    assertThat(g.generate(new GenerationRequest(1, "b", "")).orElseThrow().note()).contains("잘림");
  }

  @Test
  void 첫_시도는_대화를_새로_시작한다() throws IOException {
    FakeChatModel m = new FakeChatModel().reply(A).reply(B);
    LlmGenerator g = new LlmGenerator(m, null);
    g.generate(new GenerationRequest(1, "b1", ""));
    GeneratedCode again = g.generate(new GenerationRequest(1, "b2", "")).orElseThrow();
    assertThat(m.calls.get(1)).containsExactly(ChatTurn.user("b2"));
    assertThat(again.files()).containsOnlyKeys("src/main/java/a/B.java");
  }
}
