package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 비정형 거래(D-030): 잔액 조회 AC0103 은 거래코드가 서비스 없이 DAO 를 바로 가리킨다(패턴 P01 부분 일치). 백엔드 = DAO 메서드, 새 코드는 서비스를
 * 세우되 동작은 DAO 그대로여야 한다. SQL 의 SYSDATE 는 원본·새 코드가 다른 순간에 찍으므로 {@code <실행 시각>} 으로 본다.
 */
class IrregularDaoDirectBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String BALANCE = "jsp:/WEB-INF/jsp/account/balance.jsp";

  private static ModernizationAgent agent;

  @BeforeAll
  static void load() throws IOException {
    agent = TransferWriteTxBenchmarkTest.agent(BENCH);
  }

  private static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  @Test
  void 거래코드가_DAO_를_바로_가리키면_DAO_메서드가_백엔드다() throws IOException {
    TransactionSlice s = agent.select(BALANCE);
    assertThat(s.pattern()).isEqualTo("P01");
    assertThat(s.boundary().kind()).isEqualTo(Boundary.Kind.TX);
    assertThat(s.txCode()).isEqualTo("AC0103");
    assertThat(s.daoDirect()).isTrue();
    assertThat(s.serviceClass()).isEqualTo("com.bank.account.dao.AccountDao");
    assertThat(s.serviceMethod()).isEqualTo("selectBalance");
    assertThat(s.inputNames()).containsExactly("acctNo");
    assertThat(s.writes()).isFalse();
    assertThat(Brief.volatileTime(s)).isTrue();
  }

  @Test
  void 채널을_건너뛴_위젯도_같은_거래코드_뒤_서비스를_옮긴다() throws IOException {
    // 브라우저가 백엔드 /tx.do 를 바로 부른다(CH_CONTROLLER 누락) — 경계는 같은 AC0101 이라 계좌 조회 화면과 같은 백엔드다
    TransactionSlice s = agent.select("jsp:/WEB-INF/jsp/main/mainWidget.jsp");
    TransactionSlice list = agent.select("jsp:/WEB-INF/jsp/account/accountList.jsp");
    assertThat(s.txCode()).isEqualTo("AC0101");
    assertThat(s.daoDirect()).isFalse();
    assertThat(s.serviceClass()).isEqualTo(list.serviceClass());
    assertThat(s.serviceMethod()).isEqualTo(list.serviceMethod());
  }

  @Test
  void 서비스_관행을_덧붙인_첫_시도를_잡고_DAO_그대로인_두번째_시도가_통과한다(@TempDir Path out) throws IOException {
    AgentReport r =
        agent.run(
            new AgentOptions(
                BALANCE,
                out,
                cp("sysmri.legacy.cp"),
                cp("sysmri.target.cp"),
                null,
                null,
                3,
                null,
                null,
                Map.of(),
                List.of(),
                List.of(),
                java.util.Map.of(),
                List.of(),
                null),
            new DirectoryGenerator(Path.of("src/test/resources/replay/ac0103")));

    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(r.attempts()).hasSize(2);
    AgentReport.Attempt first = r.attempts().get(0);
    assertThat(first.compiled()).isTrue();
    // trim·"없음" 오류를 덧붙이면 앞뒤 공백·빈 값·보내지 않음·없는 값이 달라진다
    assertThat(first.failedCases()).hasSize(5);
    assertThat(first.feedback()).contains("acctNo 앞뒤 공백", "E1001");
    assertThat(r.attempts().get(1).passed()).isEqualTo(r.cases());

    String golden = Files.readString(out.resolve("golden.json"), StandardCharsets.UTF_8);
    // 최종 거래 시각이 없는 계좌는 SQL 이 SYSDATE 를 낸다 — 값 대신 실행 시각 표지
    assertThat(line(golden, "\"id\":\"c01\""))
        .contains("\"balance\":1500000", "\"lastTrnDtm\":\"" + DbState.NOW + "\"");
    assertThat(line(golden, "acctNo 앞뒤 공백")).contains("{\"errCode\":\"0000\"}");
    assertThat(golden).doesNotContain("\"mci\"");
    assertThat(out.resolve("brief.md"))
        .content(StandardCharsets.UTF_8)
        .contains("비정형 거래다 — 경계가 서비스 없이 DAO 를 바로 부른다", "`AccountDao#selectBalance`")
        .contains("`" + DbState.NOW + "` = 거래가 도는 동안 찍힌 시각");
  }

  private static String line(String json, String needle) {
    return json.lines().filter(l -> l.contains(needle)).findFirst().orElseThrow();
  }
}
