package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriDetail;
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
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** 결과서 분량(D-100, AC-42): 큰 시스템은 업무 묶음 집계를 앞에, 거래별 목록은 xlsx·md 로. 작은 시스템은 그대로. */
class MriDetailReportTest {

  private static MriInput input;

  @BeforeAll
  static void analyze() throws IOException {
    CodeGraph g = CliHarness.benchmarkGraph();
    ClassLoader cl = MriDetailReportTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    TechStack s = TechStack.of(g, EolTable.load(cl, List.of()));
    DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
    input =
        new MriInput(g, c, s, d, CrudMatrix.of(q, MriReports.CRUD_OPTIONS), Map.of("시스템", "가상은행"));
  }

  @Test
  void 작은_시스템의_auto_는_full_이고_기존_결과서와_바이트까지_같다() {
    assertThat(MriReports.detail(input, null)).isEqualTo(MriDetail.FULL);
    MriReport before = MriReports.build(input, MriReports.TITLE, MriReports.DEFAULT_LIMIT);
    MriReport auto =
        MriReports.build(
            input, MriReports.TITLE, MriReports.DEFAULT_LIMIT, MriReports.detail(input, "auto"));
    assertThat(MriHtml.render(auto, true)).isEqualTo(MriHtml.render(before, true));
  }

  @Test
  void standard_는_종합_소견에_업무_묶음과_먼저_볼_거래를_싣고_거래별_목록은_xlsx_로() {
    MriReport r =
        MriReports.build(input, MriReports.TITLE, MriReports.DEFAULT_LIMIT, MriDetail.STANDARD);
    List<String> summary = headings(r, "종합 소견");
    assertThat(summary).contains("업무 묶음 한눈에", "먼저 볼 거래", "현대화 단계 제안");
    String html = MriHtml.render(r, true);
    assertThat(html).contains("업무 묶음").contains("어려운 거래 상위");
    // 거래 목록·CRUD 매트릭스·거래별 난이도 표는 본문에 없다
    assertThat(html)
        .doesNotContain(">거래 목록<")
        .doesNotContain(">화면 × 테이블 CRUD<")
        .doesNotContain(">거래별 난이도<");
    // xlsx·md 는 전체 행 + 집계
    List<Sheet> sheets =
        MriSheets.of(
            MriReports.build(input, MriReports.TITLE, Integer.MAX_VALUE, MriDetail.STANDARD));
    int txs = input.patterns().transactions().size();
    assertThat(sheet(sheets, "거래 목록").rows()).hasSize(txs);
    assertThat(sheet(sheets, "화면 × 테이블 CRUD").rows()).isNotEmpty();
    assertThat(sheet(sheets, "거래별 난이도").rows()).hasSize(input.difficulty().transactions().size());
    assertThat(sheet(sheets, "업무 묶음").rows()).isNotEmpty();
    assertThat(
            sheet(sheets, "업무 묶음").rows().stream()
                .mapToInt(row -> Integer.parseInt(row.get(1)))
                .sum())
        .isEqualTo(txs);
  }

  @Test
  void summary_는_개요_종합_소견_기술_스택_부록만() {
    MriReport r =
        MriReports.build(input, MriReports.TITLE, MriReports.DEFAULT_LIMIT, MriDetail.SUMMARY);
    assertThat(r.chapters())
        .extracting(MriReport.Chapter::title)
        .containsExactly("분석 개요", "종합 소견", "기술 스택", "부록");
  }

  private static List<String> headings(MriReport r, String chapter) {
    return r.chapters().stream()
        .filter(c -> c.title().equals(chapter))
        .flatMap(c -> c.blocks().stream())
        .filter(b -> b instanceof MriReport.Heading)
        .map(b -> ((MriReport.Heading) b).text())
        .toList();
  }

  private static Sheet sheet(List<Sheet> sheets, String title) {
    return sheets.stream()
        .filter(s -> s.title().replaceFirst("^\\d+\\. ", "").equals(title))
        .findFirst()
        .orElseThrow(() -> new AssertionError(title + " 시트 없음"));
  }
}
