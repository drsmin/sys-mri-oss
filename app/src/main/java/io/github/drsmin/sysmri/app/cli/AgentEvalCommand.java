package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.agent.AgentEval;
import io.github.drsmin.sysmri.core.agent.AgentEvalMaps;
import io.github.drsmin.sysmri.core.agent.AgentEvalSet;
import io.github.drsmin.sysmri.core.agent.AgentTuningConfig;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * {@code sysmri agent-eval}(D-116) — 에이전트 평가 회귀 세트. 원문(--src)은 필요 없다.
 *
 * <ul>
 *   <li>만들기: {@code --agent-trace <기준 트레이스> --out cases.json [--agent 낱말]} — 실제 대화를 케이스로
 *   <li>견주기: {@code --cases cases.json --agent-trace <튜닝 뒤 트레이스> [--out 결과.md|.xlsx|.json] [--llm
 *       <id> --llm-model …] [--fail-on-regress]} — 나빠지면 종료 코드 3
 *   <li>다시 돌리는 틀: {@code --runner run_eval.py} — 케이스 입력으로 LangGraph 그래프를 돌려 LangSmith 런 JSON 을 남기는
 *       파이썬 스크립트(메타데이터 {@code eval_case} 를 실어 정확히 맞춘다)
 * </ul>
 */
final class AgentEvalCommand {

  /** 이 명령이 더하는 값 옵션. */
  static final List<String> OPTIONS = List.of("cases", "runner");

  private static final String RUNNER = "/io/github/drsmin/sysmri/app/cli/agent-eval-runner.py";

  private final PrintStream out;
  private final PrintStream err;

  AgentEvalCommand(PrintStream out, PrintStream err) {
    this.out = out;
    this.err = err;
  }

  static Set<String> with(Set<String> options) {
    Set<String> all = new HashSet<>(options);
    all.addAll(OPTIONS);
    return Set.copyOf(all);
  }

  /** 서버용(D-116): {@code --agent-trace} 가 있으면 거기서 뽑은 세트, 없으면 null. */
  static AgentEvalSet set(Args a) throws IOException {
    if (a.get("agent-trace") == null) {
      return null;
    }
    try {
      return AgentEvalSet.extract(
          AgentTuningCommand.traceFiles(a.get("agent-trace")),
          MriReportCommand.criteria(a).agentTuning(),
          "");
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** 서버용: {@code --cases} 와 {@code --agent-trace} 가 둘 다 있으면 견준 결과(LLM 판정 없이), 아니면 null. */
  static AgentEval eval(Args a) throws IOException {
    if (a.get("cases") == null) {
      return null;
    }
    if (a.get("agent-trace") == null) {
      throw new CliException("--cases 는 견줄 트레이스 --agent-trace 와 함께 쓴다");
    }
    try {
      return AgentEval.compare(
          AgentEvalSet.load(Path.of(a.get("cases"))),
          AgentTuningCommand.traceFiles(a.get("agent-trace")),
          MriReportCommand.criteria(a).agentTuning(),
          null);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  int run(Args a) throws IOException {
    AgentTuningConfig cfg = MriReportCommand.criteria(a).agentTuning();
    if (a.get("runner") != null) {
      runner(Path.of(a.get("runner")));
    }
    if (a.get("cases") == null) {
      if (a.get("agent-trace") == null) {
        if (a.get("runner") != null) {
          return 0;
        }
        throw new CliException(
            "agent-eval 은 --agent-trace(세트 만들기) 또는 --cases 와 --agent-trace(견주기)가 필요하다");
      }
      return make(a, cfg);
    }
    if (a.get("agent-trace") == null) {
      if (a.get("runner") != null) {
        return 0;
      }
      throw new CliException("--cases 로 견주려면 튜닝 뒤 다시 돌린 트레이스 --agent-trace 가 필요하다");
    }
    return compare(a, cfg);
  }

  private int make(Args a, AgentTuningConfig cfg) throws IOException {
    AgentEvalSet set;
    try {
      set =
          AgentEvalSet.extract(
              AgentTuningCommand.traceFiles(a.get("agent-trace")), cfg, a.get("agent", ""));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    if (set.cases().isEmpty()) {
      throw new CliException("트레이스에서 사용자 입력이 담긴 실행을 못 찾았다(루트 런 inputs·OTel input.value 가 비었는지 본다)");
    }
    String file = a.get("out");
    if (file == null) {
      out.print(set.toJson());
      out.flush();
    } else if (file.toLowerCase(Locale.ROOT).endsWith(".json")) {
      Files.writeString(Path.of(file), set.toJson(), StandardCharsets.UTF_8);
      err.println("저장: " + file);
    } else {
      throw new CliException("세트 만들기의 --out 은 .json 이어야 한다(사람이 고쳐 다시 읽는 파일): " + file);
    }
    err.println("평가 세트: " + AgentEvalMaps.summary(set));
    return 0;
  }

  private int compare(Args a, AgentTuningConfig cfg) throws IOException {
    Path casesFile = Path.of(a.get("cases"));
    if (!Files.isRegularFile(casesFile)) {
      throw new CliException("평가 세트 파일이 없다: " + casesFile);
    }
    AgentEval e;
    try {
      e =
          AgentEval.compare(
              AgentEvalSet.load(casesFile),
              AgentTuningCommand.traceFiles(a.get("agent-trace")),
              cfg,
              AgentEvalLlm.open(a));
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
    String file = a.get("out");
    String format = a.get("format", file == null ? (a.flag("json") ? "json" : "md") : ext(file));
    byte[] body =
        switch (format) {
          case "json" ->
              Json.write(AgentEvalMaps.answer(e, a.get("level"), Integer.MAX_VALUE))
                  .getBytes(StandardCharsets.UTF_8);
          case "md", "markdown" ->
              SheetWriters.markdown("에이전트 평가 회귀", AgentEvalMaps.sheets(e))
                  .getBytes(StandardCharsets.UTF_8);
          case "xlsx" -> {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            SheetWriters.xlsx(AgentEvalMaps.sheets(e), buf);
            yield buf.toByteArray();
          }
          default -> throw new CliException("--format 은 md·xlsx·json 중 하나: " + format);
        };
    if (file == null) {
      SastCommand.print(out, body, format);
      out.flush();
    } else {
      Files.write(Path.of(file), body);
      err.println("저장: " + file);
    }
    err.println("평가 회귀: " + AgentEvalMaps.summary(e));
    return a.flag("fail-on-regress") && e.regressed() ? 3 : 0;
  }

  private void runner(Path to) throws IOException {
    try (InputStream in = AgentEvalCommand.class.getResourceAsStream(RUNNER)) {
      if (in == null) {
        throw new IllegalStateException("틀 자원이 없다: " + RUNNER);
      }
      Files.write(to, in.readAllBytes());
    }
    err.println("다시 돌리는 틀: " + to + " (python " + to.getFileName() + " --help)");
  }

  private static String ext(String file) {
    int dot = file.lastIndexOf('.');
    return dot < 0 ? "md" : file.substring(dot + 1).toLowerCase(Locale.ROOT);
  }
}
