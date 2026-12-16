package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.difficulty.DifficultySheets;
import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.ResultMaps;
import io.github.drsmin.sysmri.core.report.ImpactReport;
import io.github.drsmin.sysmri.core.report.ReportMaps;
import io.github.drsmin.sysmri.core.report.ReportSheets;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotReports;
import io.github.drsmin.sysmri.core.text.EnglishTexts;
import io.github.drsmin.sysmri.core.tuning.SqlTuningMaps;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 변경 영향도 리포트·CRUD 매트릭스·현대화 난이도 API(FR-36·103·104·114, D-024·D-025). 계산은 core {@link
 * SnapshotReports}, 모양은 {@link ReportMaps}· {@link ResultMaps#crud} — MCP {@code
 * change_impact}·{@code crud_matrix} 와 같은 답. 내보내기는 같은 표({@link ReportSheets})를
 * Markdown·HTML·xlsx·CSV 로 쓴다.
 */
@RestController
@RequestMapping("/api")
class ReportController {

  private static final QueryOptions WIDE = new QueryOptions(10, Confidence.LOW, 100_000, Set.of());

  private final WebSystems systems;

  ReportController(WebSystems systems) {
    this.systems = systems;
  }

  /** 이 요청이 고른 시스템의 스냅샷(D-091). */
  private SnapshotContext ctx() {
    return systems.current();
  }

  /** 리포트(JSON). {@code change} 를 여러 번, 또는 {@code base}(·{@code head}). */
  @GetMapping("/impact-report")
  Map<String, Object> report(
      @RequestParam(required = false) List<String> change,
      @RequestParam(required = false) String base,
      @RequestParam(required = false) String head,
      @RequestParam(defaultValue = "low") String minConfidence,
      @RequestParam(defaultValue = "200") int limit) {
    return NodeSummaries.attach(
        ctx(),
        ReportMaps.report(
            build(change, base, head, minConfidence), Math.max(1, Math.min(limit, 500))));
  }

  /** 리포트 파일: {@code format} = md·html·xlsx. */
  @GetMapping("/impact-report/export")
  ResponseEntity<byte[]> exportReport(
      @RequestParam(required = false) List<String> change,
      @RequestParam(required = false) String base,
      @RequestParam(required = false) String head,
      @RequestParam(defaultValue = "low") String minConfidence,
      @RequestParam(defaultValue = "html") String format) {
    ImpactReport r = build(change, base, head, minConfidence);
    return file("impact-report", "변경 영향도 리포트", ReportSheets.of(r), format, 0);
  }

  /** CRUD 매트릭스(JSON). {@code table} 이면 그 테이블만, {@code columns} 면 컬럼 드릴다운. */
  @GetMapping("/crud-matrix")
  Map<String, Object> crud(
      @RequestParam(required = false) String table,
      @RequestParam(defaultValue = "false") boolean columns,
      @RequestParam(defaultValue = "low") String minConfidence) {
    return ResultMaps.crud(matrix(minConfidence).onlyTable(table), columns);
  }

  /**
   * CRUD 매트릭스 파일: {@code format} = xlsx·csv·md·html. csv 는 {@code rows}(screens·transactions) 한 장.
   */
  @GetMapping("/crud-matrix/export")
  ResponseEntity<byte[]> exportCrud(
      @RequestParam(defaultValue = "xlsx") String format,
      @RequestParam(defaultValue = "screens") String rows,
      @RequestParam(defaultValue = "low") String minConfidence) {
    List<Sheet> sheets = ReportSheets.of(matrix(minConfidence));
    return file("crud-matrix", "CRUD 매트릭스", sheets, format, rows.equals("transactions") ? 1 : 0);
  }

