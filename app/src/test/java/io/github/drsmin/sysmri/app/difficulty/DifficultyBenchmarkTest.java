package io.github.drsmin.sysmri.app.difficulty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.bench.DifficultyScore;
import io.github.drsmin.sysmri.core.bench.ExpectedSet;
import io.github.drsmin.sysmri.core.difficulty.Component;
import io.github.drsmin.sysmri.core.difficulty.DifficultyMaps;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultySheets;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.difficulty.Factor;
import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 현대화 난이도(FR-110~114, AC-15): 벤치마크 앱에서 정답셋 순서쌍을 지키고, 점수가 공개한 항목으로 다시 계산되며(구성 공개), 같은 입력이면 같은
 * 점수이고(결정론), 가중치 파일을 바꾸면 그대로 반영되는지 본다.
 */
class DifficultyBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String ACCOUNT_LIST = "jsp:/WEB-INF/jsp/account/accountList.jsp";
  private static final String BRANCH = "jsp:/WEB-INF/jsp/branch/branchList.jsp";
  private static final String ACC0102 = "xscr:/xscreens/ACC/ACC0102.xml";

  private static CodeGraph graph;
  private static DifficultyResult result;
  private static List<ExpectedSet.OrderPair> pairs;

  @BeforeAll
  static void load() throws IOException {
    graph = ProjectAnalyzer.installed().analyze(BENCH).graph();
    result = score(graph, DifficultyWeights.defaults());
    pairs = ExpectedSet.load(BENCH.resolve("expected")).difficultyOrder();
  }

  private static DifficultyResult score(CodeGraph g, DifficultyWeights w) throws IOException {
    ClassLoader cl = DifficultyBenchmarkTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    return new DifficultyScorer(
            q,
            new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll(),
            TechStack.of(g, EolTable.load(cl, List.of())),
            w)
        .score();
  }

  @Test
  void 정답셋_순서쌍_7개를_모두_지킨다() {
    DifficultyScore s = DifficultyScore.score(result, pairs);
    assertThat(s.row().expected()).isEqualTo(7);
    assertThat(s.broken()).isEmpty();
  }

  @Test
  void 총점과_구성_요소는_공개한_항목만으로_다시_계산된다() {
    DifficultyWeights w = result.weights();
    for (TransactionScore t : result.transactions()) {
      Map<Component, Integer> sum = new EnumMap<>(Component.class);
      for (Factor f : t.factors()) {
        assertThat(f.points()).isEqualTo(w.rule(f.key()).points(f.count()));
        sum.merge(f.component(), f.points(), Integer::sum);
      }
      long weighted = 0;
      long total = 0;
      for (Component c : Component.values()) {
        assertThat(t.component(c)).as(t.entry() + " " + c).isEqualTo(Math.min(100, sum.get(c)));
        weighted += (long) w.weight(c) * t.component(c);
        total += w.weight(c);
      }
      assertThat(t.score()).isEqualTo((int) Math.round((double) weighted / total));
      assertThat(t.score()).isBetween(0, 100);
    }
  }

  @Test
  void 같은_입력이면_같은_점수다() throws IOException {
    CodeGraph again = ProjectAnalyzer.installed().analyze(BENCH).graph();
    DifficultyResult r = score(again, DifficultyWeights.defaults());
    for (DifficultyMaps.Scope scope : DifficultyMaps.Scope.values()) {
      assertThat(
              Json.write(
                  DifficultyMaps.scores(r, scope, DifficultyMaps.Order.EASY_FIRST, 100, true)))
          .isEqualTo(
              Json.write(
                  DifficultyMaps.scores(
                      result, scope, DifficultyMaps.Order.EASY_FIRST, 100, true)));
    }
    assertThat(SheetWriters.markdown("t", DifficultySheets.of(r)))
        .isEqualTo(SheetWriters.markdown("t", DifficultySheets.of(result)));
  }

  @Test
  void 현대화_순서는_점수_낮은_것부터이고_빠른_성과를_표시한다() {
    List<TransactionScore> t = result.transactions();
    assertThat(t).hasSize(7);
    for (int i = 0; i < t.size(); i++) {
      assertThat(t.get(i).rank()).isEqualTo(i + 1);
      if (i > 0) {
        assertThat(t.get(i).score()).isGreaterThanOrEqualTo(t.get(i - 1).score());
      }
    }
    assertThat(t.get(0).entry()).isEqualTo(ACCOUNT_LIST);
    assertThat(t.get(0).quickWin()).isTrue();
    assertThat(t).filteredOn(TransactionScore::quickWin).allMatch(x -> x.score() <= 30);
  }

  @Test
  void 근거_항목이_화면_특징을_그대로_보인다() {
    TransactionScore acc = result.find(ACC0102).orElseThrow();
    assertThat(factor(acc, "dependency.external").detail()).containsExactly("tcp/BNKACC0102");
    // 요청 레이아웃(채널·백엔드) + 응답 레이아웃(백엔드 반환 Map 키, D-033)
    assertThat(factor(acc, "dependency.layouts").count()).isEqualTo(3);
    assertThat(factor(acc, "complexity.writes").count()).isPositive();
    TransactionScore branch = result.find(BRANCH).orElseThrow();
    assertThat(branch.component(Component.IRREGULARITY)).isEqualTo(100);
    assertThat(branch.modules()).containsExactly("bank-channel");
    TransactionScore list = result.find(ACCOUNT_LIST).orElseThrow();
    assertThat(factor(list, "complexity.dynamic").count()).isEqualTo(1);
    assertThat(factor(list, "debt.eol").detail()).anyMatch(d -> d.startsWith("Java 1.6"));
  }

  @Test
  void 모듈_점수는_거래_점수의_가중_평균이고_공유_모듈을_표시한다() {
    assertThat(result.modules())
        .extracting(ModuleScore::module)
        .containsExactlyInAnyOrder("bank-channel", "bank-core");
    ModuleScore channel = result.module("bank-channel").orElseThrow();
    assertThat(channel.transactions()).isEqualTo(7);
    assertThat(channel.shared()).isTrue();
    assertThat(channel.score()).isBetween(channel.min(), channel.max());
    ModuleScore core = result.module("bank-core").orElseThrow();
    assertThat(core.entries()).doesNotContain(BRANCH).hasSize(6);
    int mean =
        (int)
            Math.round(
                result.transactions().stream()
                    .mapToInt(TransactionScore::score)
                    .average()
                    .orElse(0));
    assertThat(result.score()).isEqualTo(mean);
  }

  @Test
  void 가중치를_바꾸면_점수가_따라_바뀐다() throws IOException {
    DifficultyWeights onlyIrregular =
        DifficultyWeights.parse(
            "format = sysmri-difficulty/1\nversion = t@1\nweight.complexity = 0\n"
                + "weight.dependency = 0\nweight.debt = 0\n",
            "t");
    DifficultyResult r = score(graph, onlyIrregular);
    assertThat(r.weights().version()).isEqualTo("t@1");
    for (TransactionScore t : r.transactions()) {
      assertThat(t.score()).isEqualTo(t.component(Component.IRREGULARITY));
    }
    assertThat(r.find(ACCOUNT_LIST).orElseThrow().score()).isZero();
    assertThat(r.transactions().get(r.transactions().size() - 1).entry()).isEqualTo(BRANCH);
  }

  private static Factor factor(TransactionScore t, String key) {
    return t.factors().stream().filter(f -> f.key().equals(key)).findFirst().orElseThrow();
  }
}
