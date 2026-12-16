package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.mri.MriDetail;
import io.github.drsmin.sysmri.core.mri.MriDigest;
import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.mri.MriFonts;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.mri.PdfRenderer;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.core.tuning.SqlTuning;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code sysmri mri-report}(D-064): 시스템 분석(MRI) 결과서. 기술 스택·패턴·CRUD·난이도를 한 번씩 계산해 core {@code mri} 에
 * 넘기고, 형식(pdf·html·xlsx·md)으로 쓴다. PDF 는 클래스패스의 {@link PdfRenderer}(report-pdf 모듈)와 한글 글꼴이 있어야 한다.
 */
final class MriReportCommand {

  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;
  private final Map<String, String> env;
  private final PreviousAnalysis.Analyzer analyzer;
  private final PrintStream stdout;

  MriReportCommand(
      PrintStream stdout,
      PrintStream err,
      PatternCommands.GraphLoader loader,
      Map<String, String> env,
      PreviousAnalysis.Analyzer analyzer) {
    this.err = err;
    this.loader = loader;
    this.env = env;
    this.analyzer = analyzer;
    this.stdout = stdout;
  }

  /**
   * {@code sysmri mri-diff}(D-074): 결과서의 "지난 분석 대비" 장만 표로(md, --out 이 .xlsx 면 xlsx). 지난 분석이 꼭 있어야
   * 한다.
   */
  private int diff(Args a, PrintStream out) throws IOException {
    MriInput in = input(a);
    if (!in.hasPrevious()) {
      throw new CliException(
          "mri-diff 는 --prev <지난 스냅샷.db | 지난 원문 폴더 | 지난 결과서 요지 파일> 또는 --prev-snapshot <id> 가 필요하다");
    }
    boolean en = english(a);
    MriReport r =
        MriEnglish.build(
            en, () -> MriReports.build(in, a.get("title", MriReports.TITLE), Integer.MAX_VALUE));
    String diffTitle = MriEnglish.render(en, () -> Tr.t(MriReports.DIFF_TITLE));
    MriReport.Chapter c =
        r.chapters().stream().filter(ch -> ch.title().equals(diffTitle)).findFirst().orElseThrow();
    List<io.github.drsmin.sysmri.core.report.Sheet> sheets =
        MriEnglish.sheets(
                new MriReport(r.title(), r.meta(), List.of(), List.of(), List.of(c), r.criteria()),
                en)
            .stream()
            .filter(s -> s.title().startsWith("1. "))
            .map(
                s ->
                    new io.github.drsmin.sysmri.core.report.Sheet(
                        s.title().substring(3), s.note(), s.header(), s.rows()))
            .toList();
    String file = a.get("out");
    if (file != null && extension(file).equals("xlsx")) {
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      SheetWriters.xlsx(sheets, buf);
      Files.write(Path.of(file), buf.toByteArray());
      err.println("저장: " + file);
      return 0;
    }
    String md = MriEnglish.render(en, () -> SheetWriters.markdown(diffTitle, sheets));
    if (file == null) {
      out.print(md);
    } else {
      Files.writeString(Path.of(file), md, StandardCharsets.UTF_8);
      err.println("저장: " + file);
    }
    return 0;
  }

  /** {@code sysmri mri-digest}(D-075): 결과서 없이 요지만(--out 이 없으면 표준 출력). */
  private int digest(Args a, PrintStream out) throws IOException {
    MriDigest d = MriDigest.of(input(a).withPrevious(null));
    String file = a.get("out");
    if (file == null) {
      out.print(d.write());
    } else {
      d.writeTo(Path.of(file));
      err.println("저장: " + file);
    }
    return 0;
  }

