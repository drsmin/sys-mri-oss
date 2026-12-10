package io.github.drsmin.sysmri.core.bench;

import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.pattern.Stage;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 패턴 분류 점수(AC-12): {@code patterns.tsv} 의 진입점마다 분류한 패턴의 단계 순서가 {@code pattern-defs.tsv} 의 기대 단계와
 * 같고, 일치 수준(FULL·PARTIAL·NONE)과 검토 대기열 여부가 같아야 한다. 패턴 id 는 규칙 묶음마다 다를 수 있어 단계 순서로 비교한다.
 *
 * @param row 기대 진입점 수·모두 맞은 수
 * @param mismatches 다른 점(진입점마다 한 줄)
 * @param lines 진입점별 결과(보고서 표)
 * @param rulesVersion 쓴 규칙 묶음 버전
 */
public record PatternScore(
    Scorecard.Row row, List<String> mismatches, List<String> lines, String rulesVersion) {

  /** 클래스패스의 기본 규칙 묶음(언어 플러그인이 싣는다)으로 매긴다. */
  static PatternScore score(GraphQuery q, ExpectedSet expected) {
    try {
      return score(q, expected, PatternRules.bundled(PatternScore.class.getClassLoader()));
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  static PatternScore score(GraphQuery q, ExpectedSet expected, PatternRules rules) {
    Classification c = new PatternClassifier(q, rules).classifyAll();
    List<String> mismatches = new ArrayList<>();
    List<String> lines = new ArrayList<>();
    int ok = 0;
    for (ExpectedSet.PatternRow r : expected.patterns()) {
      Optional<Transaction> got = c.find(r.entry());
      if (got.isEmpty()) {
        mismatches.add(r.entry() + ": 거래가 없다(진입점 없음)");
        continue;
      }
      Transaction t = got.get();
      List<String> problems = compare(r, t, expected.patternDefs(), rules.threshold());
      if (problems.isEmpty()) {
        ok++;
      } else {
        mismatches.add(r.entry() + ": " + String.join(" · ", problems));
      }
      lines.add(line(r, t, rules.threshold(), problems.isEmpty()));
    }
    int n = expected.patterns().size();
    String note = "검토 대기열 " + c.reviewQueue(rules.threshold()).size() + "건";
    return new PatternScore(
        new Scorecard.Row("패턴 분류(AC-12)", true, n, ok, n - ok, note),
        mismatches,
        lines,
        rules.version());
  }

  private static List<String> compare(
      ExpectedSet.PatternRow r, Transaction t, Map<String, List<String>> defs, int threshold) {
    List<String> out = new ArrayList<>();
    List<String> want = r.pattern().equals("-") ? null : defs.get(r.pattern());
    List<String> got = t.pattern() == null ? null : stageNames(t);
    if (want == null ? got != null : !want.equals(got)) {
      out.add("패턴 기대 " + r.pattern() + ", 실제 " + (t.pattern() == null ? "-" : t.patternId()));
    }
    if (!r.match().equals(t.level().name())) {
      out.add("일치 기대 " + r.match() + ", 실제 " + t.level());
    }
    if (r.review() != t.needsReview(threshold)) {
      out.add("검토 기대 " + (r.review() ? "Y" : "N") + ", 실제 " + (r.review() ? "N" : "Y"));
    }
    return out;
  }

  private static List<String> stageNames(Transaction t) {
    return t.pattern().stages().stream().map(Stage::name).toList();
  }

  private static String line(ExpectedSet.PatternRow r, Transaction t, int threshold, boolean ok) {
    String dev =
        t.flows().stream()
            .filter(f -> f.match() != null)
            .flatMap(f -> f.match().deviations().stream())
            .map(d -> d.label())
            .distinct()
            .reduce((a, b) -> a + ", " + b)
            .orElse("-");
    return String.join(
        " | ",
        r.entry(),
        r.pattern() + " " + r.match() + (r.review() ? " 검토" : ""),
        (t.pattern() == null ? "-" : t.patternId())
            + " "
            + t.level()
            + " "
            + t.rate()
            + "%"
            + (t.needsReview(threshold) ? " 검토" : ""),
        dev,
        ok ? "✓" : "✗");
  }
}
