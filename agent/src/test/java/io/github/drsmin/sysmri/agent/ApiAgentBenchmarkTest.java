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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 화면 없는 REST 백엔드 API 현대화(D-095)를 가상 벤치마크 {@code benchmark-rest/inquiry-api}(Spring Boot 2.2 +
 * MyBatis 3)에서 끝까지: API 진입점 묶음 → 원본을 Boot 자동 구성 없이 핸들러·의존 빈·Aspect·예외 처리기만 띄워 MockMvc 로 특성 케이스 기록 →
 * 녹화한 생성 결과 두 시도 (첫 시도는 Aspect 가 넣던 감사 값 누락) → 차등 검증이 잡고 피드백 → 두 번째 통과 → JUnit 특성 테스트 실행.
 */
class ApiAgentBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark-rest").normalize();
  private static final Path REPLAY = Path.of("src/test/resources/replay/api-inquiry-answer");
  private static ApiAgent agent;

  @BeforeAll
  static void load() throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(BENCH).graph();
    ClassLoader cl = ApiAgentBenchmarkTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    DifficultyResult d =
        new DifficultyScorer(
                q, c, TechStack.of(g, EolTable.load(cl, List.of())), DifficultyWeights.defaults())
            .score();
    agent = new ApiAgent(g, c, d, BENCH);
  }

  static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  @Test
  void API_진입점에서_핸들러_매개변수_SQL_테이블을_묶는다() throws IOException {
    ApiSlice answer = agent.select("api:/inquiry/answer");
    assertThat(answer.verb()).isEqualTo("POST");
    assertThat(answer.handlerClass()).isEqualTo("com.vbank.inquiry.inquiry.InquiryController");
    assertThat(answer.params())
        .containsExactly(
            new ApiSlice.Param(ApiSlice.Kind.BODY, "params", "Map<String, Object>", false));
    assertThat(answer.bodyKeys()).containsExactly("inqNo", "answer", "uptUserId");
    assertThat(answer.tables()).containsExactly("TB_INQUIRY");
    assertThat(answer.writes()).isTrue();
    assertThat(answer.pattern()).isEqualTo("P08");

    // 정형 P07: 컨트롤러 → 서비스 → @Mapper 인터페이스 → 매퍼 XML(namespace = 인터페이스 FQCN)
    ApiSlice branch = agent.select("api:/branch/list");
    assertThat(branch.verb()).isEqualTo("GET");
    assertThat(branch.params())
        .containsExactly(new ApiSlice.Param(ApiSlice.Kind.QUERY, "region", "String", false));
    assertThat(branch.queries())
        .extracting(SliceQuery::id)
        .containsExactly("sqlmap:com.vbank.inquiry.branch.BranchMapper.selectBranchList");
    assertThat(branch.sourceFiles())
        .anyMatch(f -> f.endsWith("BranchService.java"))
        .anyMatch(f -> f.endsWith("BranchMapper.java"));
    assertThat(branch.pattern()).isEqualTo("P07");

    ApiSlice detail = agent.select("api:/inquiry/{inqNo}");
    assertThat(detail.params())
        .containsExactly(new ApiSlice.Param(ApiSlice.Kind.PATH, "inqNo", "String", true));
    assertThat(detail.slug()).isEqualTo("inquirydetail");
  }

  @Test
  void 쓰기_API_첫_시도의_감사_컬럼_누락을_잡고_두번째_시도가_통과해_특성_테스트까지(@TempDir Path out) throws IOException {
    ApiAgent.Report r =
        agent.run(
            new ApiOptions(
                "api:/inquiry/answer",
                out,
                cp("sysmri.api.legacy.cp"),
                cp("sysmri.api.target.cp"),
                cp("sysmri.junit.cp"),
                null,
                null,
                null,
                null,
                3,
                Map.of()),
            new DirectoryGenerator(REPLAY));

    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(r.pkg()).isEqualTo("com.vbank.modern.inquiryanswer");
    assertThat(r.attempts()).hasSize(2);
    AgentReport.Attempt first = r.attempts().get(0);
    assertThat(first.compiled()).isTrue();
    // 원본 AuditAspect 가 SqlSessionTemplate.update 에 넣는 UPT_USER_ID=ANONYMOUS — 컨트롤러만 보면 안 보인다
    assertThat(first.feedback()).contains("db.TB_INQUIRY.added[0]", "ANONYMOUS");
    assertThat(r.attempts().get(1).passed()).isEqualTo(r.cases());

    String golden = Files.readString(out.resolve("golden.json"), StandardCharsets.UTF_8);
    // 업무 케이스 파일(db/cases/inquiryanswer.json)과 메시지 묶음 문구, Aspect 가 넣은 감사 값
    assertThat(golden)
        .contains(
            "답변 등록(열린 문의)",
            "[E004] 필수 값이 없습니다: inqNo",
            "\"UPT_USER_ID\":\"ANONYMOUS\"",
            "\"UPT_USER_ID\":\"BR0101\"",
            "[E003] 답변할 수 없는 문의입니다: Q0004");
    assertThat(out.resolve("brief.md"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "POST /inquiry/answer",
            "AuditAspect.java",
            "ApiExceptionAdvice.java",
            "message.properties",
            "CREATE TABLE TB_INQUIRY",
            "쓰기 API 다");

    assertThat(r.tests()).isNotNull();
    assertThat(r.tests().passed()).as(Files.readString(r.tests().log())).isTrue();
    Path gen = out.resolve("attempt-2/generated");
    assertThat(gen.resolve("pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains("spring-boot-starter-web");
    assertThat(
            gen.resolve(
                "src/main/java/com/vbank/modern/inquiryanswer/InquiryanswerApplication.java"))
        .exists();
    assertThat(out.resolve("report.md"))
        .content(StandardCharsets.UTF_8)
        .contains("통과", "특성 테스트(JUnit)");
  }

  @Test
  void 경로_변수_API_도_원본이_돈다_없는_값은_업무_오류() throws IOException {
    Path out = Files.createTempDirectory("api-detail");
    ApiAgent.Report r =
        agent.run(
            new ApiOptions(
                "api:/inquiry/{inqNo}",
                out,
                cp("sysmri.api.legacy.cp"),
                cp("sysmri.api.target.cp"),
                List.of(),
                null,
                null,
                null,
                null,
                1,
                Map.of()),
            new CodeGenerator() {
              @Override
              public Optional<GeneratedCode> generate(GenerationRequest request) {
                return Optional.empty();
              }

              @Override
              public String name() {
                return "none";
              }
            });
    assertThat(r.status()).isEqualTo(AgentReport.Status.NO_MORE_CODE);
    assertThat(Files.readString(out.resolve("golden.json"), StandardCharsets.UTF_8))
        .contains("/inquiry/Q0001", "\"inqNo\":\"Q0001\"", "[E002] 문의(ZZ_NONE)를 찾을 수 없습니다.");
  }
}
