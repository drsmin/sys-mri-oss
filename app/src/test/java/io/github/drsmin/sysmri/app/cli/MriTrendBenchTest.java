package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.mri.MriDigest;
import io.github.drsmin.sysmri.core.mri.MriHtml;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.mri.MriSheets;
import io.github.drsmin.sysmri.core.mri.MriTrend;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 여러 회차 추이(D-077, AC-42): 벤치 "지난 판"(2026-05-29) 요지 · 지금 판(2026-08-28) 요지 · 지금 판을 은행
 * 기준(--criteria)으로 다시 분석한 이번 회차(2026-11-28). 값은 각 요지 그대로이고, 3회차는 규칙 판(등급 경계·결과서 기준)이 바뀐 회차로 밝힌다.
 */
class MriTrendBenchTest {

  private static final Path CRITERIA = Path.of("..", "docs", "verification", "bank.criteria");

  @TempDir static Path tmp;

  private static Path prevRoot;
  private static MriDigest may;
  private static MriDigest aug;
  private static MriInput nov;

  @BeforeAll
  static void analyze() throws IOException {
    prevRoot = MriDiffTest.prevCopy(tmp.resolve("bench-prev"));
    CodeGraph prev = ProjectAnalyzer.installed().analyze(prevRoot).graph();
    may = reread(MriDigest.of(input(prev, "지난", "2026-05-29")));
    aug = reread(MriDigest.of(input(CliHarness.benchmarkGraph(), "이번", "2026-08-28")));
    nov =
        input(CliHarness.benchmarkGraph(), "이번", "2026-11-28")
            .withCriteria(MriCriteria.load(List.of(CRITERIA)))
            .withTrend(List.of(aug, may));
  }

  private static MriDigest reread(MriDigest d) {
    return MriDigest.parse(d.write(), "x" + MriDigest.SUFFIX);
  }

