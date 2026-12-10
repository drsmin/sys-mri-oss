package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 외부 연동 포트 판정 덮어쓰기(D-039): 벤치마크 원본을 컴파일해 이체 서비스 필드로 확인한다. */
class ExternalPortsRulesTest {

  private static final Path CORE = Path.of("..", "benchmark", "bank-core").normalize();
  private static final String TRANSFER = "com.bank.transfer.service.impl.TransferServiceImpl";

  @TempDir static Path classes;
  private static List<Path> libs;

  @BeforeAll
  static void compile() throws IOException {
    String v = System.getProperty("sysmri.legacy.cp");
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스").isNotBlank();
    libs = Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
    JavaBuild.Result r =
        JavaBuild.compile(
            JavaBuild.javaFiles(CORE.resolve("src/main/java")),
            libs,
            classes,
            LegacyHarness.RELEASE);
    assertThat(r.ok()).as(r.log()).isTrue();
  }

  private static List<String> ports(Map<String, Boolean> rules) {
    return ExternalPorts.detect(classes, libs, TRANSFER, rules).stream()
        .map(ExternalPorts.Port::simpleName)
        .toList();
  }

  @Test
  void 자동_판정은_알림만_포트고_DAO_로_계산하는_수수료_정책은_업무_로직이다() {
    assertThat(ports(Map.of())).containsExactly("NoticeSender");
  }

  @Test
  void 설정으로_수수료_정책을_조회형_포트로_알림을_업무_로직으로_뒤집는다() {
    List<ExternalPorts.Port> p =
        ExternalPorts.detect(
            classes,
            libs,
            TRANSFER,
            Map.of("FeePolicy", true, "com.bank.common.notice.NoticeSender", false));
    assertThat(p).extracting(ExternalPorts.Port::simpleName).containsExactly("FeePolicy");
    assertThat(p.get(0).query()).isTrue();
    assertThat(p.get(0).methods())
        .anyMatch(m -> m.startsWith("calculate(") && m.endsWith(": long"));
  }

  @Test
  void DAO_이름이나_백엔드에_없는_이름은_포트로_만들지_못한다() {
    // 원본 모듈 인터페이스가 아닌 DAO 클래스는 port 로 덮어도 포트가 아니다
    assertThat(ports(Map.of("AccountDao", true))).containsExactly("NoticeSender");
    assertThatThrownBy(() -> ports(Map.of("FeePolicyy", true)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("FeePolicyy");
  }

  @Test
  void 설정_파일의_판정은_이_거래에_없는_이름도_넘기고_명령행이_앞선다() {
    // 파일(D-041): 시스템 전체 거래에 걸친 이름 — 이체 백엔드에 없는 KftcGateway 는 오타로 보지 않는다
    Map<String, Boolean> file =
        Map.of("KftcGateway", true, "FeePolicy", true, "NoticeSender", true);
    assertThat(ExternalPorts.detect(classes, libs, TRANSFER, Map.of(), file))
        .extracting(ExternalPorts.Port::simpleName)
        .containsExactlyInAnyOrder("FeePolicy", "NoticeSender");
    assertThat(ExternalPorts.detect(classes, libs, TRANSFER, Map.of("FeePolicy", false), file))
        .extracting(ExternalPorts.Port::simpleName)
        .containsExactly("NoticeSender");
    assertThatThrownBy(
            () -> ExternalPorts.detect(classes, libs, TRANSFER, Map.of("Typo", true), file))
        .hasMessageContaining("Typo");
  }
}
