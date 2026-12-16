package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.ResultMaps;
import io.github.drsmin.sysmri.core.report.ChangeRequest;
import io.github.drsmin.sysmri.core.report.ChangeRequests;
import io.github.drsmin.sysmri.core.report.GitDiff;
import io.github.drsmin.sysmri.core.report.ImpactReport;
import io.github.drsmin.sysmri.core.report.ImpactReports;
import io.github.drsmin.sysmri.core.report.ReportMaps;
import io.github.drsmin.sysmri.core.report.ReportSheets;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code sysmri impact-report}·{@code crud-matrix}(FR-23·100~104, D-024). 계산·표·파일 형식은 모두 core
 * {@code report} 이고 여기서는 입력(변경 인자·목록 파일·git diff)을 모아 출력 형식으로 쓴다.
 */
final class ReportCommands {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  ReportCommands(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    return a.command.equals("crud-matrix") ? crud(a) : report(a);
  }

  private int report(Args a) throws IOException {
    String format = a.get("format", a.flag("json") ? "json" : "text");
    boolean en = CliLang.english(a);
    // 영어 판 글·표는 근거·시나리오 문장도 영어로 만든다(JSON 은 기계 판독이라 한국어, D-151)
    return CliLang.in(en && !format.equals("json"), () -> report(a, format, en));
  }

  private int report(Args a, String format, boolean en) throws IOException {
    CodeGraph g = loader.load(a);
    List<ChangeRequest> reqs = requests(a, g);
    if (reqs.isEmpty()) {
      throw new CliException("변경이 없다: 변경 인자, --changes <목록 파일>, --base <커밋> 중 하나가 필요하다");
    }
    GraphQuery q = new GraphQuery(g);
    PatternClassifier pc = new PatternClassifier(q, PatternCommands.rules(a));
    ImpactReport r = new ImpactReports(q, pc.classifyAll()).build(reqs, options(a), meta(a));
    switch (format) {
      case "json" -> write(a, Json.write(ReportMaps.report(r, a.intValue("limit", 200))) + "\n");
      case "md", "markdown" ->
          write(
              a,
              MriEnglish.render(
                  en,
                  () ->
                      SheetWriters.markdown(
                          CliLang.text(en, title(a)), CliLang.sheets(en, ReportSheets.of(r)))));
      case "html" ->
          write(
              a,
              MriEnglish.render(
                  en,
                  () ->
                      SheetWriters.html(
                          CliLang.text(en, title(a)), CliLang.sheets(en, ReportSheets.of(r)))));
      case "xlsx" -> xlsx(a, CliLang.sheets(en, ReportSheets.of(r)));
      case "text" -> write(a, text(r));
      default -> throw new CliException("--format 은 text·md·html·xlsx·json 중 하나: " + format);
    }
    return r.unresolved().isEmpty() && r.impact().unresolved().isEmpty() ? 0 : 1;
  }

  private int crud(Args a) throws IOException {
    CrudMatrix m = CrudMatrix.of(new GraphQuery(loader.load(a)), options(a));
    String format = a.get("format", a.flag("json") ? "json" : "text");
    boolean en = CliLang.english(a);
    List<Sheet> sheets = CliLang.sheets(en, ReportSheets.of(m));
    String title = CliLang.text(en, "CRUD 매트릭스");
    switch (format) {
      case "json" -> write(a, Json.write(ResultMaps.crud(m, true)) + "\n");
      case "csv" ->
          write(
              a,
              SheetWriters.csv(
                  sheets.get(a.get("rows", "screens").equals("transactions") ? 1 : 0)));
      case "md", "markdown" ->
          write(a, MriEnglish.render(en, () -> SheetWriters.markdown(title, sheets)));
      case "html" -> write(a, MriEnglish.render(en, () -> SheetWriters.html(title, sheets)));
      case "xlsx" -> xlsx(a, sheets);
      case "text" ->
          write(a, MriEnglish.render(en, () -> SheetWriters.markdown(title, sheets.subList(0, 2))));
      default -> throw new CliException("--format 은 text·csv·md·html·xlsx·json 중 하나: " + format);
    }
    return 0;
  }

