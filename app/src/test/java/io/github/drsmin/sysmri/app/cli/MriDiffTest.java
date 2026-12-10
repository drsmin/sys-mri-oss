package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriDiff;
import io.github.drsmin.sysmri.core.mri.MriDigest;
import io.github.drsmin.sysmri.core.mri.MriHtml;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.mri.MriSheets;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 지난 분석 대비(D-074, AC-38): 벤치 앱 사본에 {@code benchmark/mri-prev/edits.tsv} 를 걸어 만든 "지난 판"과 지금 판을 견준다.
 * 기대값은 {@code benchmark/expected/mri-diff.tsv}(분야·구분·항목·지난·이번), 순서까지 같아야 한다. 지난 판을 그래프 대신 결과서 요지
 * 파일(D-075)로 줘도 같은 비교가 나와야 한다.
 */
class MriDiffTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();

  @TempDir static Path tmp;

  private static Path prevRoot;
  private static MriInput input;
  private static MriInput previous;

  @BeforeAll
  static void analyze() throws IOException {
    prevRoot = prevCopy(tmp.resolve("bench-prev"));
    CodeGraph prev = ProjectAnalyzer.installed().analyze(prevRoot).graph();
    previous = input(prev, Map.of("분석 대상", "지난", "작성일", "2026-05-29"));
    input =
        input(CliHarness.benchmarkGraph(), Map.of("분석 대상", "이번", "작성일", "2026-11-28"))
            .withPrevious(previous);
  }

  /** 벤치 사본 + 편집(docs/verification/mri-prev.py 와 같은 규칙). */
  static Path prevCopy(Path out) throws IOException {
    try (Stream<Path> files = Files.walk(BENCH)) {
      for (Path p : files.toList()) {
        Path rel = BENCH.relativize(p);
        String first = rel.getNameCount() == 0 ? "" : rel.getName(0).toString();
        if (List.of("mri-prev", "expected", "vuln-sample").contains(first)) {
          continue;
        }
        Path to = out.resolve(rel.toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(to);
        } else {
          Files.copy(p, to);
        }
      }
    }
    for (String line : Files.readAllLines(BENCH.resolve("mri-prev/edits.tsv"))) {
      if (line.isBlank() || line.startsWith("#")) {
        continue;
      }
      String[] c = line.split("\t", -1);
      Path target = out.resolve(c[1]);
      switch (c[0]) {
        case "delete" -> Files.delete(target);
        case "replace" -> {
          String text = Files.readString(target, StandardCharsets.UTF_8);
          String from = c[2].replace("\\n", "\n");
          assertThat(text.split(java.util.regex.Pattern.quote(from), -1)).hasSize(2);
          Files.writeString(
              target, text.replace(from, c[3].replace("\\n", "\n")), StandardCharsets.UTF_8);
        }
        default -> throw new IllegalArgumentException(c[0]);
      }
    }
    return out;
  }

  private static MriInput input(CodeGraph g, Map<String, String> meta) {
    try {
      ClassLoader cl = MriDiffTest.class.getClassLoader();
      GraphQuery q = new GraphQuery(g);
      Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
      TechStack s = TechStack.of(g, EolTable.load(cl, List.of()));
      DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
      return new MriInput(
          g,
          c,
          s,
          d,
          CrudMatrix.of(q, MriReports.CRUD_OPTIONS),
          new java.util.LinkedHashMap<>(meta));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Test
  void 벤치_두_판의_변화가_기대값과_순서까지_같다() throws IOException {
    MriDiff d = MriReports.diff(input);
    List<String> got = new ArrayList<>();
    for (MriDiff.Change c : d.changes()) {
      got.add(String.join("\t", c.area(), c.kind().label(), c.item(), c.before(), c.after()));
    }
    List<String> want =
        Files.readAllLines(BENCH.resolve("expected/mri-diff.tsv")).stream()
            .filter(l -> !l.isBlank() && !l.startsWith("#") && !l.startsWith("area\t"))
            .toList();
    assertThat(got).containsExactlyElementsOf(want);
    assertThat(d.metrics())
        .extracting(MriDiff.MetricChange::label, MriDiff.MetricChange::delta)
        .contains(
            org.assertj.core.groups.Tuple.tuple("화면·진입점", "+1"),
            org.assertj.core.groups.Tuple.tuple("테이블", "-1"),
            org.assertj.core.groups.Tuple.tuple("비정형 거래", "-7%p"),
            org.assertj.core.groups.Tuple.tuple("현대화 난이도", "+1점"));
  }

  @Test
  void 결과서에_3장_지난_분석_대비와_소견_한_줄이_들어가고_같은_입력이면_같은_문서() {
    MriReport r = MriReports.build(input);
    assertThat(r.chapters().get(2).title()).isEqualTo("지난 분석 대비");
    assertThat(r.chapters()).hasSize(15);
    assertThat(r.findings())
        .filteredOn(f -> f.area().equals("지난 분석 대비"))
        .singleElement()
        .satisfies(f -> assertThat(f.finding()).contains("화면·진입점 추가 1").contains("테이블 삭제 1·변경 2"));
    assertThat(MriSheets.of(MriReports.build(input, null, Integer.MAX_VALUE)))
        .extracting(io.github.drsmin.sysmri.core.report.Sheet::title)
        .contains("3. 주요 지표 변화", "3. 분야별 변화 수", "3. 기술 스택 변화");
    assertThat(MriHtml.render(MriReports.build(input), true))
        .isEqualTo(MriHtml.render(r, true))
        .contains("지난 분석 대비");
    // 지난 분석이 없으면 예전 그대로 아홉 장
    assertThat(MriReports.build(input.withPrevious(null)).chapters()).hasSize(14);
  }

  @Test
  void 같은_판끼리는_변화가_없다() {
    MriDiff d = MriReports.diff(input.withPrevious(input));
    assertThat(d.unchanged()).isTrue();
    assertThat(d.metrics()).allMatch(m -> m.delta().equals("같음"));
  }

  @Test
  void CLI_mri_diff_와_mri_report_prev() throws IOException {
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "mri-diff",
                "--src",
                "../benchmark",
                "--prev",
                prevRoot.toString(),
                "--prev-date",
                "2026-05-29"))
        .as(h.err())
        .isZero();
    assertThat(h.out())
        .contains("# 지난 분석 대비")
        .contains("TB_ACCT_MEMO")
        .contains("| 작성일 | 2026-05-29 |");
    Path html = tmp.resolve("r.html");
    CliHarness r = CliHarness.withInput("");
    assertThat(
            r.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--prev",
                prevRoot.toString(),
                "--out",
                html.toString()))
        .as(r.err())
        .isZero();
    assertThat(Files.readString(html)).contains("지난 분석 대비").contains("Jackson Databind");
    CliHarness bad = CliHarness.withInput("");
    assertThat(bad.run("mri-diff", "--src", "../benchmark")).isEqualTo(2);
    assertThat(bad.err()).contains("--prev");
  }

  /** 지난 판 요지를 글로 썼다 다시 읽은 것(파일로 건너온 것과 같다). */
  private static MriDigest prevDigest() {
    return MriDigest.parse(MriDigest.of(previous).write(), "prev.mri-digest.txt");
  }

  @Test
  void 요지_파일로_견줘도_그래프로_다시_계산한_비교와_같다() throws IOException {
    MriDiff byGraph = MriReports.diff(input);
    MriDiff byDigest = MriReports.diff(input.withPreviousDigest(prevDigest()));
    assertThat(byDigest.fromDigest()).isTrue();
    assertThat(byDigest.ruleGaps()).isEmpty();
    assertThat(byDigest.changes()).containsExactlyElementsOf(byGraph.changes());
    assertThat(byDigest.metrics()).containsExactlyElementsOf(byGraph.metrics());
    assertThat(byDigest.basis()).isEqualTo(byGraph.basis());
    assertThat(byDigest.previous()).isEqualTo(byGraph.previous());
    // 결과서 3장 표도 같다(머리말 문장만 "요지 파일" 로 다르다)
    MriReport a = MriReports.build(input, null, Integer.MAX_VALUE);
    MriReport b = MriReports.build(input.withPreviousDigest(prevDigest()), null, Integer.MAX_VALUE);
    assertThat(MriSheets.of(b))
        .isEqualTo(
            MriSheets.of(a).stream()
                .map(sh -> sh.title().startsWith("1. ") ? withDigestRow(sh) : sh)
                .toList());
    assertThat(MriHtml.render(b, true)).contains("요지 파일").doesNotContain("규칙 판 차이");
  }

  /** 개요 분석 범위 표의 "지난 분석" 칸만 요지 파일 표시가 붙는다. */
  private static io.github.drsmin.sysmri.core.report.Sheet withDigestRow(
      io.github.drsmin.sysmri.core.report.Sheet sh) {
    List<List<String>> rows =
        sh.rows().stream()
            .map(
                r ->
                    r.size() == 2 && r.get(0).equals("지난 분석")
                        ? List.of(r.get(0), r.get(1).replace(" (3장", " · 요지 파일 (3장"))
                        : r)
            .toList();
    return new io.github.drsmin.sysmri.core.report.Sheet(sh.title(), sh.note(), sh.header(), rows);
  }

  @Test
  void 요지는_작고_결정론이고_원문을_담지_않는다() {
    String text = MriDigest.of(previous).write();
    assertThat(text).startsWith("# " + MriDigest.FORMAT);
    assertThat(MriDigest.parse(text, "x").write()).isEqualTo(text);
    assertThat(MriDigest.of(previous).write()).isEqualTo(text);
    assertThat(text.getBytes(StandardCharsets.UTF_8).length).isLessThan(64 * 1024);
    assertThat(text)
        .contains("rule\t패턴 규칙\t")
        .contains("item\t테이블\ttable:TB_ACCT_MEMO\t")
        .doesNotContainIgnoringCase("select ")
        .doesNotContain("<%")
        .doesNotContain("public class")
        .doesNotContain("password");
    // 줄은 분야 순 → 열쇠 순이라 두 요지를 diff 로 견줄 수 있다
    List<String> items = text.lines().filter(l -> l.startsWith("item\t")).toList();
    assertThat(items).isNotEmpty();
    assertThat(items.stream().map(l -> l.split("\t")[1]).distinct().toList())
        .isSubsetOf(MriDiff.AREAS)
        .isSortedAccordingTo(java.util.Comparator.comparingInt(MriDiff.AREAS::indexOf));
  }

  @Test
  void 규칙_판이_다른_요지는_비교하되_차이와_영향_분야를_밝힌다() {
    MriDigest d = prevDigest();
    Map<String, String> rules = new java.util.LinkedHashMap<>(d.rules());
    rules.put("패턴 규칙", "bench@0.9 (지난 판)");
    MriDigest old =
        new MriDigest(d.meta(), rules, d.nodes(), d.edges(), d.files(), d.metrics(), d.items());
    MriInput in = input.withPreviousDigest(old);
    MriDiff diff = MriReports.diff(in);
    assertThat(diff.ruleGaps())
        .singleElement()
        .satisfies(g -> assertThat(g.get(0)).isEqualTo("패턴 규칙"));
    assertThat(diff.ruleAffectedAreas()).containsExactly("모듈", "거래 패턴", "현대화 난이도", "주요 소견");
    // 변화 자체는 같다 — 값은 다시 계산할 수 없고 그대로 견준다
    assertThat(diff.changes()).containsExactlyElementsOf(MriReports.diff(input).changes());
    MriReport r = MriReports.build(in);
    String html = MriHtml.render(r, true);
    assertThat(html).contains("규칙 판 차이").contains("bench@0.9 (지난 판)").contains("다시 계산할 수 없다");
    assertThat(r.findings())
        .filteredOn(f -> f.area().equals("지난 분석 대비"))
        .singleElement()
        .satisfies(f -> assertThat(f.action()).contains("규칙 판이 다른 요지"));
  }

  @Test
  void 깨진_요지는_줄_번호와_함께_거절한다() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> MriDigest.parse("format\tsysmri-mri-digest/9\n", "a.txt"))
        .hasMessageContaining("a.txt:1")
        .hasMessageContaining("sysmri-mri-digest/9");
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                MriDigest.parse(
                    "format\t" + MriDigest.FORMAT + "\nitem\t없는 분야\tk\tn\tv\n", "b.txt"))
        .hasMessageContaining("b.txt:2");
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> MriDigest.parse("hello\n", "c.txt"))
        .hasMessageContaining("c.txt:1");
  }

  @Test
  void CLI_결과서_옆_요지로_다음_비교가_폴더_비교와_같은_표() throws IOException {
    Path digest = tmp.resolve("prev.mri-digest.txt");
    CliHarness g = CliHarness.withInput("");
    assertThat(
            g.run(
                "mri-digest",
                "--src",
                prevRoot.toString(),
                "--date",
                "2026-05-29",
                "--out",
                digest.toString()))
        .as(g.err())
        .isZero();
    CliHarness byFolder = CliHarness.withInput("");
    assertThat(
            byFolder.run(
                "mri-diff",
                "--src",
                "../benchmark",
                "--prev",
                prevRoot.toString(),
                "--prev-date",
                "2026-05-29"))
        .as(byFolder.err())
        .isZero();
    CliHarness byDigest = CliHarness.withInput("");
    assertThat(byDigest.run("mri-diff", "--src", "../benchmark", "--prev", digest.toString()))
        .as(byDigest.err())
        .isZero();
    assertThat(byDigest.out()).isEqualTo(byFolder.out());
    // 결과서를 만들면 옆에 요지가 생기고, --no-digest 면 안 생긴다
    Path html = tmp.resolve("cur.html");
    CliHarness r = CliHarness.withInput("");
    assertThat(
            r.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--prev",
                digest.toString(),
                "--out",
                html.toString()))
        .as(r.err())
        .isZero();
    assertThat(tmp.resolve("cur.mri-digest.txt")).exists();
    assertThat(Files.readString(html)).contains("요지 파일");
    Path html2 = tmp.resolve("none.html");
    assertThat(
            CliHarness.withInput("")
                .run(
                    "mri-report",
                    "--src",
                    "../benchmark",
                    "--no-digest",
                    "--out",
                    html2.toString()))
        .isZero();
    assertThat(tmp.resolve("none.mri-digest.txt")).doesNotExist();
    assertThat(MriReportCommand.digestPath("a/b.c/report"))
        .isEqualTo("a/b.c/report.mri-digest.txt");
    assertThat(MriReportCommand.digestPath("out/r.pdf")).isEqualTo("out/r.mri-digest.txt");
  }

  @Test
  void CLI_스냅샷_db_로_견준_것과_그_db_에서_만든_요지로_견준_것이_같다() throws IOException {
    Path db = tmp.resolve("prev.db");
    assertThat(CliHarness.withInput("").run("analyze", prevRoot.toString(), "--out", db.toString()))
        .isZero();
    Path dbDigest = tmp.resolve("prev-db.mri-digest.txt");
    assertThat(
            CliHarness.withInput("")
                .run(
                    "mri-digest",
                    "--db",
                    db.toString(),
                    "--date",
                    "2026-05-29",
                    "--out",
                    dbDigest.toString()))
        .isZero();
    CliHarness byDb = CliHarness.withInput("");
    assertThat(
            byDb.run(
                "mri-diff",
                "--src",
                "../benchmark",
                "--prev",
                db.toString(),
                "--prev-date",
                "2026-05-29"))
        .as(byDb.err())
        .isZero();
    CliHarness byDbDigest = CliHarness.withInput("");
    assertThat(byDbDigest.run("mri-diff", "--src", "../benchmark", "--prev", dbDigest.toString()))
        .as(byDbDigest.err())
        .isZero();
    assertThat(byDbDigest.out()).isEqualTo(byDb.out()).contains("TB_ACCT_MEMO");
  }
}
