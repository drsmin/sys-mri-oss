package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AS-IS 기준 TO-BE 검증(D-096)을 벤치마크에서 끝까지, LLM 없이: 원본 bank-core 의 계좌 목록(AC0101)·이체(TR0201)를 기록하고, 사람이
 * 손으로 옮긴 TO-BE({@code benchmark-tobe/deposit-tobe}: Boot 3·JdbcClient, 패키지·클래스·필드·오류 코드·URL 이 다름)에
 * JUnit 을 생성해 돌린다 — 전부 통과. 의도적 차이 넷을 넣은 변형({@code deposit-tobe-drift})은 그 차이만 잡는다. 실행 중인 서버에 리플레이해도
 * 같다(서버 밖에서 못 보는 외부 연동만 빼고).
 */
class ToBeVerificationBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path TOBE = Path.of("..", "benchmark-tobe").normalize();

  @TempDir static Path work;
  private static List<ToBeTests.Source> sources;

  @BeforeAll
  static void record() throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(BENCH).graph();
    ClassLoader cl = ToBeVerificationBenchmarkTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    DifficultyResult d =
        new DifficultyScorer(
                q, c, TechStack.of(g, EolTable.load(cl, List.of())), DifficultyWeights.defaults())
            .score();
    ModernizationAgent agent = new ModernizationAgent(g, c, d, BENCH);
    AsIsRecord ac = agent.record(options(null, null, Map.of(), work.resolve("record/AC0101")));
    AsIsRecord tr =
        agent.record(
            options(
                "ria:/screens/TR/TR0201.xml",
                "TR0201",
                Map.of("notice.sender", "smsNoticeSender"),
                work.resolve("record/TR0201")));
    Path maps = TOBE.resolve("deposit-tobe/sysmri");
    sources =
        List.of(
            ToBeTests.Source.read(
                work.resolve("record/AC0101"), maps.resolve("AC0101.mapping.properties")),
            ToBeTests.Source.read(
                work.resolve("record/TR0201"), maps.resolve("TR0201.mapping.properties")));
    assertThat(ac.cases()).hasSize(9);
    assertThat(tr.cases()).hasSize(38);
  }

  private static AgentOptions options(
      String entry, String tx, Map<String, String> props, Path out) {
    return new AgentOptions(
        entry,
        out,
        cp("sysmri.legacy.cp"),
        List.of(),
        null,
        null,
        1,
        tx,
        null,
        props,
        List.of(),
        List.of(),
        Map.of(),
        List.of(),
        null);
  }

  private static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  @Test
  void 기록은_매핑_초안을_남기고_원본이_낸_오류_코드_외부_연동_테이블을_적는다() throws IOException {
    AsIsRecord tr = AsIsRecord.read(work.resolve("record/TR0201"));
    assertThat(tr.errorCodes()).containsOnlyKeys("E1001", "E1002", "E1003", "E1004", "E1005");
    assertThat(tr.ports()).containsExactly("NoticeSender.send");
    assertThat(work.resolve("record/TR0201/mapping.properties"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "tobe.call = TODO",
            "in.fromAcctNo = fromAcctNo",
            "err.E1003 = E1003",
            "ext.NoticeSender.send = ",
            "db.tables = TB_ACCOUNT");
  }

  @Test
  void 손으로_옮긴_TO_BE_는_빈_메서드와_MockMvc_JUnit_모두_통과한다() throws IOException {
    Path project = project("pass", null);
    ToBeTests.Written w = write(project);
    assertThat(w.testClasses())
        .containsExactly(
            "com.acme.deposit.asis.Ac0101AsIsTest",
            "com.acme.deposit.asis.Ac0101AsIsHttpTest",
            "com.acme.deposit.asis.Tr0201AsIsTest",
            "com.acme.deposit.asis.Tr0201AsIsHttpTest");
    // 사람이 읽고 고치는 모양: 호출은 한 곳, 케이스마다 @Test 에 AS-IS 입력·기대값
    assertThat(project.resolve("src/test/java/com/acme/deposit/asis/Tr0201AsIsTest.java"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "return target.transfer(CHECK.bind(in, TransferRequest.class));",
            "@DisplayName(\"c33 잔액 경계 — 1원 모자람\")",
            "\"errCode\":\"E1003\"",
            "NotificationPort notificationPortAsIs()");

    ToBeTests.Run r = run(w, project, "pass");
    assertThat(r.compiled()).as(read(r.log())).isTrue();
    assertThat(r.results().rows()).hasSize(94);
    assertThat(r.results().failed()).as(r.results().markdown("pass", List.of())).isZero();
    assertThat(read(r.log())).contains("94 tests successful");
  }

  @Test
  void 의도적_차이는_그_케이스에서만_그_자리로_잡힌다() throws IOException {
    Path project = project("drift", TOBE.resolve("deposit-tobe-drift"));
    ToBeTests.Run r = run(write(project), project, "drift");
    List<ToBeResults.Row> bad = r.results().rows().stream().filter(x -> !x.pass()).toList();

    // [차이 1] 휴면 계좌가 빠짐 — 휴면 계좌가 있는 고객(c01·c05)만, 빈 메서드·MockMvc 둘 다
    assertThat(failed(bad, "ac0101")).containsOnly("c01", "c05");
    assertThat(diff(bad, "ac0101", "c01", "bean"))
        .anyMatch(s -> s.startsWith("data[] 빠짐:") && s.contains("11000000000004"));
    // [차이 2] 트랜잭션 없음 — 메모 101자에서 원본은 되돌리고 TO-BE 는 잔액 변경이 남는다
    assertThat(diff(bad, "tr0201", "c38", "bean")).anyMatch(s -> s.startsWith("db: 없음 →"));
    // [차이 3] 100만 원 구간 수수료
    assertThat(diff(bad, "tr0201", "c35", "http"))
        .contains("data.fee: 1000 → 500", "data.balance: 499000 → 499500");
    // [차이 4] 알림 문구 — 성공 케이스마다 ext 만 다르다
    assertThat(diff(bad, "tr0201", "c01", "bean"))
        .containsExactly("ext[0].args[1]: \"출금 10000원 (수수료 500원)\" → \"출금 10000원(수수료 500원)\"");
    // 실패 케이스(오류 코드)는 그대로 통과 — 차이가 없는 곳은 조용하다
    assertThat(failed(bad, "tr0201")).doesNotContain("c02", "c19", "c25", "c33");
  }

  @Test
  void 실행_중인_TO_BE_서버에_리플레이하면_응답과_테이블_차이를_보고_외부_연동은_못_본다() throws Exception {
    Path pass = project("replay-pass", null);
    ToBeResults ok = replay(pass, "replay-pass");
    assertThat(ok.rows()).hasSize(47);
    assertThat(ok.failed()).as(ok.markdown("pass", List.of())).isZero();

    Path drift = project("replay-drift", TOBE.resolve("deposit-tobe-drift"));
    ToBeResults bad = replay(drift, "replay-drift");
    assertThat(bad.rows().stream().filter(x -> !x.pass()).map(x -> x.tx() + ":" + x.id()))
        .containsExactlyInAnyOrder("ac0101:c01", "ac0101:c05", "tr0201:c35", "tr0201:c38");
    assertThat(work.resolve("replay-drift/out/report.md"))
        .content(StandardCharsets.UTF_8)
        .contains("| **합계** |  | **47** | **43** | **4** |");
  }

  @Test
  void 스웨거_없는_AS_IS_명세는_TO_BE_경로에_기록_케이스를_요청_응답_예시로_단다() throws IOException {
    List<Path> files = AsIsOpenApi.write(sources, "http://localhost:8080", work.resolve("openapi"));
    String json = read(files.get(0));
    assertThat(json)
        .contains(
            "\"openapi\": \"3.0.3\"",
            "\"/api/v1/transfers\"",
            "\"/api/v1/accounts\"",
            "\"in\": \"query\"")
        // 요청 예시는 TO-BE 이름으로, 응답 예시는 AS-IS 가 낸 값
        .contains("\"fromAccount\":\"11000000000003\"", "\"errCode\":\"E1003\"");
    assertThat(JsonText.parse(json)).isInstanceOf(Map.class);
    assertThat(files.get(1))
        .content(StandardCharsets.UTF_8)
        .contains("SwaggerUIBundle", "openapi.json");
  }

  // ------------------------------------------------------------------

  /** TO-BE 한 벌: 원본 폴더 복사(+ 덮어쓸 변형) → 컴파일. */
  private static Path project(String name, Path overlay) throws IOException {
    Path p = work.resolve(name + "/project");
    copy(TOBE.resolve("deposit-tobe"), p);
    if (overlay != null) {
      copy(overlay.resolve("src"), p.resolve("src"));
    }
    JavaBuild.Result r =
        JavaBuild.compile(
            JavaBuild.javaFiles(p.resolve("src/main/java")),
            cp("sysmri.target.cp"),
            p.resolve("target/classes"),
            21);
    assertThat(r.ok()).as(r.log()).isTrue();
    copy(p.resolve("src/main/resources"), p.resolve("target/classes"));
    return p;
  }

  private static ToBeTests.Written write(Path project) throws IOException {
    List<Path> cp = new ArrayList<>(List.of(project.resolve("target/classes")));
    cp.addAll(cp("sysmri.tobe.test.cp"));
    try (URLClassLoader tobe =
        new URLClassLoader(
            cp.stream().map(ToBeVerificationBenchmarkTest::url).toArray(java.net.URL[]::new),
            ClassLoader.getPlatformClassLoader())) {
      return ToBeTests.write(project, sources, tobe);
    }
  }

  private static ToBeTests.Run run(ToBeTests.Written w, Path project, String name)
      throws IOException {
    List<Path> cp = new ArrayList<>(List.of(project.resolve("target/classes")));
    cp.addAll(cp("sysmri.tobe.test.cp"));
    return ToBeTests.run(w, cp, cp("sysmri.junit.cp"), work.resolve(name + "/junit"));
  }

  /** TO-BE 서버를 별도 JVM 으로 띄우고(H2 AUTO_SERVER 파일 DB) 리플레이한다. */
  private static ToBeResults replay(Path project, String name) throws Exception {
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort();
    }
    String db =
        "jdbc:h2:file:"
            + work.resolve(name + "/db/tobe").toAbsolutePath()
            + ";AUTO_SERVER=TRUE;MODE=Oracle";
    List<Path> cp = new ArrayList<>(List.of(project.resolve("target/classes")));
    cp.addAll(cp("sysmri.target.cp"));
    Path log = work.resolve(name + "/server.log");
    Process p =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                String.join(File.pathSeparator, cp.stream().map(Path::toString).toList()),
                "com.acme.deposit.DepositApplication",
                "--server.port=" + port,
                "--spring.datasource.url=" + db)
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start();
    try {
      for (int i = 0; i < 120 && !read(log).contains("Started DepositApplication"); i++) {
        assertThat(p.isAlive()).as(read(log)).isTrue();
        Thread.sleep(500);
      }
      List<Path> h2 =
          cp("sysmri.target.cp").stream()
              .filter(x -> x.getFileName().toString().startsWith("h2-"))
              .toList();
      return ToBeReplay.run(
          sources,
          new ToBeReplay.Options(
              URI.create("http://localhost:" + port), db, h2, Duration.ofSeconds(30)),
          work.resolve(name + "/out"));
    } finally {
      p.destroy();
      p.waitFor();
    }
  }

  private static List<String> failed(List<ToBeResults.Row> bad, String tx) {
    return bad.stream().filter(x -> x.tx().equals(tx)).map(ToBeResults.Row::id).distinct().toList();
  }

  private static List<String> diff(List<ToBeResults.Row> bad, String tx, String id, String via) {
    ToBeResults.Row r =
        bad.stream()
            .filter(x -> x.tx().equals(tx) && x.id().equals(id) && x.via().equals(via))
            .findFirst()
            .orElseThrow();
    return ToBeResults.differences(r.expected(), r.actual());
  }

  private static void copy(Path from, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(from)) {
      for (Path f : s.toList()) {
        Path t = to.resolve(from.relativize(f).toString());
        if (Files.isDirectory(f)) {
          Files.createDirectories(t);
        } else {
          Files.createDirectories(t.getParent());
          Files.copy(f, t, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
      }
    }
  }

  private static String read(Path f) throws IOException {
    return Files.isRegularFile(f) ? Files.readString(f, StandardCharsets.UTF_8) : "";
  }

  private static java.net.URL url(Path p) {
    try {
      return p.toUri().toURL();
    } catch (java.net.MalformedURLException e) {
      throw new IllegalArgumentException(e);
    }
  }
}
