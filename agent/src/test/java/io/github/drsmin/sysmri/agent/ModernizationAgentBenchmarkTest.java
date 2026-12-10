package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 현대화 에이전트 첫 판(D-026)을 벤치마크 앱에서 끝까지: 빠른 성과 후보 선정 → 원본(Spring 4 XML 빈 + iBATIS 2)을 그대로 빌드·실행해 특성 케이스
 * 기록 → 녹화한 생성 결과 두 시도(첫 시도는 trim 누락) → 차등 검증이 첫 시도를 잡고 피드백 → 두 번째 시도 통과.
 */
class ModernizationAgentBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path REPLAY = Path.of("src/test/resources/replay/ac0101");
  private static final String ACCOUNT_LIST = "jsp:/WEB-INF/jsp/account/accountList.jsp";

  private static ModernizationAgent agent;

  @BeforeAll
  static void load() throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(BENCH).graph();
    ClassLoader cl = ModernizationAgentBenchmarkTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    DifficultyResult d =
        new DifficultyScorer(
                q, c, TechStack.of(g, EolTable.load(cl, List.of())), DifficultyWeights.defaults())
            .score();
    agent = new ModernizationAgent(g, c, d, BENCH);
  }

  private static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  @Test
  void 거래를_안_주면_빠른_성과_후보에서_계좌_조회를_고른다() throws IOException {
    TransactionSlice s = agent.select(null);
    assertThat(s.entry()).isEqualTo(ACCOUNT_LIST);
    assertThat(s.txCode()).isEqualTo("AC0101");
    assertThat(s.serviceClass()).isEqualTo("com.bank.account.service.impl.AccountServiceImpl");
    assertThat(s.serviceMethod()).isEqualTo("getAccountList");
    assertThat(s.params())
        .containsExactly(
            new SqlParam("custNo", "CUST_NO"), new SqlParam("excludeStatus", "STATUS"));
    assertThat(s.legacyModule().getFileName()).hasToString("bank-core");
    assertThat(s.schema().getFileName()).hasToString("schema.sql");
  }

  @Test
  void 채널_백엔드_경계가_없는_거래는_이유와_함께_거절한다() {
    // 지점 안내: JSP 스크립틀릿이 JDBC 로 직접 읽는다 — 옮길 백엔드 경계가 없다
    assertThatThrownBy(() -> agent.select("jsp:/WEB-INF/jsp/branch/branchList.jsp"))
        .isInstanceOf(UnsupportedTransactionException.class)
        .hasMessageContaining("branchList.jsp");
  }

  @Test
  void 차등_검증이_첫_시도의_trim_누락을_잡고_두번째_시도가_통과한다(@TempDir Path out) throws IOException {
    AgentReport r =
        agent.run(
            new AgentOptions(
                null,
                out,
                cp("sysmri.legacy.cp"),
                cp("sysmri.target.cp"),
                null,
                null,
                3,
                null,
                null,
                java.util.Map.of(),
                List.of(),
                List.of(),
                java.util.Map.of(),
                List.of(),
                null),
            new DirectoryGenerator(REPLAY));

    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(r.quickWin()).isTrue();
    assertThat(r.attempts()).hasSize(2);
    AgentReport.Attempt first = r.attempts().get(0);
    assertThat(first.compiled()).isTrue();
    assertThat(first.failedCases()).isNotEmpty();
    assertThat(first.feedback()).contains("custNo 앞뒤 공백");
    AgentReport.Attempt second = r.attempts().get(1);
    assertThat(second.passed()).isEqualTo(r.cases());
    assertThat(second.feedback()).isEmpty();

    String golden = Files.readString(out.resolve("golden.json"), StandardCharsets.UTF_8);
    // 기준 케이스: 해지(09) 계좌는 빠지고 계좌번호 순. 휴면(02)·계좌명 없음은 남는다.
    assertThat(golden.lines().filter(l -> l.contains("\"id\":\"c01\"")).findFirst().orElseThrow())
        .contains("\"errCode\":\"0000\"")
        .containsSubsequence("11000000000001", "11000000000003", "11000000000004")
        .doesNotContain("11000000000002");
    assertThat(out.resolve("brief.md"))
        .content(StandardCharsets.UTF_8)
        .contains("AccountServiceImpl", "#custNo#", "CREATE TABLE TB_ACCOUNT")
        // 같은 클래스의 계좌 개설만 쓰는 대외계 실명확인 포트는 이 거래(목록 조회) 계약에 싣지 않는다(D-036)
        .doesNotContain("외부 연동이 있다", "RealNameVerifier`");
    assertThat(out.resolve("report.md")).content(StandardCharsets.UTF_8).contains("통과");

    // 거래 하나뿐인 프로젝트에도 옛 채널 호환 입구(D-052) — 실행 클래스 스캔 범위 안 <pkg>.compat, 컴파일된다
    Path gen = out.resolve("attempt-2/generated");
    String compat = "src/main/java/com/bank/modern/ac0101/compat/";
    assertThat(gen.resolve(compat + "LegacyTxGateway.java"))
        .content(StandardCharsets.UTF_8)
        .startsWith("package com.bank.modern.ac0101.compat;");
    assertThat(gen.resolve(compat + "LegacyWire.java")).exists();
    assertThat(gen.resolve(compat + "LegacyMciGateway.java")).doesNotExist();
    assertThat(gen.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains("## 옛 채널 호환 입구", "POST /tx.do");
    JavaBuild.Result built =
        JavaBuild.compile(
            JavaBuild.javaFiles(gen.resolve("src/main/java")),
            cp("sysmri.target.cp"),
            out.resolve("single-classes"),
            21);
    assertThat(built.ok()).as(built.log()).isTrue();
  }

  @Test
  void LLM_생성기도_같은_루프로_검증된다_피드백을_받아_바뀐_파일만_고쳐_통과(@TempDir Path out) throws IOException {
    FakeChatModel m =
        new FakeChatModel()
            .reply(FakeChatModel.blocks(REPLAY.resolve("attempt-1")))
            .reply(FakeChatModel.blocks(REPLAY.resolve("attempt-2"), "AccountListService.java"));
    AgentReport r =
        agent.run(
            new AgentOptions(
                ACCOUNT_LIST,
                out,
                cp("sysmri.legacy.cp"),
                cp("sysmri.target.cp"),
                null,
                null,
                3,
                null,
                null,
                java.util.Map.of(),
                List.of(),
                List.of(),
                java.util.Map.of(),
                List.of(),
                null),
            new LlmGenerator(m, out.resolve("llm")));

    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(r.generator()).isEqualTo("llm:fake");
    assertThat(r.attempts()).hasSize(2);
    assertThat(m.calls.get(0).get(0).text()).contains("# 현대화 브리프", "AccountServiceImpl");
    assertThat(m.calls.get(1).get(2).text()).contains("custNo 앞뒤 공백");
    assertThat(out.resolve("llm/attempt-2/src/main/java/com/bank/modern/ac0101"))
        .isDirectoryContaining(
            p -> p.getFileName().toString().equals("AccountListRepository.java"));
  }

  @Test
  void 생성기가_더_내지_않으면_멈추고_그렇다고_말한다(@TempDir Path out) throws IOException {
    DirectoryGenerator once = new DirectoryGenerator(REPLAY);
    CodeGenerator onlyFirst =
        new CodeGenerator() {
          @Override
          public Optional<GeneratedCode> generate(GenerationRequest request) throws IOException {
            return request.attempt() == 1 ? once.generate(request) : Optional.empty();
          }

          @Override
          public String name() {
            return "first-only";
          }
        };
    AgentReport r =
        agent.run(
            new AgentOptions(
                ACCOUNT_LIST,
                out,
                cp("sysmri.legacy.cp"),
                cp("sysmri.target.cp"),
                null,
                null,
                3,
                null,
                null,
                java.util.Map.of(),
                List.of(),
                List.of(),
                java.util.Map.of(),
                List.of(),
                null),
            onlyFirst);
    assertThat(r.status()).isEqualTo(AgentReport.Status.NO_MORE_CODE);
    assertThat(r.attempts()).hasSize(1);
    assertThat(out.resolve("report.md")).content(StandardCharsets.UTF_8).contains("중단");
  }

  @Test
  void build_check_는_통과한_생성_폴더에서_빌드_명령을_돌려_보고서에_싣는다(@TempDir Path out) throws IOException {
    AgentReport r =
        agent.run(
            new AgentOptions(
                ACCOUNT_LIST,
                out,
                cp("sysmri.legacy.cp"),
                cp("sysmri.target.cp"),
                null,
                null,
                3,
                null,
                null,
                java.util.Map.of(),
                List.of(),
                List.of(),
                java.util.Map.of(),
                // 진짜 mvn 대신: 생성 폴더에서 돌고 pom.xml 이 있는지만 본다(Maven Central 없이)
                List.of(
                    "sh", "-c", "test -f pom.xml && echo 'Tests run: 7, Failures: 0, Errors: 0'"),
                null),
            new DirectoryGenerator(REPLAY));

    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(r.buildCheck()).isNotNull();
    assertThat(r.buildCheck().ok()).isTrue();
    assertThat(r.buildCheck().testsRun()).isEqualTo(7);
    assertThat(r.buildCheck().log()).isEqualTo(out.resolve("attempt-2/build-check.log"));
    assertThat(out.resolve("report.md"))
        .content(StandardCharsets.UTF_8)
        .contains("## 빌드 확인", "→ 성공, 테스트 7/7", "attempt-2/build-check.log");
  }
}
