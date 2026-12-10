package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 생성 때 이미 모은 공통 타입을 쓰게 하기(D-062)를 벤치마크에서 끝까지. 이체(TR0201)·복제(TR0201B)를 모아 공통 타입 넷을 만든 뒤, 셋째 이체
 * 거래(TR0201C)를 {@code --common} 으로 생성한다. 생성기는 서비스·컨트롤러·포트만 쓰고 공통 타입을 import 한다 — 에이전트가 원문을 넣어 원본과
 * 같은 판정으로 통과하고, 혼자 서는 생성 프로젝트가 되며, 모은 프로젝트에 더하면 새 파일 없이 공통 타입의 사용자로 붙는다.
 */
class CommonReuseBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String TRANSFER = "ria:/screens/TR/TR0201.xml";
  private static final Path REPLAY = Path.of("src/test/resources/replay/tr0201/attempt-3");
  private static final String COMMON = "com.bank.modern.common";
  private static final List<String> TYPES =
      List.of("TransferException", "TransferRepository", "TransferRequest", "TransferResult");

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

  private static AgentOptions options(Path out, String pkg) {
    return new AgentOptions(
        TRANSFER,
        out,
        cp("sysmri.legacy.cp"),
        cp("sysmri.target.cp"),
        null,
        pkg,
        3,
        "TR0201",
        null,
        Map.of("notice.sender", "smsNoticeSender"),
        List.of(),
        List.of(),
        Map.of(),
        List.of(),
        null);
  }

  @Test
  void 공통_타입을_import_한_생성_코드가_원본_판정으로_통과하고_모은_프로젝트에_새_파일_없이_붙는다(@TempDir Path tmp)
      throws Exception {
    AgentReport tr =
        agent.run(
            options(tmp.resolve("tr0201"), null),
            new DirectoryGenerator(Path.of("src/test/resources/replay/tr0201")));
    assertThat(tr.status()).isEqualTo(AgentReport.Status.PASSED);
    Path trGen = tmp.resolve("tr0201/attempt-" + tr.attempts().size() + "/generated");
    Path twin = ProjectAssemblyBenchmarkTest.clone(trGen, tmp.resolve("tr0201b"));
    Path app = tmp.resolve("app");
    ProjectAssembly.assemble(List.of(tmp.resolve("tr0201"), twin), app, "bank-modern", null);

    List<String> briefs = new ArrayList<>();
    AgentReport c =
        agent.run(
            options(tmp.resolve("tr0201c"), "com.bank.modern.tr0201c"), importing(briefs), app);

    assertThat(c.status()).as(c.attempts().toString()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(c.attempts()).hasSize(1);
    assertThat(briefs.get(0))
        .contains(
            "**이미 모은 프로젝트의 공통 타입이 있다**",
            "## 이미 있는 공통 타입 (`" + COMMON + "`, 4개)",
            "### " + COMMON + ".TransferRepository");
    Path gen = tmp.resolve("tr0201c/attempt-1/generated");
    for (String t : TYPES) {
      String rel = "src/main/java/com/bank/modern/common/" + t + ".java";
      assertThat(gen.resolve(rel)).hasSameTextualContentAs(app.resolve(rel));
      assertThat(gen.resolve("src/main/java/com/bank/modern/tr0201c/" + t + ".java"))
          .doesNotExist();
    }
    assertThat(gen.resolve("src/test/resources/sysmri/tr0201/characterization.json"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "\"package\": \"com.bank.modern.tr0201c\",\n  \"commonPackage\": \""
                + COMMON
                + "\",\n");
    assertThat(gen.resolve("src/main/java/com/bank/modern/tr0201c/Tr0201Application.java"))
        .content(StandardCharsets.UTF_8)
        .contains("scanBasePackages = {\"com.bank.modern.tr0201c\", \"" + COMMON + "\"}");
    // 생성 프로젝트 혼자: 특성 테스트가 공통 패키지 빈을 띄워 통과한다
    assertThat(c.tests().ran()).isFalse();
    CharacterizationTests.Result alone =
        CharacterizationTests.run(
            c.tests().written(),
            tmp.resolve("tr0201c/attempt-1/classes"),
            cp("sysmri.target.cp"),
            cp("sysmri.junit.cp"),
            tmp.resolve("alone-junit"));
    assertThat(alone.passed()).as(Files.readString(alone.log(), StandardCharsets.UTF_8)).isTrue();

    assertAddedWithoutNewCommonFiles(gen, app, tmp);
  }

  /** 모은 프로젝트에 더한다 — 공통 타입 파일은 새로 쓰지 않고 TR0201C 가 사용자로 붙고, 거래 셋 특성 테스트가 한 JVM 에서 통과한다. */
  private static void assertAddedWithoutNewCommonFiles(Path gen, Path app, Path tmp)
      throws Exception {
    Path third = renamed(gen, tmp.resolve("tr0201c-module"));
    ProjectExtension.Extension e = ProjectExtension.extend(app, List.of(third));
    assertThat(e.result().common())
        .containsExactly(
            COMMON + ".TransferException ← TR0201, TR0201B, TR0201C",
            COMMON + ".TransferRepository ← TR0201, TR0201B, TR0201C",
            COMMON + ".TransferRequest ← TR0201, TR0201B, TR0201C",
            COMMON + ".TransferResult ← TR0201, TR0201B, TR0201C");
    assertThat(e.written()).noneMatch(f -> f.startsWith("src/main/java/com/bank/modern/common/"));
    // 더한 거래도 이미 있는 공통 테스트 지원 파일을 쓴다(D-064) — 거래 테스트 패키지엔 테스트 클래스만
    assertThat(e.result().kit()).containsExactly("TR0201", "TR0201B", "TR0201C");
    assertThat(e.written())
        .noneMatch(f -> f.startsWith("src/test/java/com/bank/modern/characterization/"))
        .noneMatch(f -> f.endsWith("/tr0201c/characterization/TargetTxProbe.java"));
    assertThat(app.resolve("sysmri/project.properties"))
        .content(StandardCharsets.UTF_8)
        .contains("common.com.bank.modern.common.TransferRepository=TR0201,TR0201B,TR0201C");

    Path classes = tmp.resolve("classes");
    JavaBuild.Result built =
        JavaBuild.compile(
            JavaBuild.javaFiles(app.resolve("src/main/java")), cp("sysmri.target.cp"), classes, 21);
    assertThat(built.ok()).as(built.log()).isTrue();
    List<String> tests =
        List.of(
            "com.bank.modern.tr0201.characterization.Tr0201CharacterizationTest",
            "com.bank.modern.tr0201b.characterization.Tr0201CharacterizationTest",
            "com.bank.modern.tr0201c.characterization.Tr0201CharacterizationTest");
    CharacterizationTests.Result t =
        CharacterizationTests.run(
            new CharacterizationTests.Written(app, String.join(",", tests), List.of(), 0),
            classes,
            cp("sysmri.target.cp"),
            cp("sysmri.junit.cp"),
            tmp.resolve("junit"));
    assertThat(t.failed()).as(Files.readString(t.log(), StandardCharsets.UTF_8)).isZero();
    assertThat(t.succeeded()).isGreaterThan(30);
  }

  /**
   * 녹화 이체 코드를 TR0201C(패키지 tr0201c·경로 /api/transfers-c)로 바꾸고, 공통 타입 넷은 쓰지 않고 import 한다. 공통 패키지에 고친
   * 사본도 하나 써 본다 — 에이전트가 버리고 원문을 넣는다.
   */
  private static CodeGenerator importing(List<String> briefs) {
    return new CodeGenerator() {
      @Override
      public Optional<GeneratedCode> generate(GenerationRequest r) throws IOException {
        briefs.add(r.brief());
        if (r.attempt() > 1) {
          return Optional.empty();
        }
        Map<String, String> files = new LinkedHashMap<>();
        try (Stream<Path> s = Files.walk(REPLAY)) {
          for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
            String name = p.getFileName().toString();
            if (TYPES.contains(name.replace(".java", ""))) {
              continue;
            }
            String text =
                Files.readString(p, StandardCharsets.UTF_8)
                    .replace("com.bank.modern.tr0201", "com.bank.modern.tr0201c")
                    .replace("\"/api/transfers\"", "\"/api/transfers-c\"")
                    .replaceFirst(";\n", ";\n\nimport " + COMMON + ".*;\n");
            files.put(
                REPLAY.relativize(p).toString().replace('\\', '/').replace("tr0201", "tr0201c"),
                text);
          }
        }
        files.put(
            "src/main/java/com/bank/modern/common/TransferResult.java",
            "package " + COMMON + ";\npublic record TransferResult(String changed) {}\n");
        return Optional.of(new GeneratedCode(files, "공통 타입 import"));
      }

      @Override
      public String name() {
        return "importing";
      }
    };
  }

  /** 거래코드를 TR0201C 로(기대값·호환 정보 경로와 정보 파일). 패키지는 이미 tr0201c 다. */
  private static Path renamed(Path gen, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(gen)) {
      for (Path p : s.filter(Files::isRegularFile).toList()) {
        String rel =
            gen.relativize(p)
                .toString()
                .replace('\\', '/')
                .replace("sysmri/tr0201/", "sysmri/tr0201c/")
                .replace("compat/TR0201.json", "compat/TR0201C.json");
        String text =
            Files.readString(p, StandardCharsets.UTF_8)
                .replace("/sysmri/tr0201/", "/sysmri/tr0201c/")
                .replace("tx=TR0201", "tx=TR0201C")
                .replace("\"tx\":\"TR0201\"", "\"tx\":\"TR0201C\"");
        Path t = to.resolve(rel);
        Files.createDirectories(t.getParent());
        Files.writeString(t, text, StandardCharsets.UTF_8);
      }
    }
    return to;
  }
}
