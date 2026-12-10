package io.github.drsmin.sysmri.core.bench;

import io.github.drsmin.sysmri.core.difficulty.Component;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 난이도 점수(AC-15): {@code difficulty-order.tsv} 순서쌍마다 쉬운 쪽 점수가 어려운 쪽보다 낮아야 한다(같으면 실패). 기본 가중치· 클래스패스
 * 기본 규칙·EOL 목록으로 매긴다.
 *
 * @param row 순서쌍 수·지킨 수
 * @param broken 어긴 쌍
 * @param lines 거래별 점수(보고서 표)
 * @param weights 쓴 가중치 판
 */
public record DifficultyScore(
    Scorecard.Row row, List<String> broken, List<String> lines, String weights) {

  static DifficultyScore score(GraphQuery q, ExpectedSet expected) {
    DifficultyResult r;
    try {
      ClassLoader cl = DifficultyScore.class.getClassLoader();
      var c = new PatternClassifier(q, PatternRules.bundled(cl)).classifyAll();
      var s = TechStack.of(q.graph(), EolTable.bundled(cl));
      r = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return score(r, expected.difficultyOrder());
  }

  /** 이미 계산한 결과를 순서쌍에 댄다. */
  public static DifficultyScore score(DifficultyResult r, List<ExpectedSet.OrderPair> pairs) {
    List<String> broken = new ArrayList<>();
    for (ExpectedSet.OrderPair p : pairs) {
      Optional<TransactionScore> a = r.find(p.easier());
      Optional<TransactionScore> b = r.find(p.harder());
      if (a.isEmpty() || b.isEmpty()) {
        broken.add(p.easier() + " < " + p.harder() + ": 거래가 없다");
      } else if (a.get().score() >= b.get().score()) {
        broken.add(
            p.easier()
                + " "
                + a.get().score()
                + " ≥ "
                + p.harder()
                + " "
                + b.get().score()
                + " ("
                + p.reason()
                + ")");
      }
    }
    List<String> lines = new ArrayList<>();
    for (TransactionScore t : r.transactions()) {
      StringBuilder l = new StringBuilder();
      l.append(t.rank()).append(" | ").append(t.entry()).append(" | ").append(t.score());
      for (Component c : Component.values()) {
        l.append(" | ").append(t.component(c));
      }
      lines.add(l.toString());
    }
    int n = pairs.size();
    String note = "시스템 " + r.score() + "점 · 모듈 " + r.modules().size() + "개";
    return new DifficultyScore(
        new Scorecard.Row("난이도 순서(AC-15)", true, n, n - broken.size(), 0, note),
        broken,
        lines,
        r.weights().version());
  }
}
