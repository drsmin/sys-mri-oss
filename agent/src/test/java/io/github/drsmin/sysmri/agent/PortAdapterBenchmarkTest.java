package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * 이미 모은 프로젝트에 거래 더하기(D-045)와 운영 어댑터 옮기기(D-044)를 벤치마크에서 끝까지. 계좌 조회·이체 둘을 모은 뒤 계좌 개설과 이체 복제(같은 알림 포트를
 * 쓰는 둘째 거래 흉내)를 더하고 — 이미 모은 이체의 알림 포트가 공통 패키지로 옮겨진다 — 대외계 실명확인·SMS 알림의 원본 구현을 어댑터로 옮긴다. 마지막에 거래 넷의
 * 특성 테스트와 어댑터 테스트 둘이 한 JVM 에서 모두 통과한다.
 */
class PortAdapterBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path REPLAY = Path.of("src/test/resources/replay");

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

  private static Path modernize(String entry, String tx, String replay, Path out)
      throws IOException {
    AgentOptions o =
        new AgentOptions(
            entry,
            out,
            cp("sysmri.legacy.cp"),
            cp("sysmri.target.cp"),
            null,
            null,
            3,
            tx,
            null,
            tx == null ? Map.of() : Map.of("notice.sender", "smsNoticeSender"),
            cp("sysmri.channel.cp"),
            List.of(),
            Map.of(),
            List.of(),
            null);
    AgentReport r = agent.run(o, new DirectoryGenerator(REPLAY.resolve(replay)));
    assertThat(r.status()).as(entry).isEqualTo(AgentReport.Status.PASSED);
    return out;
  }

  private static PortAdapters.Options adapt(Path app, String port, String impl, Path out) {
    return new PortAdapters.Options(
        app,
        port,
        BENCH,
        out,
        cp("sysmri.legacy.cp"),
        cp("sysmri.target.cp"),
        cp("sysmri.junit.cp"),
        impl,
        3);
  }

  @Test
  void 모은_프로젝트에_거래를_더하고_원본_어댑터_둘을_옮기면_거래_넷과_어댑터_둘의_테스트가_모두_통과한다(@TempDir Path tmp)
      throws IOException {
    Path ac =
        modernize("jsp:/WEB-INF/jsp/account/accountList.jsp", null, "ac0101", tmp.resolve("ac"));
    Path tr = modernize("ria:/screens/TR/TR0201.xml", "TR0201", "tr0201", tmp.resolve("tr"));
    Path open =
        modernize("xscr:/xscreens/ACC/ACC0102.xml", null, "bnkacc0102", tmp.resolve("open"));
    Path twin =
        ProjectAssemblyBenchmarkTest.clone(ProjectAssembly.generated(tr), tmp.resolve("tr0201b"));
    Path app = tmp.resolve("app");
    ProjectAssembly.assemble(List.of(ac, tr), app, "bank-modern", null);
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201/NoticeSender.java")).exists();

    ProjectExtension.Extension x = ProjectExtension.extend(app, List.of(open, twin));
    assertThat(x.added()).containsExactly("BNKACC0102", "TR0201B");
    assertThat(x.result().modules()).containsExactly("AC0101", "TR0201", "BNKACC0102", "TR0201B");
    // 이미 모은 이체의 포트·DAO·VO 도 더한 복제와 함께 공통 패키지로(D-043·061)
    assertThat(x.deleted())
        .containsExactly(
            "src/main/java/com/bank/modern/tr0201/NoticeSender.java",
            "src/main/java/com/bank/modern/tr0201/TransferException.java",
            "src/main/java/com/bank/modern/tr0201/TransferRepository.java",
            "src/main/java/com/bank/modern/tr0201/TransferRequest.java",
            "src/main/java/com/bank/modern/tr0201/TransferResult.java");
    assertThat(x.result().common()).hasSize(4).allMatch(c -> c.endsWith("← TR0201, TR0201B"));
    assertThat(x.result().shared())
        .containsExactly("com.bank.common.notice.NoticeSender → com.bank.modern.port.NoticeSender");
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201/TransferService.java"))
        .content(StandardCharsets.UTF_8)
        .contains("import com.bank.modern.port.NoticeSender;");
    assertThat(app.resolve("src/test/resources/sysmri/tr0201/characterization.json"))
        .content(StandardCharsets.UTF_8)
        .contains("\"portsPackage\": \"com.bank.modern.port\"");
    assertThat(app.resolve("pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains("거래 4개를 모은 프로젝트", "AC0101, TR0201, BNKACC0102, TR0201B");
    assertThatThrownBy(() -> ProjectExtension.extend(app, List.of(open)))
        .hasMessageContaining("이미 모은 거래다", "--replace");

    adaptBoth(app, tmp);

    // 거래 넷의 특성 테스트 + 어댑터 테스트 둘을 mvn test 처럼 한 JVM 에서
    Path classes = tmp.resolve("classes");
    JavaBuild.Result built =
        JavaBuild.compile(
            JavaBuild.javaFiles(app.resolve("src/main/java")), cp("sysmri.target.cp"), classes, 21);
    assertThat(built.ok()).as(built.log()).isTrue();
    List<String> tx =
        List.of(
            "com.bank.modern.ac0101.characterization.Ac0101CharacterizationTest",
            "com.bank.modern.tr0201.characterization.Tr0201CharacterizationTest",
            "com.bank.modern.bnkacc0102.characterization.Bnkacc0102CharacterizationTest",
            "com.bank.modern.tr0201b.characterization.Tr0201CharacterizationTest");
    int total = 0;
    for (String t : tx) {
      total += ProjectAssemblyBenchmarkTest.cases(app, t);
    }
    total += 9 + 11;
    CharacterizationTests.Result t =
        CharacterizationTests.run(
            new CharacterizationTests.Written(
                app,
                String.join(",", tx)
                    + ",com.bank.modern.adapter.KftcRealNameVerifierTest"
                    + ",com.bank.modern.adapter.SmsNoticeSenderTest",
                List.of(),
                total),
            classes,
            cp("sysmri.target.cp"),
            cp("sysmri.junit.cp"),
            tmp.resolve("junit"));
    assertThat(t.passed()).as(Files.readString(t.log(), StandardCharsets.UTF_8)).isTrue();
    assertThat(t.succeeded()).isEqualTo(total).isGreaterThan(90);
  }

  /** 실명확인(경계값으로 잡는 실수 → 통과)·SMS(원본 유틸 참조 → 통과, 구현 둘이라 --impl). */
  private static void adaptBoth(Path app, Path tmp) throws IOException {
    PortAdapters.Report rn =
        PortAdapters.run(
            adapt(app, "RealNameVerifier", null, tmp.resolve("adapt-rn")),
            new DirectoryGenerator(REPLAY.resolve("adapter-realname")));
    assertThat(rn.passed()).isTrue();
    assertThat(rn.iface()).isEqualTo("com.bank.modern.bnkacc0102.RealNameVerifier");
    assertThat(rn.adapter()).isEqualTo("com.bank.modern.adapter.KftcRealNameVerifier");
    assertThat(rn.attempts()).extracting(AdapterTrial.Attempt::matched).containsExactly(7, 9);
    assertThat(rn.cases()).isEqualTo(9);
    assertThat(rn.junitSucceeded()).isEqualTo(9);
    assertThat(tmp.resolve("adapt-rn/attempt-1/feedback.md"))
        .content(StandardCharsets.UTF_8)
        .contains("verify(null)`: 원본 = \"02\", 새 = 오류 NullPointerException");
    assertThat(tmp.resolve("adapt-rn/brief.md"))
        .content(StandardCharsets.UTF_8)
        .contains("기록: 거래 BNKACC0102 c19", "`verify(\"C000000009\")` | \"01\"");

    assertThatThrownBy(
            () ->
                PortAdapters.run(
                    adapt(app, "NoticeSender", null, tmp.resolve("x")),
                    new DirectoryGenerator(REPLAY.resolve("adapter-sms"))))
        .hasMessageContaining("--impl", "PushNoticeSender", "SmsNoticeSender");
    PortAdapters.Report sms =
        PortAdapters.run(
            adapt(app, "NoticeSender", "SmsNoticeSender", tmp.resolve("adapt-sms")),
            new DirectoryGenerator(REPLAY.resolve("adapter-sms")));
    assertThat(sms.passed()).isTrue();
    assertThat(sms.iface()).isEqualTo("com.bank.modern.port.NoticeSender");
    assertThat(sms.attempts())
        .extracting(AdapterTrial.Attempt::compiled)
        .containsExactly(false, true);
    assertThat(tmp.resolve("adapt-sms/attempt-1/feedback.md"))
        .content(StandardCharsets.UTF_8)
        .contains("원본 패키지 `com.bank.common.util`");
    // 기록 5(이체 성공 케이스의 알림 인자 — 이체 둘이 같은 인자로 부른 것은 한 번) + 경계 6(문자열 인자 둘 × null·빈 값·공백)
    assertThat(sms.cases()).isEqualTo(11);
    assertThat(sms.junitSucceeded()).isEqualTo(sms.cases());

    assertThatThrownBy(
            () ->
                PortAdapters.run(
                    adapt(app, "RealNameVerifier", null, tmp.resolve("again")),
                    new DirectoryGenerator(REPLAY.resolve("adapter-realname"))))
        .hasMessageContaining("이미 어댑터가 있다");
    ProjectState st = ProjectState.read(app).orElseThrow();
    assertThat(st.adapters())
        .containsOnlyKeys(
            "com.bank.common.notice.NoticeSender", "com.bank.common.realname.RealNameVerifier");
    assertThat(app.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains("어댑터 `com.bank.modern.adapter.SmsNoticeSender`", "거래 TR0201, TR0201B 공통");
  }

  @Test
  void 어댑터가_붙은_거래_포트를_공통_패키지로_옮기게_되면_거래를_더하지_않는다(@TempDir Path tmp) throws IOException {
    Path ac =
        modernize("jsp:/WEB-INF/jsp/account/accountList.jsp", null, "ac0101", tmp.resolve("ac"));
    Path tr = modernize("ria:/screens/TR/TR0201.xml", "TR0201", "tr0201", tmp.resolve("tr"));
    Path twin =
        ProjectAssemblyBenchmarkTest.clone(ProjectAssembly.generated(tr), tmp.resolve("tr0201b"));
    Path app = tmp.resolve("app");
    ProjectAssembly.assemble(List.of(ac, tr), app, "bank-modern", null);
    ProjectState.read(app)
        .orElseThrow()
        .withAdapter(
            "com.bank.common.notice.NoticeSender",
            new ProjectState.Adapter(
                "com.bank.modern.adapter.SmsNoticeSender", "x.SmsNoticeSender", "x.T", 1))
        .write(app);
    assertThatThrownBy(() -> ProjectExtension.extend(app, List.of(twin)))
        .hasMessageContaining("어댑터 com.bank.modern.adapter.SmsNoticeSender 가 붙은 포트");
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201/NoticeSender.java")).exists();
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201b")).doesNotExist();
    assertThatThrownBy(() -> ProjectExtension.extend(tmp.resolve("ac"), List.of(twin)))
        .hasMessageContaining("sysmri assemble 로 모은 프로젝트가 아니다");
  }
}