  /** 변경 인자 + {@code --changes} 파일 줄 + {@code --base/--head} git diff. */
  private List<ChangeRequest> requests(Args a, CodeGraph g) throws IOException {
    List<String> specs = new ArrayList<>(a.positional);
    if (a.get("changes") != null) {
      Path f = Path.of(a.get("changes"));
      if (!Files.isRegularFile(f)) {
        throw new CliException("변경 목록 파일이 없다: " + f);
      }
      for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
        String first = line.split("\t", 2)[0];
        specs.add(first);
      }
    }
    List<ChangeRequest> out = new ArrayList<>(new ChangeRequests(g).resolveAll(specs));
    if (a.get("base") != null) {
      Path repo = Path.of(a.get("repo", a.get("src", ".")));
      String diff = GitDiff.run(repo, a.get("base"), a.get("head"));
      out.addAll(GitDiff.toRequests(g, GitDiff.parse(diff)));
      if (a.get("head") != null && a.get("db") != null) {
        err.println("참고: --db 스냅샷이 " + a.get("head") + " 시점 분석이어야 줄 → 노드가 맞는다");
      }
    } else if (a.get("head") != null) {
      throw new CliException("--head 는 --base 와 함께 쓴다");
    }
    return out;
  }

  private static Map<String, String> meta(Args a) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("시스템", a.get("system", "default"));
    m.put(
        "스냅샷",
        a.get("db") != null
            ? a.get("snapshot", "latest") + " (" + a.get("db") + ")"
            : "--src " + a.get("src"));
    if (a.get("base") != null) {
      m.put("비교", a.get("base") + " → " + a.get("head", "(작업 트리)"));
    }
    m.put(
        "생성",
        ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z", Locale.ROOT)));
    return m;
  }

  private static String title(Args a) {
    return a.get("title", "변경 영향도 리포트");
  }

  private static QueryOptions options(Args a) {
    Confidence min = Confidence.parse(a.get("min-confidence", "low"));
    return new QueryOptions(a.intValue("depth", 10), min, 100_000, Set.of());
  }

  private void write(Args a, String body) throws IOException {
    if (a.get("out") == null) {
      out.print(body);
    } else {
      Files.writeString(Path.of(a.get("out")), body, StandardCharsets.UTF_8);
      err.println(Tr.f("저장: {0}", a.get("out")));
    }
  }

  private void xlsx(Args a, List<Sheet> sheets) throws IOException {
    if (a.get("out") == null) {
      throw new CliException("--format xlsx 는 --out <파일.xlsx> 가 필요하다");
    }
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    SheetWriters.xlsx(sheets, buf);
    Files.write(Path.of(a.get("out")), buf.toByteArray());
    err.println("저장: " + a.get("out"));
  }

  /** 터미널용 요약: 테스트 대상(위험도 순) → 경고. 상세는 md·html·xlsx 로. */
  static String text(ImpactReport r) {
    StringBuilder b = new StringBuilder();
    b.append(Tr.f("변경 {0}건", r.requests().size()));
    for (ChangeRequest c : r.requests()) {
      b.append("\n  [").append(CliLang.v(c.kind().label())).append("] ").append(c.spec());
      b.append(c.resolved() ? "" : "  ⚠ " + Tr.t("추적 불가")).append(" — ").append(c.note());
    }
    b.append("\n\n")
        .append(
            Tr.f(
                "영향: 화면 {0} · 거래 {1} · 테이블 {2} · 함께 고칠 코드 {3}",
                r.screens().size(),
                r.transactions().size(),
                r.impact().tables().size(),
                r.impact().code().size()));
    b.append("\n\n").append(Tr.t("테스트 대상 (위험도 순)")).append('\n');
    int n = 1;
    for (ImpactReport.TestTarget t : r.tests()) {
      b.append(
          String.format(
              Locale.ROOT,
              "%2d. %-4s %3d  %-12s %-4s %s%n",
              n++,
              CliLang.v(t.level()),
              t.risk(),
              t.id(),
              t.crud(),
              t.name()));
      t.scenarios().forEach(s -> b.append("        · ").append(s).append('\n'));
    }
    if (!r.impact().code().isEmpty()) {
      b.append('\n').append(Tr.t("함께 고칠 코드")).append('\n');
      r.impact()
          .code()
          .forEach(
              c -> b.append("  ").append(c.id()).append("  ").append(c.location()).append('\n'));
    }
    if (!r.warnings().isEmpty()) {
      b.append('\n').append(Tr.t("경고")).append('\n');
      r.warnings().forEach(w -> b.append("  ⚠ ").append(w).append('\n'));
    }
    b.append('\n').append(Tr.t("상세: --format md|html|xlsx [--out 파일]")).append('\n');
    return b.toString();
  }

  /** 노드 종류별 수(analyze 요약). */
  static Map<String, Long> countByKind(CodeGraph g) {
    Map<String, Long> m = new LinkedHashMap<>();
    for (NodeKind k : NodeKind.values()) {
      long n = g.nodes().values().stream().filter(x -> x.kind() == k).count();
      if (n > 0) {
        m.put(k.name(), n);
      }
    }
    return m;
  }
}
