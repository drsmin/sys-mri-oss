package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code sysmri agent-eval}(D-116): 세트 만들기 → 견주기(LLM 판정·종료 코드) → 다시 돌리는 틀. */
class AgentEvalCommandTest {

  @TempDir Path dir;

  private static String trace(String id, String answer, String tool) {
    return "[{\"id\":\""
        + id
        + "\",\"trace_id\":\""
        + id
        + "\",\"name\":\"teller\",\"run_type\":\"chain\",\"start_time\":\"2026-12-05T01:00:00Z\","
        + "\"end_time\":\"2026-12-05T01:00:05Z\",\"extra\":{\"metadata\":{\"thread_id\":\"t1\"}},"
        + "\"inputs\":{\"messages\":[{\"role\":\"user\",\"content\":\"환전 수수료가 얼마인가요?\"}]},"
        + "\"outputs\":{\"messages\":[{\"type\":\"ai\",\"content\":\""
        + answer
        + "\"}]}},"
        + "{\"id\":\""
        + id
        + "-m\",\"trace_id\":\""
        + id
        + "\",\"parent_run_id\":\""
        + id
        + "\",\"name\":\"ChatOpenAI\",\"run_type\":\"llm\",\"start_time\":\"2026-12-05T01:00:00Z\","
        + "\"end_time\":\"2026-12-05T01:00:03Z\",\"extra\":{\"metadata\":{\"ls_model_name\":\"gpt-4o-mini\"}},"
        + "\"prompt_tokens\":500,\"completion_tokens\":50},"
        + "{\"id\":\""
        + id
        + "-t\",\"trace_id\":\""
        + id
        + "\",\"parent_run_id\":\""
        + id
        + "\",\"name\":\""
        + tool
        + "\",\"run_type\":\"tool\",\"start_time\":\"2026-12-05T01:00:03Z\","
        + "\"end_time\":\"2026-12-05T01:00:04Z\"}]";
  }

  private Path write(String name, String text) throws IOException {
    Path p = dir.resolve(name);
    Files.writeString(p, text, StandardCharsets.UTF_8);
    return p;
  }

  @Test
  void 세트를_만들고_다시_돌린_트레이스와_견준다() throws IOException {
    Path base = write("base.json", trace("b", "환전 수수료는 통화별로 1.75% 이며 우대율을 적용할 수 있습니다.", "fx_rate"));
    Path cases = dir.resolve("cases.json");
    CliHarness make = CliHarness.withInput("");
    assertThat(make.run("agent-eval", "--agent-trace", base.toString(), "--out", cases.toString()))
        .isEqualTo(0);
    assertThat(Files.readString(cases)).contains("sysmri-eval/1", "환전 수수료가 얼마인가요?", "fx_rate");
    assertThat(make.err()).contains("케이스 1건");

    // 같은 실행이면 같음, 종료 코드 0
    CliHarness same = CliHarness.withInput("");
    assertThat(
            same.run(
                "agent-eval",
                "--cases",
                cases.toString(),
                "--agent-trace",
                base.toString(),
                "--fail-on-regress"))
        .isEqualTo(0);
    assertThat(same.out()).contains("| c001 | 같음 |");

    // 답이 많이 달라짐 → LLM 판정(시험 어댑터) 나쁨 → 종료 코드 3
    Path after = write("after.json", trace("n", "잘 모르겠습니다. 영업점에 문의하세요.", "fx_rate"));
    Path replies =
        write("judge.txt", "채점 결과: {\"verdict\": \"worse\", \"reason\": \"수수료 값을 빠뜨렸다\"}");
    Path out = dir.resolve("eval.json");
    CliHarness worse = CliHarness.withInput("");
    assertThat(
            worse.run(
                "agent-eval",
                "--cases",
                cases.toString(),
                "--agent-trace",
                after.toString(),
                "--llm",
                "file",
                "--llm-model",
                replies.toString(),
                "--out",
                out.toString(),
                "--fail-on-regress"))
        .isEqualTo(3);
    assertThat(Files.readString(out))
        .contains("\"level\":\"나빠짐\"", "수수료 값을 빠뜨렸다", "\"judge\":\"file\"");
    assertThat(worse.err()).contains("나빠짐 1", "LLM 판정 file");
  }

  @Test
  void 다시_돌리는_틀을_낸다() throws IOException {
    Path runner = dir.resolve("run_eval.py");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("agent-eval", "--runner", runner.toString())).isEqualTo(0);
    assertThat(Files.readString(runner)).contains("eval_case", "sysmri-eval/1", "def build_input");
  }

  @Test
  void 판정_글을_읽는다() throws IOException {
    assertThat(
            AgentEvalLlm.parse("```json\n{\"verdict\":\"same\",\"reason\":\"요점 같음\"}\n```")
                .reason())
        .isEqualTo("요점 같음");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("agent-eval")).isEqualTo(2);
    assertThat(h.err()).contains("--agent-trace");
  }
}
