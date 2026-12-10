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
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 쓰기 거래 검증(FR-55, D-028)을 벤치마크 이체 화면(TR0201)에서 끝까지: 화면이 부르는 거래코드 둘 중 이체를 고르고, 원본을 원본 트랜잭션 선언
 * (tx:advice·aop:config) 그대로 돌려 응답 + 거래 뒤 테이블 차이를 기록한다. 녹화한 첫 시도는 {@code @Transactional} 을 빠뜨려 응답은
 * 다 같은데 롤백 케이스의 테이블 상태가 달라 떨어지고, 두 번째 시도가 통과한다.
 */
class TransferWriteTxBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path REPLAY = Path.of("src/test/resources/replay/tr0201");
  private static final String TRANSFER = "ria:/screens/TR/TR0201.xml";
  private static final Map<String, String> SMS = Map.of("notice.sender", "smsNoticeSender");

  private static ModernizationAgent agent;

  @BeforeAll
  static void load() throws IOException {
    agent = agent(BENCH);
  }

  static ModernizationAgent agent(Path root) throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(root).graph();
    ClassLoader cl = TransferWriteTxBenchmarkTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    DifficultyResult d =
        new DifficultyScorer(
                q, c, TechStack.of(g, EolTable.load(cl, List.of())), DifficultyWeights.defaults())
            .score();
    return new ModernizationAgent(g, c, d, root);
  }

  private static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  private static AgentOptions options(Path out, Path cases, Map<String, String> props) {
    return options(out, cases, props, List.of());
  }

  private static AgentOptions options(
      Path out, Path cases, Map<String, String> props, List<Path> junit) {
    return new AgentOptions(
        TRANSFER,
        out,
        cp("sysmri.legacy.cp"),
        cp("sysmri.target.cp"),
        null,
        null,
        3,
        "TR0201",
        cases,
        props,
        List.of(),
        junit,
        java.util.Map.of(),
        List.of(),
        null);
  }

  private static final CodeGenerator NONE =
      new CodeGenerator() {
        @Override
        public Optional<GeneratedCode> generate(GenerationRequest request) {
          return Optional.empty();
        }

        @Override
        public String name() {
          return "none";
        }
      };

  @Test
  void 거래코드가_여럿인_화면은_고르라고_하고_고르면_이체_백엔드를_묶는다() throws IOException {
    assertThatThrownBy(() -> agent.select(TRANSFER))
        .isInstanceOf(UnsupportedTransactionException.class)
        .hasMessageContaining("AC0101, TR0201")
        .hasMessageContaining("--tx");

    TransactionSlice s = agent.select(TRANSFER, "TR0201");
    assertThat(s.txCode()).isEqualTo("TR0201");
    assertThat(s.serviceClass()).isEqualTo("com.bank.transfer.service.impl.TransferServiceImpl");
    assertThat(s.serviceMethod()).isEqualTo("transfer");
    assertThat(s.inputNames()).containsExactly("fromAcctNo", "toAcctNo", "amount", "memo");
    assertThat(s.inputs())
        .filteredOn(InputKey::numeric)
        .extracting(InputKey::name)
        .containsExactly("amount");
    assertThat(s.writes()).isTrue();
    assertThat(s.tables())
        .containsExactlyInAnyOrder(
            "table:TB_ACCOUNT", "table:TB_TRANSFER_HIST", "table:TB_FEE_RULE");
    // 테이블 없는 시퀀스 채번도 DAO 호출로 찾는다
    assertThat(s.queries())
        .extracting(SliceQuery::id)
        .contains("sqlmap:account.updateBalance", "sqlmap:transfer.selectNextTrnSeq")
        .doesNotContain("sqlmap:account.selectAccountList");
    // 인터페이스 주입의 구현체(수수료 정책)도 원본 소스에 싣는다
    assertThat(s.sourceFiles()).anyMatch(f -> f.endsWith("StandardFeePolicy.java"));
  }

  @Test
  void 테이블_상태_비교가_트랜잭션을_빠뜨린_첫_시도를_잡고_외부_호출_비교가_알림을_빠뜨린_둘째_시도를_잡는다(@TempDir Path out)
      throws IOException {
    AgentReport r = agent.run(options(out, null, SMS), new DirectoryGenerator(REPLAY));

    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(r.attempts()).hasSize(3);
    AgentReport.Attempt first = r.attempts().get(0);
    assertThat(first.compiled()).isTrue();
    // 둘째 시도: 응답·테이블은 다 같고, 성공 케이스마다 출금 알림(외부 부작용)만 빠졌다(D-034)
    AgentReport.Attempt second = r.attempts().get(1);
    assertThat(second.failedCases()).isNotEmpty().contains("c01");
    assertThat(second.feedback())
        .contains("외부 연동 포트 호출(`ext`)이 다른 케이스 " + second.failedCases().size() + "개")
        .contains("NoticeSender.send", "출금 10000원 (수수료 500원)", "새 코드: null");
    assertThat(r.attempts().get(2).passed()).isEqualTo(r.cases());
    // 첫 시도: 응답은 다 같다 — 롤백 케이스의 테이블 상태가 다르고(따로 보인다), 알림도 빠졌다(묶어 보인다)
    assertThat(first.failedCases()).hasSize(second.failedCases().size() + 1);
    assertThat(first.feedback())
        .contains("메모 101자", "SYSTEM_ERROR", "\"db\"", "TB_ACCOUNT")
        .contains("외부 연동 포트 호출(`ext`)이 다른 케이스 " + second.failedCases().size() + "개");

    String golden = Files.readString(out.resolve("golden.json"), StandardCharsets.UTF_8);
    String base = line(golden, "\"id\":\"c01\"");
    assertThat(base)
        .contains("\"errCode\":\"0000\"", "\"fee\":500", "\"balance\":1489500")
        .contains("\"TB_TRANSFER_HIST\":{\"added\":[{", "\"TRN_DTM\":\"" + DbState.NOW + "\"")
        .contains("\"BALANCE\":330000", "\"BALANCE\":320000");
    // 원본 알림 포트 호출: 진짜 SMS 구현 대신 기록용 구현이 받는다
    assertThat(base)
        .contains(
            "\"ext\":[{\"args\":[\"11000000000003\",\"출금 10000원 (수수료 500원)\"],\"call\":\"NoticeSender.send\"}]");
    assertThat(line(golden, "잔액 경계 — 1원 모자람"))
        .contains("E1003")
        .doesNotContain("\"db\"", "\"ext\"");
    // 원본 tx:advice 가 되돌린다: 시스템 오류이고 테이블은 그대로
    assertThat(line(golden, "메모 101자")).contains("SYSTEM_ERROR").doesNotContain("\"db\"");
    assertThat(out.resolve("brief.md"))
        .content(StandardCharsets.UTF_8)
        .contains("쓰기 거래다", "context-common.xml", "tx:advice", "StandardFeePolicy")
        .contains("외부 부작용이 있다", "`NoticeSender.send(String acctNo, String message)`")
        .doesNotContain("`FeePolicy.calculate")
        .contains("CREATE SEQUENCE SEQ_TRANSFER", "SEQ_TRANSFER.NEXTVAL");
  }

  @Test
  void 통과한_코드에_넣은_JUnit_특성_테스트가_통과하고_알림을_빠뜨린_코드에서는_실패한다(@TempDir Path out) throws IOException {
    AgentReport r =
        agent.run(options(out, null, SMS, cp("sysmri.junit.cp")), new DirectoryGenerator(REPLAY));

    CharacterizationTests.Result t = r.tests();
    assertThat(t).isNotNull();
    assertThat(t.written().testClass())
        .isEqualTo("com.bank.modern.tr0201.characterization.Tr0201CharacterizationTest");
    assertThat(t.written().cases()).isEqualTo(r.cases());
    assertThat(t.written().files())
        .contains(
            "src/test/java/com/bank/modern/tr0201/characterization/Canonical.java",
            "src/test/resources/sysmri/tr0201/characterization.json");
    assertThat(t.ran()).isTrue();
    assertThat(t.passed()).as(Files.readString(t.log(), StandardCharsets.UTF_8)).isTrue();
    Path project = out.resolve("attempt-3/generated");
    assertThat(
            project.resolve("src/test/java/com/bank/modern/tr0201/characterization/DbState.java"))
        .content(StandardCharsets.UTF_8)
        .startsWith("// SYS-MRI")
        .contains("package com.bank.modern.tr0201.characterization;");
    assertThat(project.resolve("src/test/resources/sysmri/tr0201/characterization.json"))
        .content(StandardCharsets.UTF_8)
        .contains("\"NoticeSender.send\"", "\"TB_ACCOUNT\"", "CREATE TABLE");
    assertThat(out.resolve("report.md"))
        .content(StandardCharsets.UTF_8)
        .contains("JUnit 특성 테스트", "Tr0201CharacterizationTest", "통과 " + r.cases() + "/");

    // 같은 테스트를 알림을 빠뜨린 둘째 시도 코드에 얹으면 성공 케이스가 떨어진다 — 원본 퇴역 뒤의 회귀 안전망
    Path second = out.resolve("attempt-2/generated");
    copyTree(project.resolve("src/test"), second.resolve("src/test"));
    CharacterizationTests.Result broken =
        CharacterizationTests.run(
            new CharacterizationTests.Written(
                second, t.written().testClass(), t.written().files(), t.written().cases()),
            out.resolve("attempt-2/classes"),
            cp("sysmri.target.cp"),
            cp("sysmri.junit.cp"),
            out.resolve("attempt-2/junit"));
    assertThat(broken.passed()).isFalse();
    assertThat(broken.failed()).isEqualTo(r.attempts().get(1).failedCases().size());
    assertThat(broken.log()).content(StandardCharsets.UTF_8).contains("NoticeSender.send");
  }

  @Test
  void 원본_빈_구성의_실행_환경_값이_없으면_무엇을_줘야_하는지_말한다(@TempDir Path out) {
    assertThatThrownBy(() -> agent.run(options(out, null, Map.of()), NONE))
        .hasMessageContaining("${notice.sender}")
        .hasMessageContaining("--legacy-prop");
  }

  @Test
  void 원본에_트랜잭션_선언이_없으면_원본_결과도_문장마다_커밋된다(@TempDir Path tmp) throws IOException {
    Path copy = tmp.resolve("bench");
    copyTree(BENCH, copy);
    Path common = copy.resolve("bank-core/src/main/resources/spring/context-common.xml");
    String xml = Files.readString(common, StandardCharsets.UTF_8);
    Files.writeString(
        common, xml.replaceAll("(?s)<aop:config>.*?</aop:config>", ""), StandardCharsets.UTF_8);
    Path cases = tmp.resolve("rollback.tsv");
    Files.writeString(cases, "label\tmemo\n메모 101자\t@repeat(101,m)\n", StandardCharsets.UTF_8);

    agent(copy).run(options(tmp.resolve("out"), cases, SMS), NONE);

    String golden = Files.readString(tmp.resolve("out/golden.json"), StandardCharsets.UTF_8);
    // 하네스가 트랜잭션을 덧씌우지 않는다: 선언이 없으면 잔액 변경이 남는다(원본 동작 그대로)
    assertThat(line(golden, "메모 101자"))
        .contains("SYSTEM_ERROR", "\"db\"", "\"BALANCE\":1489500")
        .doesNotContain("TB_TRANSFER_HIST");
  }

  private static String line(String json, String needle) {
    return json.lines().filter(l -> l.contains(needle)).findFirst().orElseThrow();
  }

  private static void copyTree(Path from, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(from)) {
      for (Path p : s.toList()) {
        Path t = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(t);
        } else {
          Files.copy(p, t);
        }
      }
    }
  }
}
