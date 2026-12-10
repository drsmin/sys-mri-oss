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
 * MCI 경유 거래(D-029)를 벤치마크에서 끝까지: 이체 내역(P03, MCI HTTP 허브)과 계좌 개설(P04, MCI TCP 고정길이 전문). 경계는 그래프의 MCI
 * 연결(인터페이스 ID·프로토콜·전문 레이아웃)에서 오고, TCP 거래는 케이스 입력을 레이아웃으로 조립·수신한 값으로 바꿔 원본·새 코드에 준다. 녹화한 첫 시도는 둘 다
 * "안 보낸 값 = null" 가정으로 빈 칸 기본값을 놓쳐 떨어지고, 두 번째 시도가 통과한다.
 */
class MciTransactionBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String HIST = "jsp:/WEB-INF/jsp/transfer/transferHistList.jsp";
  private static final String OPEN = "xscr:/xscreens/ACC/ACC0102.xml";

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

  private static AgentOptions options(String entry, Path out) {
    return options(entry, out, List.of());
  }

  private static AgentOptions options(String entry, Path out, List<Path> junit) {
    return new AgentOptions(
        entry,
        out,
        cp("sysmri.legacy.cp"),
        cp("sysmri.target.cp"),
        null,
        null,
        3,
        null,
        null,
        Map.of(),
        cp("sysmri.channel.cp"),
        junit,
        java.util.Map.of(),
        List.of(),
        null);
  }

  @Test
  void MCI_HTTP_거래는_인터페이스_ID_를_경계로_허브_뒤_서비스를_묶는다() throws IOException {
    TransactionSlice s = agent.select(HIST);
    assertThat(s.pattern()).isEqualTo("P03");
    assertThat(s.boundary().kind()).isEqualTo(Boundary.Kind.MCI_HTTP);
    assertThat(s.txCode()).isEqualTo("BNKTRH0301");
    assertThat(s.boundary().telegram()).isNull();
    // 경계(인터페이스 ID)를 부른 채널 모듈 — HTTP 응답을 그 모듈 빌드로 역직렬화해 본다(D-031)
    assertThat(s.boundary().channelModule()).endsWith(Path.of("bank-channel"));
    assertThat(s.serviceClass())
        .isEqualTo("com.bank.transfer.service.impl.TransferHistServiceImpl");
    assertThat(s.serviceMethod()).isEqualTo("getTransferHistList");
    assertThat(s.inputNames()).containsExactly("acctNo", "fromDt", "toDt");
    assertThat(s.writes()).isFalse();
  }

  @Test
  void MCI_TCP_거래는_전문_레이아웃_필드가_입력_키다() throws IOException {
    TransactionSlice s = agent.select(OPEN);
    assertThat(s.pattern()).isEqualTo("P04");
    assertThat(s.boundary().kind()).isEqualTo(Boundary.Kind.MCI_TCP);
    assertThat(s.txCode()).isEqualTo("BNKACC0102");
    assertThat(s.boundary().telegram().id()).isEqualTo("ACC0102");
    assertThat(s.boundary().telegram().fields())
        .containsExactly(
            new Telegram.Field("custNo", 10, false),
            new Telegram.Field("acctNm", 50, false),
            new Telegram.Field("initAmt", 15, true));
    // 응답 개별부 레이아웃(MCI 표 rspLayout) — 채널이 응답을 읽는 모양(D-031)
    assertThat(s.boundary().response().id()).isEqualTo("ACC0102R");
    assertThat(s.boundary().response().fields())
        .containsExactly(
            new Telegram.Field("acctNo", 14, false), new Telegram.Field("openDtm", 14, false));
    // 채널 parseResponse 는 개설 일시를 substring(헤더 + 14) 로 끝까지 읽는다 — 그래프 DEPENDS_ON 에서(D-033)
    assertThat(s.boundary().response().openField()).isEqualTo("openDtm");
    assertThat(s.serviceClass()).isEqualTo("com.bank.account.service.impl.AccountServiceImpl");
    assertThat(s.serviceMethod()).isEqualTo("openAccount");
    assertThat(s.inputs())
        .extracting(InputKey::name, InputKey::numeric)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("custNo", false),
            org.assertj.core.groups.Tuple.tuple("acctNm", false),
            org.assertj.core.groups.Tuple.tuple("initAmt", true));
    assertThat(s.writes()).isTrue();
    // 테이블 없는 계좌번호 채번(시퀀스)도 싣는다
    assertThat(s.queries())
        .extracting(SliceQuery::id)
        .contains("sqlmap:account.insertAccount", "sqlmap:account.selectNextAcctNo");
  }

  @Test
  void 이체_내역은_빈_기간_기본값_누락과_채널이_못_읽는_응답을_차례로_잡는다(@TempDir Path out) throws IOException {
    AgentReport r =
        agent.run(
            options(HIST, out),
            new DirectoryGenerator(Path.of("src/test/resources/replay/bnktrh0301")));

    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(r.attempts()).hasSize(3);
    AgentReport.Attempt first = r.attempts().get(0);
    assertThat(first.compiled()).isTrue();
    assertThat(first.feedback()).contains("fromDt 빈 문자열", "toDt 공백만");
    // 두 번째: 서비스 경계 값은 같지만 새 record 를 돌려줘 허브 응답(Java 직렬화)을 채널이 못 읽는다(D-030)
    AgentReport.Attempt second = r.attempts().get(1);
    // 채널 모듈을 채널 라이브러리로 빌드한 로더로 실제로 역직렬화해 본다 — 백엔드 모듈의 새 record 는 채널에 없다
    assertThat(second.feedback()).contains("읽지 못함", "TransferHist");
    assertThat(out.resolve("channel/classes/com/bank/channel/common/mci/MciClient.class")).exists();
    assertThat(second.failedCases()).hasSizeGreaterThan(5);
    assertThat(r.attempts().get(2).passed()).isEqualTo(r.cases());

    String golden = Files.readString(out.resolve("golden.json"), StandardCharsets.UTF_8);
    // @base 기준 값(2026-11) — 경계 밖(12-01·2025년) 내역은 빠지고 거래번호 역순
    assertThat(line(golden, "\"id\":\"c01\""))
        .contains("\"fromDt\":\"20261101\"")
        .containsSubsequence("\"trnSeq\":9003", "\"trnSeq\":9002", "\"trnSeq\":9001")
        .doesNotContain("9004", "9005");
    assertThat(line(golden, "기간 하루")).contains("9003").doesNotContain("9002");
    // 채널 MciClient 가 안 보낸 기간을 "null" 로 보내면 원본도 날짜 변환에서 실패한다
    assertThat(line(golden, "안 보낸 기간을")).contains("SYSTEM_ERROR");
    assertThat(out.resolve("brief.md"))
        .content(StandardCharsets.UTF_8)
        .contains("MCI HTTP 경유 거래다", "BNKTRH0301", "TransferHistServiceImpl");
  }

  @Test
  void 계좌_개설은_전문으로_자른_값으로_돌고_빈_칸_기본값_누락과_대외계_실명확인_누락을_잡는다(@TempDir Path out) throws IOException {
    AgentReport r =
        agent.run(
            options(OPEN, out, cp("sysmri.junit.cp")),
            new DirectoryGenerator(Path.of("src/test/resources/replay/bnkacc0102")));

    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(r.attempts()).hasSize(3);
    AgentReport.Attempt first = r.attempts().get(0);
    assertThat(first.compiled()).isTrue();
    // 계좌명 빈 칸은 다른 행(테이블 상태), 최초입금액 빈 칸은 숫자 변환 실패
    assertThat(first.feedback()).contains("acctNm 빈 문자열", "initAmt 빈 문자열", "TB_ACCOUNT");
    // 개설 일시를 ISO 문자열로 내면 형식이 달라 보인다 — 문자열 속 시각은 형식을 남겨 가린다(D-032)
    // 모든 케이스에 되풀이되므로 한 줄로 묶여 기본값 누락을 가리지 않는다
    assertThat(first.feedback())
        .contains(
            "문자열 속 시각의 형식만 다른 케이스",
            "`data.openDtm`: 원본 `<실행 시각 yyyyMMddHHmmss>` → 새 코드 `<실행 시각 ISO-8601>`");
    // 2차: 값을 돌려받는 대외계 실명확인(D-036)을 옮기지 않았다 — 호출이 비고, 불일치·확인 불가 고객도 개설해 버린다
    AgentReport.Attempt second = r.attempts().get(1);
    assertThat(second.feedback())
        .contains(
            "외부 연동 포트 호출(`ext`)이 다른 케이스", "RealNameVerifier.verify", "\"ret\":\"00\"", "E3002");
    assertThat(r.attempts().get(2).passed()).isEqualTo(r.cases());
    standaloneProject(r, out);

    String golden = Files.readString(out.resolve("golden.json"), StandardCharsets.UTF_8);
    // 원본은 진짜 어댑터를 불러 받은 값을 기록한다 — 새 코드 검증 때 같은 순서로 재생한다
    assertThat(line(golden, "실명확인 불일치"))
        .contains(
            "\"errCode\":\"E3002\"",
            "\"ext\":[{\"args\":[\"C000000009\"],\"call\":\"RealNameVerifier.verify\",\"ret\":\"01\"}]")
        .doesNotContain("\"db\"");
    assertThat(line(golden, "실명확인 불가")).contains("\"ret\":\"02\"", "(02)");
    // 고객이 없으면 실명확인까지 가지 않는다
    assertThat(line(golden, "custNo 앞뒤 공백")).doesNotContain("\"ext\"");
    assertThat(line(golden, "\"id\":\"c01\""))
        .contains("\"initAmt\":\"000000000010000\"") // 숫자 필드는 0 채움 그대로 온다
        .contains(
            "\"data\":{\"acctNo\":\"11000000000101\",\"openDtm\":\"<실행 시각 yyyyMMddHHmmss>\"}",
            "\"BALANCE\":10000",
            "\"ACCT_NM\":\"보통예금\"",
            // 테이블 문자열 컬럼 속 실행 시각(TO_CHAR(SYSDATE, 'YYYYMMDD'))도 형식을 남겨 가린다(D-033) — 자정을 넘겨도 같다
            "\"OPEN_DT\":\"<실행 시각 yyyyMMdd>\"");
    // 앞뒤 공백을 붙이면 10바이트에서 잘려 다른 고객번호가 된다(전문 흉내)
    assertThat(line(golden, "custNo 앞뒤 공백"))
        .contains("\"custNo\":\"C00000000\"", "E3001", "\"mci\":{\"rspCode\":\"99\"}");
    // 응답 전문(D-030·031·032): 수신부가 반환 Map 을 ACC0102R 로 조립하고 채널이 그대로 읽은 필드(키 정렬) — 개설 일시는 형식을 남겨 가린다
    assertThat(line(golden, "\"id\":\"c01\""))
        .contains(
            "\"mci\":{\"fields\":{\"acctNo\":\"11000000000101\","
                + "\"openDtm\":\"<실행 시각 yyyyMMddHHmmss>\"},\"rspCode\":\"00\"}");
    assertThat(line(golden, "계좌명 51자")).contains("\"acctNm\":\"" + "a".repeat(50) + "\"");
    // 전문에서 같은 값이 되는 케이스(안 보냄 = 빈 문자열)는 한 번만 돈다
    assertThat(golden).doesNotContain("custNo 보내지 않음");
    assertThat(out.resolve("brief.md"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "MCI TCP 고정길이 전문 경유 거래다",
            "`initAmt` 15 숫자",
            "쓰기 거래다",
            "레이아웃 ACC0102R = `acctNo` 14 문자 · `openDtm` 14 문자",
            "그 레이아웃으로 응답 개별부를 조립",
            "`openDtm` 는 채널이 본문 끝까지 잘라 읽는다",
            "<실행 시각 형식>",
            "값을 돌려받는 외부 연동이 있다",
            "`RealNameVerifier.verify(String custNo): String`")
        .doesNotContain("외부 부작용이 있다");
  }

  /** 통과 코드가 원본 없이 선다: JUnit 특성 테스트가 실명확인 값을 재생해 통과하고, 혼자 빌드되는 파일이 있다(D-035·036·037). */
  private static void standaloneProject(AgentReport r, Path out) {
    // 생성 프로젝트의 JUnit 특성 테스트도 원본 실명확인 값을 재생해 통과한다(D-035·036)
    assertThat(r.tests().passed()).as("JUnit 로그 %s", r.tests().log()).isTrue();
    assertThat(
            out.resolve(
                "attempt-3/generated/src/test/resources/sysmri/bnkacc0102/characterization.json"))
        .content(StandardCharsets.UTF_8)
        .contains("\"ret\":\"01\"");
    // 혼자 빌드되는 프로젝트(D-037): 검증에 쓴 Spring Boot 버전의 pom.xml · 실행 클래스 · 구현할 어댑터 안내
    Path project = out.resolve("attempt-3/generated");
    assertThat(project.resolve("pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "<artifactId>spring-boot-starter-parent</artifactId>",
            "<version>" + r.build().bootVersion() + "</version>",
            "<java.version>21</java.version>",
            "<artifactId>bnkacc0102</artifactId>");
    assertThat(r.build().bootVersion()).startsWith("3.");
    assertThat(
            project.resolve("src/main/java/com/bank/modern/bnkacc0102/Bnkacc0102Application.java"))
        .content(StandardCharsets.UTF_8)
        .contains("@SpringBootApplication");
    assertThat(project.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains("mvn test", "`RealNameVerifier`", "값을 돌려받는 조회형");
    assertThat(out.resolve("report.md")).content(StandardCharsets.UTF_8).contains("## 빌드 파일");
  }

  private static String line(String json, String needle) {
    return json.lines().filter(l -> l.contains(needle)).findFirst().orElseThrow();
  }
}
