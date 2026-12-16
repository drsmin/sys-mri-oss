package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.sqlfix.SqlSuggestionMaps;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.tuning.SqlSchema;
import io.github.drsmin.sysmri.core.tuning.SqlStats;
import io.github.drsmin.sysmri.core.tuning.SqlTuning;
import io.github.drsmin.sysmri.core.tuning.SqlTuningMaps;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * {@code sysmri sql-tuning}(D-102): 그래프의 SQL 에 튜닝 규칙을 걸어 소견만 따로 낸다(결과서 "SQL 튜닝 포인트" 장과 같은 값). 형식은
 * {@code --out} 확장자(md·xlsx·json), 없으면 표준 출력에 md. {@code --sql-stats} 로 실측 파일을, {@code --criteria}
 * 로 중요도를 바꾼다. 거르기는 {@code --rule}·{@code --level}·{@code --certainty}·{@code --q}(MCP {@code
 * sql_tuning} 과 같은 인자).
 */
final class SqlTuningCommand {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  SqlTuningCommand(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  /** {@code --sql-stats a,b}. 없으면 빈 실측. 형식 오류는 파일:줄 과 함께 입력 오류. */
  static SqlStats stats(Args a) {
    if (a.get("sql-stats") == null) {
      return SqlStats.none();
    }
    List<Path> files =
        Arrays.stream(a.get("sql-stats").split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .map(Path::of)
            .toList();
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("SQL 실측 파일이 없다: " + f);
      }
    }
    try {
      return SqlStats.load(files);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** {@code --ddl a.sql,폴더}(D-103). 없으면 빈 것. */
  static SqlSchema schema(Args a) {
    if (a.get("ddl") == null) {
      return SqlSchema.none();
    }
    List<Path> paths = paths(a.get("ddl"));
    for (Path f : paths) {
      if (!Files.exists(f)) {
        throw new CliException("DDL 파일·폴더가 없다: " + f);
      }
    }
    SqlSchema s = SqlSchema.load(paths);
    if (s.isEmpty()) {
      throw new CliException("DDL 에서 CREATE TABLE·CREATE INDEX 를 하나도 못 읽었다: " + a.get("ddl"));
    }
    return s;
  }

  static List<Path> paths(String csv) {
    return Arrays.stream(csv.split(","))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .map(Path::of)
        .toList();
  }

  /**
   * 결과서에 SQL 튜닝 장을 넣나(D-106): 기본으로 넣고 {@code --no-sql-tuning} 일 때만 뺀다. SQL 이 하나도 없는 시스템은 장이 생기지
   * 않는다({@link io.github.drsmin.sysmri.core.mri.MriInput#withSqlTuning}). {@code --sql-tuning} 은 예전
   * 명령과 맞추려고 받기만 한다.
   */
  static boolean inReport(Args a) {
    return !a.flag("no-sql-tuning");
  }

  /** 그래프 하나의 소견(결과서와 같은 CRUD 매트릭스·기준). */
  static SqlTuning of(Args a, CodeGraph g, CrudMatrix crud) {
    return SqlTuning.of(g, crud, stats(a), schema(a), MriReportCommand.criteria(a).sqlTuning());
  }

  int run(Args a) throws IOException {
    CodeGraph g = loader.load(a);
    SqlTuning t = of(a, g, CrudMatrix.of(new GraphQuery(g), MriReports.CRUD_OPTIONS));
    Map<String, Object> answer;
    try {
      answer =
          SqlTuningMaps.answer(
              t,
              a.get("rule"),
              a.get("level"),
              a.get("certainty"),
              a.get("q"),
              a.intValue("limit", Integer.MAX_VALUE));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    SqlTuningLlm.Result llm = SqlTuningLlm.run(a, g, t, err);
    if (llm != null) {
      answer.put("llm", SqlSuggestionMaps.answer(llm.suggestions(), llm.model(), llm.setup()));
    }
    String file = a.get("out");
    String format = a.get("format", file == null ? (a.flag("json") ? "json" : "md") : ext(file));
    List<Sheet> sheets = new ArrayList<>(SqlTuningMaps.sheets(t));
    boolean en = CliLang.english(a);
    if (llm != null) {
      sheets.add(1, SqlSuggestionMaps.sheet(llm.suggestions(), llm.model(), llm.setup()));
    }
    byte[] body =
        switch (format) {
          case "json" -> Json.write(answer).getBytes(StandardCharsets.UTF_8);
          case "md", "markdown" ->
              MriEnglish.render(
                      en,
                      () ->
                          SheetWriters.markdown(
                              CliLang.text(en, "SQL 튜닝 포인트"), CliLang.sheets(en, sheets)))
                  .getBytes(StandardCharsets.UTF_8);
          case "xlsx" -> {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            SheetWriters.xlsx(CliLang.sheets(en, sheets), buf);
            yield buf.toByteArray();
          }
          default -> throw new CliException("--format 은 md·xlsx·json 중 하나: " + format);
        };
    if (file == null) {
      SastCommand.print(out, body, format);
      out.flush();
    } else {
      Files.write(Path.of(file), body);
      err.println(CliLang.saved(en, file));
    }
    err.println(
        CliLang.text(
                en,
                "SQL "
                    + t.queries()
                    + "개 · 소견 "
                    + t.findings().size()
                    + "건 "
                    + CliLang.levels(en, t.byLevel())
                    + (t.stats().isEmpty()
                        ? ""
                        : " · 실측 " + t.matched() + "행 맞춤, " + t.unmatched().size() + "행 못 맞춤")
                    + (t.ddl().isEmpty() ? "" : " · DDL " + t.ddl()))
            + SqlTuningLlm.summary(llm));
    return 0;
  }

  private static String ext(String file) {
    int dot = file.lastIndexOf('.');
    return dot < 0 ? "md" : file.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
  }
}