  /**
   * 결과서 옆에 요지(D-075)를 둔다: 기본 {@code x.pdf} → {@code x.mri-digest.txt}, {@code --digest <파일>} 로 바꾸고
   * {@code --no-digest} 로 끈다.
   */
  private void saveDigest(Args a, MriInput in, String out) throws IOException {
    if (a.flag("no-digest")) {
      return;
    }
    String file = a.get("digest", digestPath(out));
    MriDigest.of(in.withPrevious(null)).writeTo(Path.of(file));
    err.println("요지: " + file + " — 다음 분석에서 --prev " + file + " 로 견준다");
  }

  static String digestPath(String report) {
    int dot = report.lastIndexOf('.');
    int slash = Math.max(report.lastIndexOf('/'), report.lastIndexOf('\\'));
    String stem = dot > slash ? report.substring(0, dot) : report;
    return stem + MriDigest.SUFFIX;
  }

  /**
   * {@code sysmri mri-trend}(D-077): 결과서의 "분석 추이" 장만 — 표(md, --out 이 .xlsx 면 xlsx)나 그림(--out 이
   * .svg). {@code --src}·{@code --db} 를 주면 이번 분석이 마지막 회차, 없으면 {@code --trend} 요지들만(3개 이상).
   */
  private int trend(Args a, PrintStream out) throws IOException {
    boolean current = a.get("src") != null || a.get("db") != null || a.get("store") != null;
    List<MriDigest> rounds = TrendRounds.checked(TrendRounds.load(a), current);
    if (rounds.isEmpty()) {
      throw new CliException("mri-trend 는 --trend <지난 결과서 요지 파일들(쉼표) | 요지 폴더> 가 필요하다");
    }
    io.github.drsmin.sysmri.core.mri.MriTrend t =
        current
            ? MriReports.trend(input(a))
            : io.github.drsmin.sysmri.core.mri.MriTrend.of(rounds, null);
    String file = a.get("out");
    if (file != null && extension(file).equals("svg")) {
      Files.writeString(
          Path.of(file),
          io.github.drsmin.sysmri.core.mri.MriSvg.render(
              MriEnglish.figure(english(a), () -> MriReports.trendFigure(t))),
          StandardCharsets.UTF_8);
      err.println("저장: " + file);
      return 0;
    }
    boolean en = english(a);
    MriReport.Chapter c =
        MriEnglish.chapter(en, () -> MriReports.trendChapter(t, Integer.MAX_VALUE, criteria(a)));
    return chapterTables(
        c,
        MriEnglish.render(en, () -> Tr.t(io.github.drsmin.sysmri.core.mri.MriTrend.TITLE)),
        file,
        out,
        en);
  }

  /** 장 하나의 표만 md·xlsx 로(mri-diff·mri-trend). */
  private int chapterTables(
      MriReport.Chapter c, String title, String file, PrintStream out, boolean en)
      throws IOException {
    List<io.github.drsmin.sysmri.core.report.Sheet> sheets =
        MriEnglish.sheets(new MriReport(title, Map.of(), List.of(), List.of(), List.of(c)), en)
            .stream()
            .filter(s -> s.title().startsWith("1. "))
            .map(
                s ->
                    new io.github.drsmin.sysmri.core.report.Sheet(
                        s.title().substring(3), s.note(), s.header(), s.rows()))
            .toList();
    if (file != null && extension(file).equals("xlsx")) {
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      SheetWriters.xlsx(sheets, buf);
      Files.write(Path.of(file), buf.toByteArray());
      err.println("저장: " + file);
      return 0;
    }
    String md = MriEnglish.render(en, () -> SheetWriters.markdown(title, sheets));
    if (file == null) {
      out.print(md);
    } else {
      Files.writeString(Path.of(file), md, StandardCharsets.UTF_8);
      err.println("저장: " + file);
    }
    return 0;
  }

