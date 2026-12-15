package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.privacy.PiiDdl;
import io.github.drsmin.sysmri.core.privacy.Privacy;
import io.github.drsmin.sysmri.core.privacy.PrivacyMaps;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.security.Sast;
import io.github.drsmin.sysmri.core.security.SastMaps;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code sysmri sast}(D-119)·{@code sysmri privacy}(D-120, 개인정보 흐름 — {@code --kind}·원문 밖 {@code
 * --ddl} 더 받음)·{@code sysmri batch}(D-121, 배치·스케줄 — {@code --batch-history})·{@code sysmri
 * infra}(D-122)·{@code sysmri quality}(D-123, 코드 품질 — {@code --coverage})·{@code sysmri
 * contrib}(D-127, 담당자·지식 분포 — {@link ContribCommand}): 코드 보안 점검 소견만 따로 낸다(결과서 "코드 보안 점검" 장·MCP
 * {@code code_security} 와 같은 값). 형식은 {@code --out} 확장자(md·xlsx·json), 없으면 표준 출력에 md. 거르기는 {@code
 * --rule}·{@code --level}·{@code --certainty}·{@code --q}. {@code --fail-on-high} 면 높음 소견이 하나라도 있을
 * 때 종료 코드 3(빌드 파이프라인 문턱).
 */
final class SastCommand {

