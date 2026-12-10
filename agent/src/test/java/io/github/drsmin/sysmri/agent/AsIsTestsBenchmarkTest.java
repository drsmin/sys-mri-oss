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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 지금(AS-IS) 코드에 넣는 회귀 테스트(D-098)를 가상 벤치에서 끝까지: 벤치 사본의 레거시 모듈에 테스트를 넣고 원본 라이브러리로 돌리면 전부 통과하고, 원본을 한
 * 곳 고치면(이체 SQL 의 잔액 계산·문의 목록의 상태 조건) 그 동작을 본 케이스만 깨진다. 거래코드 거래(Spring XML + iBATIS 2)는 pom 에
 * Jupiter 가 없어 JUnit 4 로, REST(Boot 2 + MyBatis 3)는 JUnit 5 로 넣어 두 판을 다 본다.
 */
class AsIsTestsBenchmarkTest {

  @TempDir Path work;

  @Test
  void transferRegressionTestsPassOnLegacyAndCatchAChangedSql() throws IOException {
    Path bench = copy(Path.of("..", "benchmark"), work.resolve("bench"));
    ModernizationAgent agent = new ModernizationAgent(graph(bench), cls, diff, bench);
    AsIsTests.Plan plan =
        agent.asisPlan(
            new AgentOptions(
                "ria:/screens/TR/TR0201.xml",
                work.resolve("record"),
                cp("sysmri.legacy.cp"),
                List.of(),
                null,
                null,
                1,
                "TR0201",
                null,
                Map.of("notice.sender", "smsNoticeSender"),
                List.of(),
                List.of(),
                Map.of(),
                List.of(),
                null));
    Path module = bench.resolve("bank-core");
    AsIsTests.Written w = AsIsTests.write(module, List.of(plan), null, 0);

    assertThat(w.junit()).isEqualTo(4);
    assertThat(w.missing()).anyMatch(m -> m.startsWith("com.h2database:h2"));
    assertThat(
            Files.readString(
                module.resolve("src/test/java/sysmri/asis/TR0201AsIsRegressionTest.java")))
        .contains("import org.junit.Test;", "public void c01_기준_모든_키_첫_값()", "RUN.check(\"c01\")");
    assertThat(work.resolve("record/record.json")).exists();

    AsIsTests.Run ok = run(w, "sysmri.legacy.cp", work.resolve("run1"));
    assertThat(ok.results().rows()).hasSize(w.cases());
    assertThat(ok.results().failed()).isZero();

    // 이체 입금 SQL 을 한 곳 바꾸면 입금이 일어나는 케이스만 깨진다
    Path sql = module.resolve("src/main/resources/sqlmap/account/Account_SqlMap.xml");
    Files.writeString(
        sql,
        Files.readString(sql).replace("BALANCE + #amount#", "BALANCE + #amount# + 1"),
        StandardCharsets.UTF_8);
    AsIsTests.Run changed = run(w, "sysmri.legacy.cp", work.resolve("run2"));
    assertThat(changed.results().failed()).isPositive().isLessThan(w.cases());
    assertThat(changed.results().rows().stream().filter(r -> !r.pass()))
        .allSatisfy(r -> assertThat(AgentJson.write(r.expected())).contains("TB_ACCOUNT"));
  }

  @Test
  void restRegressionTestsUseJunit5AndCatchAChangedCondition() throws IOException {
    Path bench = copy(Path.of("..", "benchmark-rest"), work.resolve("rest"));
    ApiAgent agent = new ApiAgent(graph(bench), cls, diff, bench);
    AsIsTests.Plan plan =
        agent.asisPlan(
            new ApiOptions(
                "api:/inquiry/list",
                work.resolve("record"),
                cp("sysmri.api.legacy.cp"),
                List.of(),
                List.of(),
                null,
                null,
                null,
                null,
                1,
                Map.of()));
    Path module = bench.resolve("inquiry-api");
    AsIsTests.Written w = AsIsTests.write(module, List.of(plan), "com.example.asis", 5);
    String test =
        Files.readString(
            module.resolve("src/test/java/com/example/asis/InquiryListAsIsRegressionTest.java"));
    assertThat(test).contains("import org.junit.jupiter.api.Test;", "@DisplayName(\"c01 기준\")");
    assertThat(
            Files.readString(
                module.resolve("src/test/resources/sysmri/asis/inquirylist/asis.properties")))
        .contains("mybatis.mappers=src/main/resources/mybatis/mapper/");

    AsIsTests.Run ok = run(w, "sysmri.api.legacy.cp", work.resolve("run1"));
    assertThat(ok.results().rows()).hasSize(w.cases());
    assertThat(ok.results().failed()).isZero();

    Path mapper = module.resolve("src/main/resources/mybatis/mapper/inquiry.xml");
    Files.writeString(
        mapper,
        Files.readString(mapper).replace("STATUS = #{status}", "STATUS &lt;&gt; #{status}"),
        StandardCharsets.UTF_8);
    AsIsTests.Run changed = run(w, "sysmri.api.legacy.cp", work.resolve("run2"));
    assertThat(changed.results().failed()).isPositive();
    assertThat(changed.results().rows().stream().filter(r -> !r.pass()))
        .allSatisfy(r -> assertThat(AgentJson.write(r.input())).contains("status"));
  }

  private static AsIsTests.Run run(AsIsTests.Written w, String legacy, Path dir)
      throws IOException {
    AsIsTests.Run r = AsIsTests.run(w, cp(legacy), cp("sysmri.junit.cp"), dir);
    assertThat(r.compiled()).as(() -> read(r.log())).isTrue();
    assertThat(r.results().rows()).as(() -> read(r.log())).isNotEmpty();
    return r;
  }

  private Classification cls;
  private DifficultyResult diff;

  private CodeGraph graph(Path root) throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(root).graph();
    ClassLoader cl = getClass().getClassLoader();
    GraphQuery q = new GraphQuery(g);
    cls = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    diff =
        new DifficultyScorer(
                q, cls, TechStack.of(g, EolTable.load(cl, List.of())), DifficultyWeights.defaults())
            .score();
    return g;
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

  private static String read(Path log) {
    try {
      return Files.readString(log, StandardCharsets.UTF_8);
    } catch (IOException e) {
      return e.toString();
    }
  }

  private static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }
}
