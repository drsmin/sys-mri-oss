package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.AnalysisReport;
import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.bench.ExpectedSet;
import io.github.drsmin.sysmri.core.bench.ScoreScope;
import io.github.drsmin.sysmri.core.bench.Scorecard;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.GraphDump;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 벤치마크 정답셋 채점(AC-1~3, NFR-20). 2단계부터 정답셋의 모든 노드·엣지 종류를 매긴다: Java 메서드·CALLS(D-016), 화면·SQL·테이블과
 * ROUTES_TO·EXECUTES·READS·WRITES(D-017), 화면 → 테이블 경로와 테이블 영향 화면. 보고서: {@code
 * lang-java/build/reports/benchmark/score.md} — {@code bash scripts/score-benchmark.sh} 로 다시 만든다.
 */
class JavaBenchmarkScoreTest {

  private static final Path ROOT = Path.of("..", "benchmark").normalize();
  private static final Path REPORT = Path.of("build", "reports", "benchmark", "score.md");

  /** 채점 범위: 전부. 단순 접근자·생성자로 가는 CALLS 는 정답셋 규칙대로 세지 않는다. */
  static final ScoreScope SCOPE =
      new ScoreScope(
          Set.of(
              NodeKind.FUNCTION,
              NodeKind.ENTRYPOINT,
              NodeKind.QUERY,
              NodeKind.TABLE,
              NodeKind.CONTAINER),
          Set.of(
              EdgeKind.CALLS,
              EdgeKind.ROUTES_TO,
              EdgeKind.EXECUTES,
              EdgeKind.READS,
              EdgeKind.WRITES,
              EdgeKind.DEPENDS_ON),
          "",
          node ->
              node.attributes().containsKey("java.accessor")
                  || node.attributes().containsKey("java.constructor"),
          Map.of());

  private static AnalysisReport report;
  private static Scorecard card;

  @BeforeAll
  static void analyze() throws IOException {
    report = new ProjectAnalyzer(List.of(new JavaAnalyzer())).analyze(ROOT);
    card = Scorecard.score(report, ExpectedSet.load(ROOT.resolve("expected")), SCOPE);
    Files.createDirectories(REPORT.getParent());
    Files.writeString(REPORT, card.markdown(), StandardCharsets.UTF_8);
  }

  @Test
  void 벤치마크_파일은_모두_해석된다() {
    assertThat(report.failures()).isEmpty();
    assertThat(report.filesAnalyzed()).isGreaterThanOrEqualTo(50);
  }

  @ParameterizedTest
  @EnumSource(
      value = EdgeKind.class,
      names = {"CALLS", "ROUTES_TO", "EXECUTES", "READS", "WRITES", "DEPENDS_ON"})
  void 엣지_종류마다_재현율과_정밀도가_95퍼센트_이상이다(EdgeKind kind) {
    Scorecard.Row row =
        card.edgeRows().stream()
            .filter(r -> r.kind().equals(kind.name()))
            .findFirst()
            .orElseThrow();
    assertThat(row.scored()).isTrue();
    assertThat(row.recall()).as("재현율 — 못 찾음: %s", card.missed()).isGreaterThanOrEqualTo(0.95);
    assertThat(row.precision()).as("정밀도 — 정답에 없음: %s", card.extra()).isGreaterThanOrEqualTo(0.95);
  }

  @Test
  void 함정_엣지를_만들지_않는다() {
    assertThat(card.trapHits()).isEmpty();
  }

  @Test
  void 정답셋의_노드를_선언_위치와_함께_찾는다() {
    assertThat(card.nodeRows()).allSatisfy(r -> assertThat(r.recall()).as(r.kind()).isEqualTo(1.0));
    assertThat(card.locationMismatches()).isEmpty();
  }

  @Test
  void 화면에서_테이블까지_경로가_이어진다() {
    Scorecard.Flow flow = card.flow();
    assertThat(flow.paths().recall())
        .as("끊긴 경로: %s", flow.missedPaths())
        .isGreaterThanOrEqualTo(0.9);
  }

  @Test
  void 테이블_영향_화면을_오탐_없이_찾는다() {
    Scorecard.Flow flow = card.flow();
    assertThat(flow.impact().recall())
        .as("못 찾음: %s", flow.missedImpact())
        .isGreaterThanOrEqualTo(0.9);
    assertThat(flow.notImpactHits()).isEmpty();
    assertThat(flow.extraImpact()).isEmpty();
  }

  @Test
  void 변경_시나리오의_영향_화면과_거래를_오탐_없이_찾는다() {
    var changes = card.changes();
    assertThat(changes.missed()).as("못 찾은 Y").isEmpty();
    assertThat(changes.trapHits()).as("나온 N").isEmpty();
    assertThat(changes.crudMismatches()).as("CRUD 다름").isEmpty();
    assertThat(changes.row().expected()).isEqualTo(33);
  }

  @Test
  void 거래_패턴_분류가_정답셋과_같고_비정형은_모두_검토_대기열에_뜬다() {
    var patterns = card.patterns();
    assertThat(patterns.mismatches()).as("분류 다름").isEmpty();
    assertThat(patterns.row().expected()).isEqualTo(7);
  }

  @Test
  void 기술_스택이_정답셋_근거_위치와_함께_나온다() {
    var stack = card.stack();
    assertThat(stack.missed()).as("못 찾은 근거").isEmpty();
    assertThat(stack.row().expected()).isEqualTo(19);
  }

  @Test
  void 현대화_난이도가_정답셋_순서쌍을_모두_지킨다() {
    var difficulty = card.difficulty();
    assertThat(difficulty.broken()).as("순서 어김").isEmpty();
    assertThat(difficulty.row().expected()).isEqualTo(7);
  }

  @Test
  void 확정_경로만으로도_영향_화면을_모두_찾는다() {
    assertThat(card.flow().impactConfirmed().recall()).isEqualTo(1.0);
  }

  @Test
  void 벤치마크_SQL_은_모두_파서로_읽힌다() {
    assertThat(report.graph().nodes().values())
        .filteredOn(n -> n.kind() == NodeKind.QUERY)
        .hasSize(13)
        .allSatisfy(n -> assertThat(n.attributes()).containsEntry("sql.parser", "jsqlparser"));
  }

  @Test
  void 미구현_행이_없다() {
    assertThat(card.edgeRows()).allSatisfy(r -> assertThat(r.scored()).as(r.kind()).isTrue());
    assertThat(card.markdown()).doesNotContain("미구현");
  }

  @Test
  void 같은_입력을_두_번_분석하면_덤프가_같다() throws IOException {
    AnalysisReport again = new ProjectAnalyzer(List.of(new JavaAnalyzer())).analyze(ROOT);
    assertThat(GraphDump.of(again.graph())).isEqualTo(GraphDump.of(report.graph()));
  }
}
