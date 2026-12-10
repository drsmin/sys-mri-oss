package io.github.drsmin.sysmri.core.pattern;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PatternClassifierTest {

  private final PatternRules rules = PatternRules.parse(MiniBank.RULES, "mini.rules");
  private final PatternClassifier classifier = new PatternClassifier(MiniBank.query(), rules);

  @Test
  void 정형_거래는_완전_일치이고_역할_없는_노드는_건너뛴다() {
    Transaction t = classifier.classify("jsp:a");
    assertThat(t.level()).isEqualTo(Transaction.Level.FULL);
    assertThat(t.patternId()).isEqualTo("STD");
    assertThat(t.rate()).isEqualTo(100);
    assertThat(t.needsReview(80)).isFalse();
    Flow f = t.flows().get(0);
    assertThat(f.signature())
        .isEqualTo("SCREEN > CONTROLLER > {TX} > SERVICE > DAO > QUERY > TABLE");
    assertThat(f.unroled()).containsExactly("t:util.Helper#help");
    assertThat(f.codes()).containsExactly("TX01");
  }

  @Test
  void 필수_단계가_빠지면_일치율이_임계값을_넘어도_검토_대기열에_뜬다() {
    Transaction t = classifier.classify("jsp:b");
    assertThat(t.level()).isEqualTo(Transaction.Level.PARTIAL);
    assertThat(t.rate()).isEqualTo(86);
    assertThat(t.reasons(80)).containsExactly(Transaction.Reason.MISSING_REQUIRED);
    assertThat(t.flows().get(0).match().deviations())
        .extracting(Deviation::label)
        .containsExactly("SERVICE 누락");
  }

  @Test
  void 분류_하한보다_낮으면_미분류다() {
    Transaction t = classifier.classify("jsp:c");
    assertThat(t.level()).isEqualTo(Transaction.Level.NONE);
    assertThat(t.pattern()).isNull();
    assertThat(t.reasons(80)).contains(Transaction.Reason.UNCLASSIFIED);
  }

  @Test
  void 대기열은_일치율_낮은_순이고_통계는_패턴별로_센다() {
    Classification c = classifier.classifyAll();
    assertThat(c.reviewQueue(80)).extracting(Transaction::entry).containsExactly("jsp:c", "jsp:b");
    Classification.PatternStat s = c.stats().get(0);
    assertThat(s.transactions()).isEqualTo(2);
    assertThat(s.full()).isEqualTo(1);
    assertThat(s.averageRate()).isEqualTo(93);
    assertThat(c.irregularPercent()).isEqualTo(67);
    assertThat(c.unclassified()).extracting(Transaction::entry).containsExactly("jsp:c");
  }

  @Test
  void 같은_입력과_같은_규칙이면_결과가_같다() {
    PatternClassifier again = new PatternClassifier(MiniBank.query(), rules);
    assertThat(PatternMaps.transaction(again.classify("jsp:b"), 80))
        .isEqualTo(PatternMaps.transaction(classifier.classify("jsp:b"), 80));
    assertThat(PatternMaps.patterns(again.classifyAll(), 5))
        .isEqualTo(PatternMaps.patterns(classifier.classifyAll(), 5));
  }

  @Test
  void 센_근거가_규칙_순서보다_먼저다() {
    PatternRules r =
        PatternRules.parse(
            """
            [role FIRST]
            match.name = kind = FUNCTION ; owner.name $= ServiceImpl
            [role SECOND]
            match.strong = kind = FUNCTION ; owner.attr.supertypes has$= Service
            """,
            "t");
    RoleResolver roles = new RoleResolver(MiniBank.build(), r);
    RoleResolver.Hit hit = roles.role("t:svc.AccountServiceImpl#find");
    assertThat(hit.role()).isEqualTo("SECOND");
    assertThat(hit.basis()).startsWith("strong:");
  }

  @Test
  void 덮어쓰기_파일은_같은_이름을_바꾸고_새_패턴을_더한다() {
    PatternRules over =
        rules.overlay(
            PatternRules.parse(
                """
                bundle = bank
                version = 2
                review.threshold = 90
                [role SERVICE]
                match.name = kind = FUNCTION ; owner.name $= Nothing
                [pattern DIRECT]
                stages = SCREEN > QUERY > TABLE
                """,
                "bank.rules"));
    assertThat(over.threshold()).isEqualTo(90);
    assertThat(over.floor()).isEqualTo(PatternRules.DEFAULT_FLOOR);
    assertThat(over.version()).isEqualTo("mini@7 (mini.rules) + bank@2 (bank.rules)");
    assertThat(over.roles().stream().filter(x -> x.role().equals("SERVICE"))).hasSize(1);
    assertThat(over.enabledPatterns()).extracting(PatternDef::id).containsExactly("STD", "DIRECT");
    Transaction c = new PatternClassifier(MiniBank.query(), over).classify("jsp:c");
    assertThat(c.patternId()).isEqualTo("DIRECT");
    assertThat(c.level()).isEqualTo(Transaction.Level.FULL);
  }

  @Test
  void 언어에_묶인_패턴은_그_언어_노드가_없는_흐름에_붙지_않는다() {
    String body = "[pattern PYQ]\nstages = QUERY > TABLE\n";
    PatternRules open = rules.overlay(PatternRules.parse("bundle = py\n" + body, "py.rules"));
    assertThat(new PatternClassifier(MiniBank.query(), open).classify("jsp:c").patternId())
        .isEqualTo("PYQ");
    PatternRules bound =
        rules.overlay(PatternRules.parse("bundle = py\nlanguage = python\n" + body, "py.rules"));
    assertThat(bound.enabledPatterns().get(1).language()).isEqualTo("python");
    assertThat(new PatternClassifier(MiniBank.query(), bound).classify("jsp:c").patternId())
        .isNotEqualTo("PYQ");
    PatternRules java =
        rules.overlay(
            PatternRules.parse(
                "bundle = py\nlanguage = python\n" + body + "language = java\n", "py.rules"));
    assertThat(new PatternClassifier(MiniBank.query(), java).classify("jsp:c").patternId())
        .isEqualTo("PYQ");
  }

  @Test
  void 규칙_문제를_알린다() {
    PatternRules r =
        PatternRules.parse("[pattern X]\nstages = A > {B}\n[variant Y]\nstages = A\n", "t");
    assertThat(r.problems()).hasSize(3);
    assertThat(List.of(r.version())).containsExactly("rules@? (t)");
  }
}