  int run(Args a) throws IOException {
    if (a.command.equals("mri-diff")) {
      return diff(a, stdout);
    }
    if (a.command.equals("mri-trend")) {
      return trend(a, stdout);
    }
    if (a.command.equals("mri-digest")) {
      return digest(a, stdout);
    }
    if (a.command.equals("group-names-draft")) {
      return new GroupNamesDraftCommand(err, loader).run(a, stdout);
    }
    String out = a.get("out");
    if (out == null) {
      throw new CliException("--out <파일.pdf|.html|.xlsx|.md> 가 필요하다");
    }
    String format = a.get("format", extension(out));
    MriInput in = input(a);
    warnDraft(in);
    String title = a.get("title", MriReports.TITLE);
    Path file = Path.of(out);
    MriDetail detail;
    try {
      detail = MriReports.detail(in, a.get("detail"));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    int limit = a.intValue("limit", MriReports.DEFAULT_LIMIT);
    boolean en = english(a);
    switch (format) {
      case "pdf" ->
          pdf(MriEnglish.build(en, () -> MriReports.build(in, title, limit, detail)), a, file, en);
      case "html" ->
          Files.writeString(
              file,
              MriEnglish.html(
                  MriEnglish.build(en, () -> MriReports.build(in, title, limit, detail)),
                  false,
                  en),
              StandardCharsets.UTF_8);
      case "xlsx" -> {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        MriReport r =
            MriEnglish.build(
                en, () -> MriReports.build(in, title, Integer.MAX_VALUE, detail.forSheets()));
        SheetWriters.xlsx(MriEnglish.sheets(r, en), buf);
        Files.write(file, buf.toByteArray());
      }
      case "md", "markdown" -> {
        MriReport r =
            MriEnglish.build(
                en, () -> MriReports.build(in, title, Integer.MAX_VALUE, detail.forSheets()));
        Files.writeString(
            file,
            MriEnglish.render(en, () -> SheetWriters.markdown(r.title(), MriEnglish.sheets(r, en))),
            StandardCharsets.UTF_8);
      }
      default -> throw new CliException("--format 은 pdf·html·xlsx·md 중 하나: " + format);
    }
    err.println(
        "저장: "
            + out
            + (detail == MriDetail.FULL
                ? ""
                : " (분량 " + detail.name().toLowerCase(Locale.ROOT) + ", 거래별 전체 표는 xlsx·md)"));
    saveDigest(a, in, out);
    // 결과서는 다 쓴 뒤에 알린다 — 정기 실행이 결과서를 받고 종료 코드로 담당자를 부른다(D-080)
    return StackCommands.expiringExit(a, in.stack(), err);
  }

  private void warnDraft(MriInput in) {
    if (in.criteria().groupNames().draft()) {
      err.println("주의: 업무명 대응표가 확인 전 초안(status = 초안)이다 — 결과서 부록에 그렇게 밝힌다");
    }
  }

  /** 결과서 말(D-148): {@code --lang en}(없으면 SYSMRI_LANG) 이면 영어 판. 기본 한국어. */
  static boolean english(Args a) {
    String l = a.get("lang");
    if (l != null && !l.equals("ko") && !Tr.english(l)) {
      throw new CliException("--lang 은 ko·en 중 하나: " + l);
    }
    return CliLang.english(a);
  }

  private void pdf(MriReport r, Args a, Path file, boolean en) throws IOException {
    PdfRenderer renderer =
        PdfRenderer.find(MriReportCommand.class.getClassLoader())
            .orElseThrow(
                () ->
                    new CliException(
                        "PDF 렌더러(report-pdf 모듈)가 클래스패스에 없다. --format html 로 받아 브라우저에서 인쇄한다"));
    List<Path> fonts = MriFonts.resolve(a.get("font"), env);
    if (fonts.isEmpty()) {
      throw new CliException(MriFonts.missingMessage());
    }
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    renderer.render(MriEnglish.html(r, true, en), fonts, buf);
    Files.write(file, buf.toByteArray());
  }

  private MriInput input(Args a) throws IOException {
    MriInput cur =
        input(a, loader.load(a), meta(a))
            .withTrend(TrendRounds.checked(TrendRounds.load(a), true))
            .withAgentTraces(AgentTuningCommand.traces(a))
            .withBatchHistory(SastCommand.history(a))
            .withCoverage(SastCommand.coverage(a))
            .withContrib(ContribCommand.serverInput(a));
    PreviousAnalysis prev = PreviousAnalysis.load(a, analyzer);
    if (prev == null) {
      return cur;
    }
    if (prev.digest() != null) {
      return cur.withPreviousDigest(prev.digest());
    }
    MriInput p = input(a, prev.graph(), prev.meta());
    if (p.tuning() != null) {
      // 지난 분석엔 이번 실측을 맞추지 않는다(같은 규칙·DDL 만)
      p =
          p.withSqlTuning(
              SqlTuning.of(
                  p.graph(),
                  p.crud(),
                  io.github.drsmin.sysmri.core.tuning.SqlStats.none(),
                  SqlTuningCommand.schema(a),
                  p.criteria().sqlTuning()));
    }
    return cur.withPrevious(p);
  }

  static MriInput input(Args a, CodeGraph g, Map<String, String> meta) throws IOException {
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternCommands.rules(a)).classifyAll();
    TechStack s = TechStack.of(g, StackCommands.eol(a));
    DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyCommands.weights(a)).score();
    CrudMatrix m = CrudMatrix.of(q, MriReports.CRUD_OPTIONS);
    MriInput in = new MriInput(g, c, s, d, m, meta).withCriteria(criteria(a));
    return SqlTuningCommand.inReport(a) ? in.withSqlTuning(SqlTuningCommand.of(a, g, m)) : in;
  }

  /** 기본값 + {@code --criteria} 파일들(D-076). 잘못된 줄은 파일:줄 과 함께 거절한다. */
  static MriCriteria criteria(Args a) {
    List<Path> files = new java.util.ArrayList<>();
    if (a.get("criteria") != null) {
      java.util.Arrays.stream(a.get("criteria").split(","))
          .map(String::trim)
          .filter(s -> !s.isEmpty())
          .map(Path::of)
          .forEach(files::add);
    }
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("결과서 기준 파일이 없다: " + f);
      }
    }
    MriCriteria k = files.isEmpty() ? MriCriteria.defaults() : MriCriteria.load(files);
    return k.withGroupNames(groupNames(a));
  }

  /** {@code --group-names 업무명.groups[,…]}(D-101). 없으면 빈 표. 형식 오류는 파일:줄 과 함께 거절한다. */
  static io.github.drsmin.sysmri.core.mri.MriGroupNames groupNames(Args a) {
    if (a.get("group-names") == null) {
      return io.github.drsmin.sysmri.core.mri.MriGroupNames.none();
    }
    List<Path> files =
        java.util.Arrays.stream(a.get("group-names").split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .map(Path::of)
            .toList();
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("업무명 대응표 파일이 없다: " + f);
      }
    }
    try {
      return io.github.drsmin.sysmri.core.mri.MriGroupNames.load(files);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  static Map<String, String> meta(Args a) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("시스템", a.get("system", "default"));
    m.put(
        "분석 대상",
        a.get("db") != null
            ? Tr.f("스냅샷 {0} ({1})", a.get("snapshot", "latest"), Path.of(a.get("db")).getFileName())
            : Tr.f("원문 {0}", a.get("src")));
    if (a.get("org") != null) {
      m.put("작성 기관", a.get("org"));
    }
    m.put("작성일", a.get("date", LocalDate.now().toString()));
    m.put("분석 도구", "SYS-MRI " + SysmriCli.VERSION);
    return m;
  }

  private static String extension(String out) {
    int dot = out.lastIndexOf('.');
    return dot < 0 ? "pdf" : out.substring(dot + 1).toLowerCase(Locale.ROOT);
  }
}
