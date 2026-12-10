package io.github.drsmin.sysmri.core.contrib;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriDetail;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 결과서 담당자 장은 요약 분량에서도 싣고, 이력을 못 모았으면 까닭을 적는다(D-141). */
class ContribReportTest {

  private static MriInput input(GitHistory h) throws java.io.IOException {
    CodeGraph g = ContribTest.graph();
    ClassLoader cl = ContribReportTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    TechStack s = TechStack.of(g, EolTable.load(cl, List.of()));
    DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
    return new MriInput(g, c, s, d, CrudMatrix.of(q, MriReports.CRUD_OPTIONS), Map.of("시스템", "t"))
        .withContrib(new ContribInput(h, ContribAuthors.none(), false));
  }

  private static List<String> titles(MriReport r) {
    return r.chapters().stream().map(ch -> ch.title()).toList();
  }

  @Test
  void 요약_분량에도_담당자_장이_부록_앞에_있다() throws java.io.IOException {
    for (MriDetail detail : MriDetail.values()) {
      List<String> t = titles(MriReports.build(input(ContribTest.history()), "t", 60, detail));
      assertThat(t).as(detail.name()).contains("담당자·지식 분포");
      assertThat(t.indexOf("담당자·지식 분포")).isEqualTo(t.size() - 2);
    }
  }

  @Test
  void 이력이_없으면_장도_없고_못_모은_까닭이_있으면_적는다() throws java.io.IOException {
    assertThat(titles(MriReports.build(input(GitHistory.none()), "t", 60, MriDetail.SUMMARY)))
        .doesNotContain("담당자·지식 분포");
    GitHistory failed =
        new GitHistory("", 0, false, List.of(), Map.of(), List.of("git 실행 파일을 찾지 못했다"));
    MriReport r = MriReports.build(input(failed), "t", 60, MriDetail.SUMMARY);
    assertThat(titles(r)).contains("담당자·지식 분포");
    assertThat(r.toString()).contains("git 실행 파일을 찾지 못했다");
  }
}
