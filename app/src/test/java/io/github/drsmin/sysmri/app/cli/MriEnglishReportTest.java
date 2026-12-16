package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** 영어 결과서(D-148): 한국어 판은 그대로, 영어 판은 장·표 머리·지표·소견이 영어. */
class MriEnglishReportTest {

  private static MriInput input;

  @BeforeAll
  static void analyze() throws IOException {
    CodeGraph g = CliHarness.benchmarkGraph();
    ClassLoader cl = MriEnglishReportTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    TechStack s = TechStack.of(g, EolTable.load(cl, List.of()));
    DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
    input =
        new MriInput(g, c, s, d, CrudMatrix.of(q, MriReports.CRUD_OPTIONS), Map.of("시스템", "가상은행"));
  }

  @Test
  void 한국어_판은_감싸기_전과_같다() {
    MriReport plain = MriReports.build(input);
    MriReport off = MriEnglish.build(false, () -> MriReports.build(input));
    assertThat(md(off, false)).isEqualTo(md(plain, false));
    assertThat(MriEnglish.html(off, false, false)).contains("lang=\"ko\"");
  }

  @Test
  void 영어_판은_장_지표_소견이_영어다() {
    MriReport en = MriEnglish.build(true, () -> MriReports.build(input));
    assertThat(en.title()).isEqualTo("System Analysis (MRI) Report");
    assertThat(en.chapters())
        .extracting(MriReport.Chapter::title)
        .contains("Analysis overview", "Tech stack", "Modernization difficulty", "Appendix");
    assertThat(en.metrics()).extracting(MriReport.Metric::label).contains("Transaction code");
    assertThat(en.meta()).containsEntry("System", "가상은행");
    String md = md(en, true);
    // 남는 한글은 원문 값(거래 이름·컬럼 주석 등)뿐이라 적다
    long hangul = md.codePoints().filter(cp -> cp >= '가' && cp <= '힣').count();
    long letters = md.codePoints().filter(Character::isLetter).count();
    assertThat((double) hangul / letters).isLessThan(0.05);
    assertThat(MriEnglish.html(en, false, true)).contains("lang=\"en\"");
  }

  private static String md(MriReport r, boolean en) {
    return MriEnglish.render(en, () -> SheetWriters.markdown(r.title(), MriEnglish.sheets(r, en)));
  }
}
