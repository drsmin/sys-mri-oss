package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.agent.AgentCostMaps;
import io.github.drsmin.sysmri.core.agent.AgentMeasuredMaps;
import io.github.drsmin.sysmri.core.agent.AgentTraces;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.agent.AgentTuningMaps;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * {@code sysmri agent-tuning}(D-108): LLM 에이전트(LangChain·LangGraph) 구조와 튜닝 소견만 따로 낸다(결과서 "에이전트 구조와
 * 튜닝 포인트" 장과 같은 값). 형식은 {@code --out} 확장자(md·xlsx·json), 없으면 표준 출력에 md. 거르기는 {@code --rule}·{@code
 * --level}·{@code --certainty}·{@code --q}(MCP {@code agent_findings} 와 같은 인자). json 은 구조({@code
 * graph})와 소견({@code findings})을 함께 싣는다. {@code --agent-trace}(D-109) 면 실측을 겹치고 json 에 {@code
 * measured}.
 */
final class AgentTuningCommand {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  AgentTuningCommand(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  /**
   * {@code --agent-trace a.json,폴더}(D-109): LangSmith 런·OTLP·Jaeger JSON(JSONL). 폴더면 그 안
   * .json·.jsonl 전부. 없으면 빈 것. 형식 오류는 파일 이름과 함께 입력 오류.
   */
  static AgentTraces traces(Args a) throws IOException {
    if (a.get("agent-trace") == null) {
      return AgentTraces.none();
    }
    List<Path> files = traceFiles(a.get("agent-trace"));
    try {
      return AgentTraces.load(files);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** 쉼표로 가른 트레이스 파일·폴더 → 파일(폴더면 그 안 .json·.jsonl, 이름 순). 하나도 없으면 입력 오류. */
  static List<Path> traceFiles(String csv) throws IOException {
    List<Path> files = new ArrayList<>();
    for (String one : csv.split(",")) {
      if (one.isBlank()) {
        continue;
      }
      Path p = Path.of(one.trim());
      if (Files.isDirectory(p)) {
        try (Stream<Path> s = Files.list(p)) {
          s.filter(f -> f.toString().endsWith(".json") || f.toString().endsWith(".jsonl"))
              .sorted()
              .forEach(files::add);
        }
      } else if (Files.isRegularFile(p)) {
        files.add(p);
      } else {
        throw new CliException("에이전트 트레이스 파일이 없다: " + p);
      }
    }
    if (files.isEmpty()) {
      throw new CliException("에이전트 트레이스 폴더에 .json·.jsonl 파일이 없다: " + csv);
    }
    return files;
  }

  int run(Args a) throws IOException {
    CodeGraph g = loader.load(a);
    AgentTuning t = AgentTuning.of(g, MriReportCommand.criteria(a).agentTuning(), traces(a));
    Map<String, Object> answer = new LinkedHashMap<>();
    try {
      answer.put(
          "findings",
          AgentTuningMaps.answer(
              t,
              a.get("rule"),
              a.get("level"),
              a.get("certainty"),
              a.get("q"),
              a.intValue("limit", Integer.MAX_VALUE)));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    answer.put("graph", AgentTuningMaps.graph(t, a.get("agent")));
    extras(t, answer);
    String file = a.get("out");
    String format = a.get("format", file == null ? (a.flag("json") ? "json" : "md") : ext(file));
    boolean en = CliLang.english(a);
    byte[] body =
        switch (format) {
          case "json" -> Json.write(answer).getBytes(StandardCharsets.UTF_8);
          case "md", "markdown" ->
              MriEnglish.render(
                      en,
                      () ->
                          SheetWriters.markdown(
                              CliLang.text(en, "에이전트 구조와 튜닝 포인트"),
                              CliLang.sheets(en, AgentTuningMaps.sheets(t))))
                  .getBytes(StandardCharsets.UTF_8);
          case "xlsx" -> {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            SheetWriters.xlsx(CliLang.sheets(en, AgentTuningMaps.sheets(t)), buf);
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
    err.println(CliLang.in(a, () -> summary(t)));
    if (!t.measured().cost().isEmpty()) {
      err.println(
          CliLang.in(a, () -> Tr.f("비용 어림: {0}", AgentCostMaps.summary(t.measured().cost()))));
    }
    return 0;
  }

  /** 끝 요약 한 줄(영어 판이면 {@link CliLang#in} 안에서). */
  private static String summary(AgentTuning t) {
    return Tr.f(
            "에이전트 {0}개 · 도구 {1} · 모델 설정 {2} · 프롬프트 {3}",
            t.agents().size(), t.tools().size(), t.models().size(), t.prompts().size())
        + (t.rag().parts().isEmpty() ? "" : Tr.f(" · RAG 부품 {0}", t.rag().parts().size()))
        + Tr.f(" · 소견 {0}건 {1}", t.findings().size(), SastCommand.lv(t.byLevel()))
        + (t.measured().isEmpty()
            ? ""
            : Tr.f(
                " · 트레이스 실행 {0}번 겹침(못 맞춤 {1})",
                t.measured().matchedRuns(), t.measured().unmatchedRuns()));
  }

  /** RAG(D-118)·트레이스 실측·비용(D-109·D-114) — 있을 때만. */
  private static void extras(AgentTuning t, Map<String, Object> answer) {
    if (!t.rag().isEmpty()) {
      answer.put("rag", io.github.drsmin.sysmri.core.agent.AgentRagMaps.answer(t));
    }
    if (!t.measured().isEmpty()) {
      answer.put("measured", AgentMeasuredMaps.answer(t.measured()));
      answer.put("cost", AgentCostMaps.answer(t.measured().cost()));
    }
  }

  private static String ext(String file) {
    int dot = file.lastIndexOf('.');
    return dot < 0 ? "md" : file.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
  }
}