  /** 높음 소견이 있을 때 종료 코드. */
  static final int HIGH_EXIT = 3;

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  SastCommand(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  /**
   * SQL 튜닝 LLM 옵션에 {@code --kind}(privacy·size)·{@code --type}(size, D-128)을 더한다(SysmriCli 800줄
   * 상한).
   */
  static java.util.Set<String> with(java.util.Set<String> options) {
    java.util.Set<String> all = new java.util.HashSet<>(SqlTuningLlm.with(options));
    all.addAll(java.util.List.of("kind", "type"));
    all.addAll(ExternalSast.OPTIONS);
    return java.util.Set.copyOf(all);
  }

  /** 낼 것: 답(json)·표(md·xlsx)·중요도별 수·제목·표준 오류 한 줄. */
  record Report(
      Map<String, Object> answer,
      List<Sheet> sheets,
      Map<String, Long> levels,
      String title,
      String summary) {}

  int run(Args a) throws IOException {
    Report r = report(loader.load(a), a);
    String file = a.get("out");
    String format = a.get("format", file == null ? (a.flag("json") ? "json" : "md") : ext(file));
    byte[] body =
        switch (format) {
          case "json" -> Json.write(r.answer()).getBytes(StandardCharsets.UTF_8);
          case "md", "markdown" ->
              SheetWriters.markdown(r.title(), r.sheets()).getBytes(StandardCharsets.UTF_8);
          case "xlsx" -> {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            SheetWriters.xlsx(r.sheets(), buf);
            yield buf.toByteArray();
          }
          default -> throw new CliException("--format 은 md·xlsx·json 중 하나: " + format);
        };
    if (file == null) {
      out.write(body);
      out.flush();
    } else {
      Files.write(Path.of(file), body);
      err.println("저장: " + file);
    }
    err.println(r.summary());
    return a.flag("fail-on-high") && r.levels().getOrDefault("높음", 0L) > 0 ? HIGH_EXIT : 0;
  }

  private static Report report(CodeGraph g, Args a) throws IOException {
    try {
      return switch (a.command) {
        case "privacy" -> privacy(g, a);
        case "batch" -> batch(g, a);
        case "infra" -> infra(g, a);
        case "quality" -> quality(g, a);
        case "contrib" -> ContribCommand.report(g, a);
        case "size" -> size(g, a);
        default -> sast(g, a);
      };
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  private static Report sast(CodeGraph g, Args a) {
    Sast s = Sast.of(g, MriReportCommand.criteria(a).sast());
    Map<String, Object> answer =
        SastMaps.answer(
            s,
            new SastMaps.Filter(
                a.get("rule"), a.get("level"), a.get("certainty"), a.get("q"), a.get("tool")),
            limit(a));
    return new Report(
        answer,
        SastMaps.sheets(s),
        s.byLevel(),
        "코드 보안 점검",
        "점검 파일 "
            + s.files()
            + "개 "
            + s.scanned()
            + " · 소견 "
            + s.findings().size()
            + "건 "
            + s.byLevel()
            + (s.hasTools() ? " · 도구별 " + s.byTool() + " · " + ExternalSast.summary(s) : "")
            + (s.scannedAny() ? "" : " · 코드 보안 점검(D-119) 전 스냅샷이라 매퍼 ${} 만 봤다"));
  }

  /** {@code sysmri privacy}(D-120): {@code --kind}·원문 밖 {@code --ddl} 도 받는다. */
  private static Report privacy(CodeGraph g, Args a) {
    Privacy p =
        Privacy.of(
            g,
            MriReportCommand.criteria(a).privacy(),
            a.get("ddl") == null ? Map.of() : PiiDdl.load(SqlTuningCommand.paths(a.get("ddl"))));
    Map<String, Object> answer =
        PrivacyMaps.answer(
            p,
            new PrivacyMaps.Filter(
                a.get("rule"), a.get("kind"), a.get("level"), a.get("certainty"), a.get("q")),
            limit(a));
    return new Report(
        answer,
        PrivacyMaps.sheets(p),
        p.byLevel(),
        "개인정보 흐름",
        "개인정보 컬럼 "
            + p.columns().size()
            + "개 · 읽는 곳 "
            + p.exposures().size()
            + "곳 · 소견 "
            + p.findings().size()
            + "건 "
            + p.byLevel()
            + (p.scannedAny() ? "" : " · 개인정보 흐름 점검(D-120) 전 스냅샷이라 SQL·DDL 컬럼 흐름만 봤다"));
  }

  /** {@code sysmri batch}(D-121): {@code --batch-history} 실행 이력 CSV 를 겹친다. */
  private static Report batch(CodeGraph g, Args a) throws IOException {
    io.github.drsmin.sysmri.core.batch.Batch b =
        io.github.drsmin.sysmri.core.batch.Batch.of(
            g, MriReportCommand.criteria(a).batch(), history(a));
    Map<String, Object> answer =
        io.github.drsmin.sysmri.core.batch.BatchMaps.answer(
            b,
            new io.github.drsmin.sysmri.core.batch.BatchMaps.Filter(
                a.get("rule"), a.get("level"), a.get("certainty"), a.get("q")),
            limit(a));
    return new Report(
        answer,
        io.github.drsmin.sysmri.core.batch.BatchMaps.sheets(b),
        b.byLevel(),
        "배치·스케줄",
        "배치 작업 "
            + b.jobs().size()
            + "개(시각 앎 "
            + b.scheduled()
            + ") · 선후 관계 "
            + b.links().size()
            + "쌍 · 소견 "
            + b.findings().size()
            + "건 "
            + b.byLevel()
            + (b.historyRuns() > 0 ? " · 실행 이력 " + b.historyRuns() + "건" : "")
            + (b.historyUnmatched().isEmpty() ? "" : " · 이력에만 있는 작업 " + b.historyUnmatched()));
  }

  /** {@code sysmri infra}(D-122): 인프라·설정 위험값. */
  private static Report infra(CodeGraph g, Args a) throws IOException {
    io.github.drsmin.sysmri.core.infra.Infra in =
        io.github.drsmin.sysmri.core.infra.Infra.of(
            g, io.github.drsmin.sysmri.core.infra.InfraConfig.of(MriReportCommand.criteria(a)));
    Map<String, Object> answer =
        io.github.drsmin.sysmri.core.infra.InfraMaps.answer(
            in,
            new io.github.drsmin.sysmri.core.infra.InfraMaps.Filter(
                a.get("rule"), a.get("level"), a.get("certainty"), a.get("q")),
            limit(a));
    return new Report(
        answer,
        io.github.drsmin.sysmri.core.infra.InfraMaps.sheets(in),
        in.byLevel(),
        "인프라·설정",
        "인프라 사실 "
            + in.items().size()
            + "개(컨테이너 "
            + in.of(io.github.drsmin.sysmri.core.infra.Infra.CONTAINERS).size()
            + " · 커넥션 풀 "
            + in.of(io.github.drsmin.sysmri.core.infra.InfraFact.K_POOL).size()
            + ") · 소견 "
            + in.findings().size()
            + "건 "
            + in.byLevel()
            + (in.skipped() > 0 ? " · 뺀 프로필·시험 설정 " + in.skipped() + "개" : ""));
  }

  /** {@code sysmri quality}(D-123): 코드 품질·테스트, {@code --coverage} 면 실측. */
  private static Report quality(CodeGraph g, Args a) throws IOException {
    io.github.drsmin.sysmri.core.quality.Quality q =
        io.github.drsmin.sysmri.core.quality.Quality.of(
            g,
            io.github.drsmin.sysmri.core.quality.QualityConfig.of(MriReportCommand.criteria(a)),
            coverage(a));
    Map<String, Object> answer =
        io.github.drsmin.sysmri.core.quality.QualityMaps.answer(
            q,
            new io.github.drsmin.sysmri.core.quality.QualityMaps.Filter(
                a.get("rule"), a.get("level"), a.get("certainty"), a.get("q")),
            limit(a));
    return new Report(
        answer,
        io.github.drsmin.sysmri.core.quality.QualityMaps.sheets(q),
        q.byLevel(),
        "코드 품질·테스트",
        "소스 파일 "
            + q.summary().files()
            + "개(시험 "
            + q.summary().testFiles()
            + ") · 거래 처리 메서드 "
            + q.transactions().size()
            + "개 중 시험 닿음 "
            + q.testedTransactions()
            + " · 중복 "
            + q.summary().dupBlocks()
            + "곳 · 소견 "
            + q.findings().size()
            + "건 "
            + q.byLevel()
            + (q.measured() ? " · 커버리지 " + q.coverage() : "")
            + (q.empty() ? " · 코드 품질 분석(D-123) 전 스냅샷이라 사실이 없다" : ""));
  }

  /** {@code sysmri size}(D-128): 시스템 규모 — 소스량·기능 수·기능점수 근사. 소견이 없어 --fail-on-high 는 늘 0. */
  private static Report size(CodeGraph g, Args a) {
    io.github.drsmin.sysmri.core.size.Size s =
        io.github.drsmin.sysmri.core.size.Size.of(
            g, io.github.drsmin.sysmri.core.size.SizeConfig.of(MriReportCommand.criteria(a)));
    io.github.drsmin.sysmri.core.size.SizeCount c =
        s.total(io.github.drsmin.sysmri.core.size.SizeFact.MAIN);
    return new Report(
        io.github.drsmin.sysmri.core.size.SizeMaps.answer(
            s,
            new io.github.drsmin.sysmri.core.size.SizeMaps.Filter(
                a.get("kind"), a.get("type"), a.get("q")),
            limit(a)),
        io.github.drsmin.sysmri.core.size.SizeMaps.sheets(s),
        Map.of(),
        "시스템 규모",
        "업무 파일 "
            + s.files(io.github.drsmin.sysmri.core.size.SizeFact.MAIN)
            + "개 · 코드 "
            + c.code()
            + "줄 · 주석 "
            + c.comment()
            + "줄 · 처리 단위 "
            + s.units().size()
            + " · 테이블 "
            + s.data().size()
            + " · 약 "
            + s.fp()
            + " FP(추정) · "
            + io.github.drsmin.sysmri.core.size.SizeMaps.cost(s)
            + (s.scanned() ? "" : " · 규모 측정(D-128) 전 스냅샷이라 줄 수가 없다"));
  }

  /** {@code --coverage jacoco.xml,lcov.info}(D-123). 없으면 빈 것. */
  static io.github.drsmin.sysmri.core.quality.QualityCoverage coverage(Args a) throws IOException {
    String c = a.get("coverage");
    if (c == null) {
      return io.github.drsmin.sysmri.core.quality.QualityCoverage.none();
    }
    try {
      return io.github.drsmin.sysmri.core.quality.QualityCoverage.load(SqlTuningCommand.paths(c));
    } catch (java.nio.file.NoSuchFileException e) {
      throw new CliException("커버리지 보고서가 없다: " + e.getFile());
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** {@code --batch-history a.csv,b.csv}(D-121). 없으면 빈 이력. */
  static io.github.drsmin.sysmri.core.batch.BatchHistory history(Args a) throws IOException {
    String h = a.get("batch-history");
    if (h == null) {
      return io.github.drsmin.sysmri.core.batch.BatchHistory.none();
    }
    try {
      return io.github.drsmin.sysmri.core.batch.BatchHistory.load(SqlTuningCommand.paths(h));
    } catch (java.nio.file.NoSuchFileException e) {
      throw new CliException("실행 이력 파일이 없다: " + e.getFile());
    }
  }

  private static int limit(Args a) {
    return a.intValue("limit", Integer.MAX_VALUE);
  }

  private static String ext(String file) {
    int dot = file.lastIndexOf('.');
    return dot < 0 ? "md" : file.substring(dot + 1).toLowerCase(Locale.ROOT);
  }
}
