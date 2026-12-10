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
 * REST API 의 AS-IS 기준 TO-BE 검증(D-097)을 가상 벤치에서 끝까지, LLM 없이: 원본 {@code
 * benchmark-rest/inquiry-api}(Boot 2 + MyBatis 3)의 API 넷을 Boot 자동 구성 없이 돌려 HTTP 응답을 기록하고, 사람이 옮긴
 * TO-BE({@code benchmark-tobe/inquiry-tobe}: URL·봉투·HTTP 상태·필드·날짜 타입이 다른 문의 API 셋 + 봉투를 그대로 둔 지점
 * API)에 JUnit 을 생성해 돌린다 — 전부 통과. 의도적 차이 넷({@code inquiry-tobe-drift})은 그 케이스에서만 잡힌다. 서버 리플레이·명세도 같은
 * 기록으로.
 */
class ToBeApiVerificationBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark-rest").normalize();
  private static final Path TOBE = Path.of("..", "benchmark-tobe").normalize();
  private static final List<String> APIS =
      List.of("/inquiry/list", "/inquiry/{inqNo}", "/inquiry/answer", "/branch/list");

  @TempDir static Path work;
  private static List<ToBeTests.Source> sources;
  private static List<AsIsRecord> records;

  @BeforeAll
  static void record() throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(BENCH).graph();
    ClassLoader cl = ToBeApiVerificationBenchmarkTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    DifficultyResult d =
        new DifficultyScorer(
                q, c, TechStack.of(g, EolTable.load(cl, List.of())), DifficultyWeights.defaults())
            .score();
    ApiAgent agent = new ApiAgent(g, c, d, BENCH);
    records = new ArrayList<>();
    sources = new ArrayList<>();
    Path maps = TOBE.resolve("inquiry-tobe/sysmri");
    for (String api : APIS) {
      Path out = work.resolve("record/" + api.replaceAll("[^a-z]", ""));
      AsIsRecord r =
          agent.record(
              new ApiOptions(
                  "api:" + api,
                  out,
                  cp("sysmri.api.legacy.cp"),
                  List.of(),
                  List.of(),
                  null,
                  null,
                  null,
                  null,
                  1,
                  Map.of()));
      records.add(r);
      sources.add(ToBeTests.Source.read(out, maps.resolve(r.key() + ".mapping.properties")));
    }
  }

  private static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  @Test
  void 기록은_HTTP_응답_그대로이고_매핑_초안이_응답_봉투를_추정한다() throws IOException {
    assertThat(records)
        .extracting(AsIsRecord::key)
        .containsExactly("inquirylist", "inquirydetail", "inquiryanswer", "branchlist");
    AsIsRecord answer = records.get(2);
    assertThat(answer.http()).isEqualTo("POST /inquiry/answer");
    assertThat(answer.cases()).hasSize(10);
    // 입력은 본문 최상위 필드를 편 것, 기대값은 원본 HTTP 응답(상태·본문·테이블 차이)
    AsIsRecord.Case ok = answer.cases().get(1);
    assertThat(ok.input()).containsExactly(Map.entry("inqNo", "Q0001"));
    assertThat(ok.expected()).containsKeys("status", "body", "db");
    assertThat(answer.errorCodes()).containsOnlyKeys("E003", "E004");
    assertThat(records.get(1).inputKeys()).containsExactly("inqNo");
    assertThat(records.get(1).params())
        .containsExactly(Map.of("name", "inqNo", "in", "path", "type", "String", "required", true));

    String draft =
        Files.readString(
            work.resolve("record/inquirylist/mapping.properties"), StandardCharsets.UTF_8);
    assertThat(draft)
        .contains(
            "asis.http = POST /inquiry/list",
            "asis.error = rtnCd",
            "asis.message = rtnMsg",
            // rtnData 가 늘 {list: […]} 하나뿐 → 한 단계 내려간다
            "asis.data = rtnData.list",
            "asis.success = 00",
            "in.custNo = custNo",
            "out.inqNo = inqNo",
            "err.E001 = E001",
            "db.mode = MySQL");
  }

  @Test
  void 사람이_옮긴_REST_TO_BE_는_빈_메서드와_MockMvc_JUnit_모두_통과한다() throws IOException {
    Path project = project("pass", null);
    ToBeTests.Written w = write(project);
    assertThat(w.testClasses())
        .containsExactly(
            "com.acme.inquiry.asis.InquiryListAsIsTest",
            "com.acme.inquiry.asis.InquiryListAsIsHttpTest",
            "com.acme.inquiry.asis.InquiryDetailAsIsTest",
            "com.acme.inquiry.asis.InquiryDetailAsIsHttpTest",
            "com.acme.inquiry.asis.InquiryAnswerAsIsHttpTest",
            "com.acme.inquiry.asis.BranchListAsIsHttpTest");
    assertThat(project.resolve("src/test/java/com/acme/inquiry/asis/InquiryListAsIsTest.java"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "CHECK.arg(in, \"status\", String.class), CHECK.arg(in, \"customerNo\", String.class)",
            "\"rtnCd\":\"E001\"",
            "비교: AS-IS 응답의 rtnCd·rtnData.list 를 errCode·data 로 줄인 것");
    assertThat(project.resolve("src/test/java/com/acme/inquiry/asis/BranchListAsIsHttpTest.java"))
        .content(StandardCharsets.UTF_8)
        .contains("{@code GET /branch/list}", "HTTP 상태·본문 전체(status·body)", "MODE=MySQL");

    ToBeTests.Run r = run(w, project, "pass");
    assertThat(r.compiled()).as(read(r.log())).isTrue();
    assertThat(r.results().rows()).hasSize(34);
    assertThat(r.results().failed()).as(r.results().markdown("pass", records)).isZero();
    assertThat(read(r.log())).contains("34 tests successful");
  }

  @Test
  void REST_TO_BE_의_의도적_차이는_그_케이스에서만_그_자리로_잡힌다() throws IOException {
    Path project = project("drift", TOBE.resolve("inquiry-tobe-drift"));
    ToBeTests.Run r = run(write(project), project, "drift");
    List<ToBeResults.Row> bad = r.results().rows().stream().filter(x -> !x.pass()).toList();

    // [차이 1] 정렬 — 두 건 넘는 목록(전체·OPEN·C001)만
    assertThat(failed(bad, "inquirylist")).containsOnly("c01", "c02", "c05");
    assertThat(diff(bad, "inquirylist", "c02", "http"))
        .contains("data[0].inqNo: \"Q0003\" → \"Q0001\"");
    // [차이 2] 없는 문의를 빈 성공으로
    assertThat(failed(bad, "inquirydetail")).containsOnly("c03");
    assertThat(diff(bad, "inquirydetail", "c03", "bean"))
        .containsExactly("errCode: \"E002\" → \"00\"");
    // [차이 3] 작성자 기본값 누락 — 작성자 없이 성공한 답변(c02·c08)의 테이블 차이만
    assertThat(failed(bad, "inquiryanswer")).containsOnly("c02", "c08");
    assertThat(diff(bad, "inquiryanswer", "c08", "http"))
        .containsExactly("db.TB_INQUIRY.added[0].UPT_USER_ID: \"ANONYMOUS\" → 없음");
    // [차이 4] 폐점 지점 — 본문 전체 비교라 rtnData·totalCount 가 같이 보인다
    assertThat(failed(bad, "branchlist")).containsOnly("c01", "c03");
    assertThat(diff(bad, "branchlist", "c03", "http"))
        .contains("body.totalCount: 1 → 2")
        .anyMatch(s -> s.startsWith("body.rtnData[] 더 있음:") && s.contains("서면(폐점)"));
  }

  @Test
  void 실행_중인_REST_TO_BE_서버에_리플레이하면_응답과_테이블_차이를_본다() throws Exception {
    ToBeResults ok = replay(project("replay-pass", null), "replay-pass");
    assertThat(ok.rows()).hasSize(24);
    assertThat(ok.failed()).as(ok.markdown("pass", records)).isZero();

    ToBeResults bad =
        replay(project("replay-drift", TOBE.resolve("inquiry-tobe-drift")), "replay-drift");
    assertThat(bad.rows().stream().filter(x -> !x.pass()).map(x -> x.tx() + ":" + x.id()))
        .containsExactlyInAnyOrder(
            "inquirylist:c01",
            "inquirylist:c02",
            "inquirylist:c05",
            "inquirydetail:c03",
            "inquiryanswer:c02",
            "inquiryanswer:c08",
            "branchlist:c01",
            "branchlist:c03");
  }

  @Test
  void 스웨거_없는_AS_IS_REST_명세는_정적_매개변수와_상태별_응답_예시_스키마를_단다() throws IOException {
    List<Path> files = AsIsOpenApi.write(sources, "http://localhost:8080", work.resolve("openapi"));
    String json = read(files.get(0));
    assertThat(json)
        .contains(
            "\"/api/v2/inquiries\"",
            "\"/api/v2/inquiries/{inquiryNo}\"",
            // 지점 API 는 TO-BE 도 같은 경로
            "\"/branch/list\"",
            "\"tags\": [\"InquiryController\"]",
            "← AS-IS `POST /inquiry/list`",
            // 응답은 HTTP 상태별 — AS-IS 가 낸 본문 예시와 그 값에서 추정한 스키마
            "\"200\": {",
            "\"rtnCd\":\"E001\"",
            "\"totalCount\": {\"type\":\"integer\"}");
    assertThat(JsonText.parse(json)).isInstanceOf(Map.class);
  }

  // ------------------------------------------------------------------

  private static Path project(String name, Path overlay) throws IOException {
    Path p = work.resolve(name + "/project");
    copy(TOBE.resolve("inquiry-tobe"), p);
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
            cp.stream().map(ToBeApiVerificationBenchmarkTest::url).toArray(java.net.URL[]::new),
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

  private static ToBeResults replay(Path project, String name) throws Exception {
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort();
    }
    String db =
        "jdbc:h2:file:"
            + work.resolve(name + "/db/tobe").toAbsolutePath()
            + ";AUTO_SERVER=TRUE;MODE=MySQL";
    List<Path> cp = new ArrayList<>(List.of(project.resolve("target/classes")));
    cp.addAll(cp("sysmri.target.cp"));
    Path log = work.resolve(name + "/server.log");
    Process p =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                String.join(File.pathSeparator, cp.stream().map(Path::toString).toList()),
                "com.acme.inquiry.InquiryApplication",
                "--server.port=" + port,
                "--spring.datasource.url=" + db)
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start();
    try {
      for (int i = 0; i < 120 && !read(log).contains("Started InquiryApplication"); i++) {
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
