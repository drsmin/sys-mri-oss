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
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 모은 프로젝트에서 거래 빼기·갈아 끼우기(D-051)를 벤치마크에서. 계좌 조회·이체·이체 복제(같은 알림 포트)·계좌 개설(MCI TCP)을 모은 뒤 이체 둘을 빼면
 * 조회·개설 둘만 모은 프로젝트와 파일이 같다 — 안 쓰게 된 공통 포트도, 조회까지 빼면 /tx.do 입구도 지워진다. 갈아 끼우면 옛 거래 파일은 지우고 새 것을 그 자리에
 * 두며, 거래 포트에 붙은 어댑터가 구현하는 인터페이스가 새 거래에 없거나 빼는 거래만 쓰는 포트에 어댑터가 있으면 거절한다.
 */
class ProjectSwapBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path REPLAY = Path.of("src/test/resources/replay");
  private static final String BASE = "com.bank.modern";
  private static final String OPEN_PKG = "src/main/java/com/bank/modern/bnkacc0102/";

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
            List.of(),
            List.of(),
            Map.of(),
            List.of(),
            null);
    AgentReport r = agent.run(o, new DirectoryGenerator(REPLAY.resolve(replay)));
    assertThat(r.status()).as(entry).isEqualTo(AgentReport.Status.PASSED);
    return out;
  }

  @Test
  void 거래를_빼고_갈아_끼운다(@TempDir Path tmp) throws IOException {
    Path ac =
        modernize("jsp:/WEB-INF/jsp/account/accountList.jsp", null, "ac0101", tmp.resolve("ac"));
    Path tr = modernize("ria:/screens/TR/TR0201.xml", "TR0201", "tr0201", tmp.resolve("tr"));
    Path open =
        modernize("xscr:/xscreens/ACC/ACC0102.xml", null, "bnkacc0102", tmp.resolve("open"));
    Path twin =
        ProjectAssemblyBenchmarkTest.clone(ProjectAssembly.generated(tr), tmp.resolve("tr0201b"));
    Path app = tmp.resolve("app");
    ProjectAssembly.assemble(List.of(ac, tr, twin, open), app, "bank-modern", BASE);
    Path shared = app.resolve("src/main/java/com/bank/modern/port/NoticeSender.java");
    assertThat(shared).exists();

    // 갈아 끼우기: 같은 거래코드의 새 판 — 옛 판에만 있던 파일은 지우고, 바뀐 파일은 새 원문으로
    assertThatThrownBy(() -> ProjectExtension.extend(app, List.of(open)))
        .hasMessageContaining("이미 모은 거래다", "--replace");
    Files.writeString(
        app.resolve(OPEN_PKG + "Leftover.java"),
        "package com.bank.modern.bnkacc0102;\nclass Leftover {}\n");
    Path v2 = copy(ProjectAssembly.generated(open), tmp.resolve("open-v2"));
    Path svc = v2.resolve(OPEN_PKG + "AccountOpenService.java");
    Files.writeString(
        svc, Files.readString(svc).replace("[BNKACC0102] 계좌 개설.", "[BNKACC0102] 계좌 개설(2판)."));
    ProjectExtension.Extension x = ProjectExtension.extend(app, List.of(v2), true);
    assertThat(x.added()).containsExactly("BNKACC0102");
    assertThat(x.result().modules()).containsExactly("AC0101", "TR0201", "TR0201B", "BNKACC0102");
    assertThat(x.deleted()).containsExactly(OPEN_PKG + "Leftover.java");
    // 갈아 끼운 거래도 공통 테스트 지원 파일을 쓴다 — 지원 파일은 다시 쓰지도 지우지도 않는다(D-064)
    assertThat(x.result().kit()).containsExactly("AC0101", "TR0201", "TR0201B", "BNKACC0102");
    assertThat(x.written()).noneMatch(w -> w.contains("/characterization/TargetTxProbe.java"));
    assertThat(x.written()).contains(OPEN_PKG + "AccountOpenService.java");
    assertThat(app.resolve(OPEN_PKG + "AccountOpenService.java"))
        .content(StandardCharsets.UTF_8)
        .contains("계좌 개설(2판)");
    assertThatThrownBy(() -> ProjectExtension.extend(app, List.of(), true))
        .hasMessageContaining("더할 거래가 없다");

    // 거래 포트에 붙은 어댑터: 새 판에 그 인터페이스가 없으면 갈아 끼우지 않고, 그 포트만 쓰는 거래는 빼지 않는다
    ProjectState st = ProjectState.read(app).orElseThrow();
    st.withAdapter(
            "com.bank.common.realname.RealNameVerifier",
            new ProjectState.Adapter(
                "com.bank.modern.adapter.KftcRealNameVerifier", "x.Kftc", "x.T", 1))
        .write(app);
    Path v3 = copy(v2, tmp.resolve("open-v3"));
    Files.delete(v3.resolve(OPEN_PKG + "RealNameVerifier.java"));
    assertThatThrownBy(() -> ProjectExtension.extend(app, List.of(v3), true))
        .hasMessageContaining(
            "com.bank.modern.bnkacc0102.RealNameVerifier", "갈아 끼울 BNKACC0102 에 없다");
    assertThatThrownBy(() -> ProjectExtension.drop(app, List.of("BNKACC0102")))
        .hasMessageContaining("빼는 거래만 쓰는 포트 com.bank.common.realname.RealNameVerifier");
    st.write(app);

    dropThree(app, ProjectAssembly.generated(ac), v2, tmp);
  }

  /**
   * 빼기: 복제를 빼면 공통 포트는 이체가 아직 쓴다 → 남고, 이체까지 빼면 지운다 — 남은 것 = 조회·2판 개설 둘만 모은 프로젝트. 조회까지 빼면 /tx.do 입구도
   * 지운다.
   */
  private static void dropThree(Path app, Path ac, Path v2, Path tmp) throws IOException {
    Path shared = app.resolve("src/main/java/com/bank/modern/port/NoticeSender.java");
    ProjectExtension.Extension d1 = ProjectExtension.drop(app, List.of("TR0201B"));
    assertThat(d1.result().modules()).containsExactly("AC0101", "TR0201", "BNKACC0102");
    assertThat(d1.deleted())
        .contains("sysmri/modules/TR0201B.properties", LegacyCompat.DIR + "TR0201B.json")
        .anyMatch(p -> p.startsWith("src/main/java/com/bank/modern/tr0201b/"))
        .noneMatch(p -> p.contains("/port/"));
    assertThat(shared).exists();
    assertThat(app.resolve("pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains("AC0101, TR0201, BNKACC0102");
    assertThatThrownBy(() -> ProjectExtension.drop(app, List.of("XX0000")))
        .hasMessageContaining("뺄 거래가 프로젝트에 없다: [XX0000]");
    assertThatThrownBy(() -> ProjectExtension.drop(app, List.of("AC0101", "TR0201", "BNKACC0102")))
        .hasMessageContaining("모두 뺄 수는 없다");
    ProjectExtension.Extension d2 = ProjectExtension.drop(app, List.of("TR0201"));
    assertThat(d2.deleted()).contains("src/main/java/com/bank/modern/port/NoticeSender.java");
    assertThat(ProjectState.read(app).orElseThrow().shared()).isEmpty();
    Path two = tmp.resolve("two");
    ProjectAssembly.assemble(List.of(ac, v2), two, "bank-modern", BASE);
    assertThat(tree(app)).isEqualTo(tree(two));

    ProjectExtension.Extension d3 = ProjectExtension.drop(app, List.of("AC0101"));
    assertThat(d3.deleted())
        .contains(LegacyCompat.gatewayPath(BASE), LegacyCompat.DIR + "AC0101.json");
    assertThat(app.resolve(LegacyCompat.classPath(BASE, LegacyCompat.WIRE))).exists();
    assertThat(app.resolve(LegacyCompat.classPath(BASE, LegacyCompat.MCI_TCP))).exists();
    // 거래 하나만 남아도 이미 있는 공통 테스트 지원 파일은 그대로 쓴다
    assertThat(d3.result().kit()).containsExactly("BNKACC0102");
    assertThat(app.resolve("src/test/java/com/bank/modern/characterization/TargetTxProbe.java"))
        .exists();

    Path classes = tmp.resolve("classes");
    JavaBuild.Result built =
        JavaBuild.compile(
            JavaBuild.javaFiles(app.resolve("src/main/java")), cp("sysmri.target.cp"), classes, 21);
    assertThat(built.ok()).as(built.log()).isTrue();
  }

  private static Map<String, String> tree(Path root) throws IOException {
    Map<String, String> out = new TreeMap<>();
    try (Stream<Path> s = Files.walk(root)) {
      for (Path p : s.filter(Files::isRegularFile).toList()) {
        out.put(root.relativize(p).toString().replace('\\', '/'), Files.readString(p));
      }
    }
    return out;
  }

  private static Path copy(Path from, Path to) throws IOException {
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
    return to;
  }
}