  /**
   * 현대화 난이도(FR-110~114, D-025) — MCP {@code difficulty_scores} 와 같은 인자·같은 답. {@code entry} 면 그 거래의
   * 근거.
   */
  @GetMapping("/difficulty")
  Map<String, Object> difficulty(
      @RequestParam(defaultValue = "transaction") String scope,
      @RequestParam(defaultValue = "easy_first") String order,
      @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) String entry,
      @RequestParam(defaultValue = "false") boolean factors) {
    return SnapshotReports.difficulty(
        ctx(), scope, order, Math.max(1, Math.min(limit, 200)), factors, entry);
  }

  /** 난이도 표 파일: {@code format} = xlsx·csv·md·html. csv 는 {@code scope}(transaction·module) 한 장. */
  @GetMapping("/difficulty/export")
  ResponseEntity<byte[]> exportDifficulty(
      @RequestParam(defaultValue = "xlsx") String format,
      @RequestParam(defaultValue = "transaction") String scope) {
    List<Sheet> sheets = DifficultySheets.of(ctx().difficulty());
    return file("difficulty", "현대화 난이도", sheets, format, scope.equals("module") ? 1 : 0);
  }

  /**
   * SQL 튜닝 포인트(D-102) — MCP {@code sql_tuning} 과 같은 인자·같은 답. 실측 파일·중요도는 띄울 때 {@code
   * --sql-stats}·{@code --criteria}.
   */
  @GetMapping("/sql-tuning")
  Map<String, Object> sqlTuning(
      @RequestParam(required = false) String rule,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String certainty,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "100") int limit) {
    return SnapshotReports.sqlTuningAnswer(
        ctx(), rule, level, certainty, q, Math.max(1, Math.min(limit, 1000)));
  }

  /** SQL 튜닝 소견 파일: {@code format} = xlsx·csv·md·html. csv 는 소견 한 장. */
  @GetMapping("/sql-tuning/export")
  ResponseEntity<byte[]> exportSqlTuning(@RequestParam(defaultValue = "xlsx") String format) {
    return file("sql-tuning", "SQL 튜닝 포인트", SqlTuningMaps.sheets(ctx().sqlTuning()), format, 0);
  }

  /** 코드 보안 점검(D-119) — MCP {@code code_security} 와 같은 인자·같은 답. 중요도는 띄울 때 {@code --criteria}. */
  @GetMapping("/sast")
  Map<String, Object> sast(
      @RequestParam(required = false) String rule,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String certainty,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String tool,
      @RequestParam(defaultValue = "100") int limit) {
    return SnapshotReports.sastAnswer(
        ctx(),
        new io.github.drsmin.sysmri.core.security.SastMaps.Filter(rule, level, certainty, q, tool),
        Math.max(1, Math.min(limit, 1000)));
  }

  /** 코드 보안 소견 파일: {@code format} = xlsx·csv·md·html. */
  @GetMapping("/sast/export")
  ResponseEntity<byte[]> exportSast(@RequestParam(defaultValue = "xlsx") String format) {
    return file(
        "sast",
        "코드 보안 점검",
        io.github.drsmin.sysmri.core.security.SastMaps.sheets(SnapshotReports.sast(ctx())),
        format,
        0);
  }

  /** 배치·스케줄(D-121) — MCP {@code batch_schedule} 와 같은 인자·같은 답. */
  @GetMapping("/batch")
  Map<String, Object> batch(
      @RequestParam(required = false) String rule,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String certainty,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "100") int limit) {
    return SnapshotReports.batchAnswer(
        ctx(),
        new io.github.drsmin.sysmri.core.batch.BatchMaps.Filter(rule, level, certainty, q),
        Math.max(1, Math.min(limit, 1000)));
  }

  /** 배치·스케줄 파일: {@code format} = xlsx·csv·md·html. */
  @GetMapping("/batch/export")
  ResponseEntity<byte[]> exportBatch(@RequestParam(defaultValue = "xlsx") String format) {
    return file(
        "batch",
        "배치·스케줄",
        io.github.drsmin.sysmri.core.batch.BatchMaps.sheets(SnapshotReports.batch(ctx())),
        format,
        0);
  }

  /** 인프라·설정(D-122) — MCP {@code infra_config} 와 같은 인자·같은 답. */
  @GetMapping("/infra")
  Map<String, Object> infra(
      @RequestParam(required = false) String rule,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String certainty,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "100") int limit) {
    return SnapshotReports.infraAnswer(
        ctx(),
        new io.github.drsmin.sysmri.core.infra.InfraMaps.Filter(rule, level, certainty, q),
        Math.max(1, Math.min(limit, 1000)));
  }

  /** 인프라·설정 파일: {@code format} = xlsx·csv·md·html. */
  @GetMapping("/infra/export")
  ResponseEntity<byte[]> exportInfra(@RequestParam(defaultValue = "xlsx") String format) {
    return file(
        "infra",
        "인프라·설정",
        io.github.drsmin.sysmri.core.infra.InfraMaps.sheets(SnapshotReports.infra(ctx())),
        format,
        0);
  }

  /** 시스템 규모(D-128) — MCP {@code system_size} 와 같은 인자·같은 답. */
  @GetMapping("/size")
  Map<String, Object> size(
      @RequestParam(required = false) String kind,
      @RequestParam(required = false) String type,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "100") int limit) {
    return SnapshotReports.sizeAnswer(
        ctx(),
        new io.github.drsmin.sysmri.core.size.SizeMaps.Filter(kind, type, q),
        Math.max(1, Math.min(limit, 1000)));
  }

  /** 시스템 규모 파일: {@code format} = xlsx·csv·md·html. */
  @GetMapping("/size/export")
  ResponseEntity<byte[]> exportSize(@RequestParam(defaultValue = "xlsx") String format) {
    return file(
        "size",
        "시스템 규모",
        io.github.drsmin.sysmri.core.size.SizeMaps.sheets(SnapshotReports.size(ctx())),
        format,
        0);
  }

  /** 코드 품질·테스트(D-123) — MCP {@code code_quality} 와 같은 인자·같은 답. */
  @GetMapping("/quality")
  Map<String, Object> quality(
      @RequestParam(required = false) String rule,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String certainty,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "100") int limit) {
    return SnapshotReports.qualityAnswer(
        ctx(),
        new io.github.drsmin.sysmri.core.quality.QualityMaps.Filter(rule, level, certainty, q),
        Math.max(1, Math.min(limit, 1000)));
  }

  /** 코드 품질·테스트 파일: {@code format} = xlsx·csv·md·html. */
  @GetMapping("/quality/export")
  ResponseEntity<byte[]> exportQuality(@RequestParam(defaultValue = "xlsx") String format) {
    return file(
        "quality",
        "코드 품질·테스트",
        io.github.drsmin.sysmri.core.quality.QualityMaps.sheets(SnapshotReports.quality(ctx())),
        format,
        0);
  }

  /**
   * 담당자·지식 분포(D-127) — MCP {@code code_ownership} 과 같은 인자·같은 답. 인자:
   * rule·level·certainty·q·limit(100), 사람별 기여 요약(D-138) from·to·aliases('별칭 = 대표 이름' 줄).
   */
  @GetMapping("/contrib")
  Map<String, Object> contrib(@RequestParam Map<String, String> p) {
    int limit = Integer.parseInt(p.getOrDefault("limit", "100").strip());
    return SnapshotReports.contribAnswer(
        ctx(),
        new io.github.drsmin.sysmri.core.contrib.ContribMaps.Filter(
            p.get("rule"), p.get("level"), p.get("certainty"), p.get("q")),
        Math.max(1, Math.min(limit, 1000)),
        contribPeriod(p.get("from"), p.get("to")),
        io.github.drsmin.sysmri.core.contrib.ContribAuthors.lines(p.get("aliases")));
  }

  /** 기간을 하나도 안 주면 띄울 때 기간(--period) 그대로(D-138). */
  private static io.github.drsmin.sysmri.core.contrib.ContribPeriod contribPeriod(
      String from, String to) {
    boolean none = (from == null || from.isBlank()) && (to == null || to.isBlank());
    return none ? null : io.github.drsmin.sysmri.core.contrib.ContribPeriod.of(from, to);
  }

  /** 담당자·지식 분포 파일: {@code format} = xlsx·csv·md·html. 기간·별칭은 화면과 같게(D-138). */
  @GetMapping("/contrib/export")
  ResponseEntity<byte[]> exportContrib(
      @RequestParam(defaultValue = "xlsx") String format,
      @RequestParam(required = false) String from,
      @RequestParam(required = false) String to,
      @RequestParam(required = false) String aliases) {
    io.github.drsmin.sysmri.core.contrib.Contrib c =
        SnapshotReports.contrib(
            ctx(),
            contribPeriod(from, to),
            io.github.drsmin.sysmri.core.contrib.ContribAuthors.lines(aliases));
    return file(
        "contrib",
        "담당자·지식 분포",
        io.github.drsmin.sysmri.core.contrib.ContribMaps.sheets(c),
        format,
        0);
  }

  /** 개인정보 흐름(D-120) — MCP {@code privacy_flow} 와 같은 인자·같은 답. */
  @GetMapping("/privacy")
  Map<String, Object> privacy(
      @RequestParam(required = false) String rule,
      @RequestParam(required = false) String kind,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String certainty,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "100") int limit) {
    return SnapshotReports.privacyAnswer(
        ctx(),
        new io.github.drsmin.sysmri.core.privacy.PrivacyMaps.Filter(
            rule, kind, level, certainty, q),
        Math.max(1, Math.min(limit, 1000)));
  }

  /** 개인정보 흐름 파일: {@code format} = xlsx·csv·md·html. */
  @GetMapping("/privacy/export")
  ResponseEntity<byte[]> exportPrivacy(@RequestParam(defaultValue = "xlsx") String format) {
    return file(
        "privacy",
        "개인정보 흐름",
        io.github.drsmin.sysmri.core.privacy.PrivacyMaps.sheets(SnapshotReports.privacy(ctx())),
        format,
        0);
  }

  @ExceptionHandler(UncheckedIOException.class)
  ResponseEntity<Map<String, Object>> failed(UncheckedIOException e) {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
        .body(Map.of("error", e.getMessage()));
  }

  private ImpactReport build(List<String> change, String base, String head, String minConfidence) {
    List<String> specs =
        change == null ? List.of() : change.stream().filter(s -> !s.isBlank()).toList();
    return SnapshotReports.report(
        ctx(), specs, base, head, WIDE.withMinConfidence(confidence(minConfidence)));
  }

  private CrudMatrix matrix(String minConfidence) {
    return SnapshotReports.crud(ctx(), WIDE.withMinConfidence(confidence(minConfidence)));
  }

  private static Confidence confidence(String v) {
    try {
      return Confidence.parse(v);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("minConfidence 는 low·medium·high 중 하나: " + v, e);
    }
  }

  private static ResponseEntity<byte[]> file(
      String name, String ko, List<Sheet> koSheets, String format, int csvSheet) {
    boolean en = english();
    String title = en ? MriEnglish.exported(ko) : ko;
    List<Sheet> sheets = en ? MriEnglish.exported(koSheets) : koSheets;
    return MriEnglish.render(en, () -> write(name, title, sheets, format, csvSheet));
  }

  /** 이 요청이 영어 판을 원하나({@code ?lang=en}, 없으면 Accept-Language) — 웹 화면은 늘 lang 을 붙인다. */
  private static boolean english() {
    if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) {
      HttpServletRequest r = a.getRequest();
      return EnglishTexts.wantsEnglish(r.getParameter("lang"), r.getHeader("Accept-Language"));
    }
    return false;
  }

  private static ResponseEntity<byte[]> write(
      String name, String title, List<Sheet> sheets, String format, int csvSheet) {
    byte[] body;
    MediaType type;
    String ext;
    switch (format) {
      case "md" -> {
        body = SheetWriters.markdown(title, sheets).getBytes(StandardCharsets.UTF_8);
        type = new MediaType("text", "markdown", StandardCharsets.UTF_8);
        ext = "md";
      }
      case "html" -> {
        body = SheetWriters.html(title, sheets).getBytes(StandardCharsets.UTF_8);
        type = new MediaType("text", "html", StandardCharsets.UTF_8);
        ext = "html";
      }
      case "csv" -> {
        body =
            SheetWriters.csv(sheets.get(Math.min(csvSheet, sheets.size() - 1)))
                .getBytes(StandardCharsets.UTF_8);
        type = new MediaType("text", "csv", StandardCharsets.UTF_8);
        ext = "csv";
      }
      case "xlsx" -> {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try {
          SheetWriters.xlsx(sheets, buf);
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
        body = buf.toByteArray();
        type =
            MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        ext = "xlsx";
      }
      default -> throw new IllegalArgumentException("format 은 md·html·xlsx·csv 중 하나: " + format);
    }
    HttpHeaders h = new HttpHeaders();
    h.setContentType(type);
    h.setContentDisposition(
        ContentDisposition.attachment().filename(name + "." + ext, StandardCharsets.UTF_8).build());
    return new ResponseEntity<>(body, h, HttpStatus.OK);
  }
}