  private static MriInput input(CodeGraph g, String target, String date) {
    try {
      ClassLoader cl = MriTrendBenchTest.class.getClassLoader();
      GraphQuery q = new GraphQuery(g);
      Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
      TechStack s = TechStack.of(g, EolTable.load(cl, List.of()));
      DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
      Map<String, String> meta = new LinkedHashMap<>();
      meta.put("분석 대상", target);
      meta.put("작성일", date);
      return new MriInput(g, c, s, d, CrudMatrix.of(q, MriReports.CRUD_OPTIONS), meta);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Test
  void 벤치_세_회차의_값과_규칙_판_바뀜() {
    MriTrend t = MriReports.trend(nov);
    assertThat(t.columns()).containsExactly("2026-05-29", "2026-08-28", "2026-11-28");
    assertThat(t.series("화면·진입점").values()).containsExactly(6L, 7L, 7L);
    assertThat(t.series("테이블").values()).containsExactly(7L, 6L, 6L);
    assertThat(t.series("비정형 거래").delta()).isEqualTo("-7%p");
    assertThat(t.series("현대화 난이도").values()).containsExactly(38L, 39L, 39L);
    assertThat(t.modules().get("bank-core")).containsExactly(43L, 42L, 42L);
    // 1→2 회차 = "지난 분석 대비" 14줄(추가 5·삭제 1·변경 8), 규칙 판 같음
    MriTrend.Step s1 = t.steps().get(0);
    assertThat(List.of(s1.added(), s1.removed(), s1.changed())).containsExactly(5L, 1L, 10L);
    assertThat(s1.ruleGaps()).isEmpty();
    assertThat(t.steps().get(1).ruleGaps())
        .extracting(g -> g.get(0))
        .containsExactly("등급 경계", "결과서 기준");
  }

  @Test
  void 거래별_난이도_추이와_추이_소견() {
    MriTrend t = MriReports.trend(nov);
    assertThat(t.transactions()).hasSize(7);
    MriTrend.Transaction top = t.transactions().get(0);
    assertThat(top.name()).isEqualTo("계좌 이체");
    assertThat(top.scores()).containsExactly(51L, 51L, 51L);
    // 은행 기준(3회차)은 등급 경계 25·45 · 이름 쉬움·보통·어려움 — 점수는 같아도 등급 이름이 바뀐다
    assertThat(top.gradeChange()).isEqualTo("높음→어려움");
    assertThat(t.transactions())
        .filteredOn(x -> x.name().equals("계좌 개설"))
        .singleElement()
        .satisfies(x -> assertThat(x.scores()).containsExactly(null, 41L, 41L));
    MriReport r = MriReports.build(nov);
    MriReport.Finding f =
        r.findings().stream().filter(x -> x.area().equals("분석 추이")).findFirst().orElseThrow();
    assertThat(f.level()).isEqualTo("중간"); // 현대화 난이도 38→39점
    assertThat(f.finding()).contains("현대화 난이도 +1점").contains("규칙 판이 다른 회차가 1곳");
    assertThat(MriSheets.of(MriReports.build(nov, null, Integer.MAX_VALUE)))
        .extracting(Sheet::title)
        .contains("3. 거래 난이도 추이");
    // 추이 소견은 요지에 싣지 않는다(지난 분석 대비 소견처럼)
    assertThat(MriDigest.of(nov).items().get("주요 소견")).doesNotContainKey("trend");
  }

  @Test
  void 결과서에_분석_추이_장이_들어가고_추이가_없으면_예전_그대로() {
    MriReport r = MriReports.build(nov);
    assertThat(r.chapters()).hasSize(15);
    assertThat(r.chapters().get(2).title()).isEqualTo(MriTrend.TITLE);
    assertThat(MriSheets.of(MriReports.build(nov, null, Integer.MAX_VALUE)))
        .extracting(Sheet::title)
        .contains("3. 회차", "3. 지표 추이", "3. 규칙 판 변화", "3. 회차 사이 변화", "3. 모듈 난이도 추이");
    String html = MriHtml.render(r, true);
    assertThat(html).contains("주요 지표 추이").contains("stroke-dasharray=\"3 2\"");
    assertThat(html).isEqualTo(MriHtml.render(MriReports.build(nov), true));
    // 지난 분석 대비도 붙이면 3장 대비 · 4장 추이
    MriReport both = MriReports.build(nov.withPreviousDigest(aug));
    assertThat(both.chapters())
        .extracting(MriReport.Chapter::title)
        .element(3)
        .isEqualTo(MriTrend.TITLE);
    assertThat(both.chapters().get(2).title()).isEqualTo(MriReports.DIFF_TITLE);
    // 추이 회차가 없으면 아홉 장, 요지도 추이와 무관
    MriInput plain = nov.withTrend(List.of());
    assertThat(MriReports.build(plain).chapters()).hasSize(14);
    assertThat(MriHtml.render(MriReports.build(plain), true)).doesNotContain("분석 추이");
    assertThat(MriDigest.of(nov).write()).isEqualTo(MriDigest.of(plain).write());
  }

  @Test
  void CLI_mri_trend_폴더_요지만_그림과_회차_부족() throws IOException {
    Path dir = Files.createDirectories(tmp.resolve("digests"));
    may.writeTo(dir.resolve("2026-05" + MriDigest.SUFFIX));
    aug.writeTo(dir.resolve("2026-08" + MriDigest.SUFFIX));
    Files.writeString(dir.resolve("README.txt"), "요지가 아닌 파일은 건너뛴다");
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "mri-trend",
                "--src",
                "../benchmark",
                "--date",
                "2026-11-28",
                "--criteria",
                CRITERIA.toString(),
                "--trend",
                dir.toString()))
        .as(h.err())
        .isZero();
    assertThat(h.out())
        .contains("# 분석 추이")
        .contains("| 현대화 난이도 | 38점 | 39점 | 39점 | +1점 |")
        .contains("| 3회차 | 등급 경계 |")
        .contains("| 1→2회차 | 5 | 1 | 10 |");
    // 요지 셋만으로(이번 분석 없이)
    MriDigest.of(input(CliHarness.benchmarkGraph(), "이번", "2026-11-28"))
        .writeTo(dir.resolve("2026-11" + MriDigest.SUFFIX));
    Path svg = tmp.resolve("trend.svg");
    CliHarness only = CliHarness.withInput("");
    assertThat(only.run("mri-trend", "--trend", dir.toString(), "--out", svg.toString()))
        .as(only.err())
        .isZero();
    assertThat(Files.readString(svg))
        .startsWith("<svg")
        .contains("현대화 난이도")
        .doesNotContain("#d68910");
    // 이번 분석 + 요지 하나 = 2회차 → 거절
    CliHarness bad = CliHarness.withInput("");
    assertThat(
            bad.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--trend",
                dir.resolve("2026-05" + MriDigest.SUFFIX).toString(),
                "--out",
                tmp.resolve("x.html").toString()))
        .isEqualTo(2);
    assertThat(bad.err()).contains("3회차 이상").contains("--prev");
  }
}
