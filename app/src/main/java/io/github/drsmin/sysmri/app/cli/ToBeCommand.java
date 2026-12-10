package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.AgentOptions;
import io.github.drsmin.sysmri.agent.ApiAgent;
import io.github.drsmin.sysmri.agent.ApiOptions;
import io.github.drsmin.sysmri.agent.AsIsOpenApi;
import io.github.drsmin.sysmri.agent.AsIsRecord;
import io.github.drsmin.sysmri.agent.AsIsTests;
import io.github.drsmin.sysmri.agent.ModernizationAgent;
import io.github.drsmin.sysmri.agent.ToBeReplay;
import io.github.drsmin.sysmri.agent.ToBeResults;
import io.github.drsmin.sysmri.agent.ToBeTests;
import io.github.drsmin.sysmri.agent.UnsupportedTransactionException;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * AS-IS 기준 TO-BE 검증(D-096) — LLM 없이:
 *
 * <ul>
 *   <li>{@code asis-record}: 원본 거래를 그대로 돌려 케이스 결과를 기록 + 매핑 초안
 *   <li>{@code asis-tests}: 그 기록을 기대값으로 지금(AS-IS) 모듈에 회귀 JUnit 을 넣는다(D-098)
 *   <li>{@code tobe-tests}: 사람이 짠 TO-BE 프로젝트에 거래별 JUnit(@SpringBootTest) 을 쓰고, {@code --run} 이면 돌려
 *       보고서
 *   <li>{@code tobe-replay}: 실행 중인 TO-BE 서버 컨트롤러에 케이스를 dummy 거래로 날려 비교
 *   <li>{@code asis-openapi}: 기록 케이스를 예시로 단 OpenAPI + 스웨거 화면(Try it out → TO-BE)
 * </ul>
 */
final class ToBeCommand {

  private final PrintStream out;
  private final PatternCommands.GraphLoader loader;

  ToBeCommand(PrintStream out, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    return switch (a.command) {
      case "asis-record" -> record(a);
      case "asis-tests" -> asisTests(a);
      case "tobe-tests" -> tests(a);
      case "tobe-replay" -> replay(a);
      default -> openApi(a);
    };
  }

  private int record(Args a) throws IOException {
    String root = a.get("src") != null ? a.get("src") : a.get("root");
    if (root == null || a.get("out") == null) {
      throw new CliException("asis-record 는 --src <원본> 과 --out <기록 폴더> 가 필요하다");
    }
    CodeGraph g = loader.load(a);
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternCommands.rules(a)).classifyAll();
    DifficultyResult d =
        new DifficultyScorer(
                q, c, TechStack.of(g, StackCommands.eol(a)), DifficultyCommands.weights(a))
            .score();
    String entry = a.positional.isEmpty() ? null : a.positional.get(0);
    ApiAgent api = new ApiAgent(g, c, d, Path.of(root));
    // 화면 없는 REST 백엔드의 API 진입점이면 HTTP 요청·응답을 기록한다(D-097)
    if ((entry != null && entry.startsWith("api:"))
        || (entry == null && ModernizeCommand.apiOnly(a, g, c, d, root, api))) {
      return recordApi(a, api, entry);
    }
    AgentOptions o = txOptions(a);
    try {
      AsIsRecord r = new ModernizationAgent(g, c, d, Path.of(root)).record(o);
      printRecord(r, o.out());
      return 0;
    } catch (UnsupportedTransactionException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** 거래코드 거래 기록 설정. */
  private static AgentOptions txOptions(Args a) throws IOException {
    return txOptions(a, a.positional.isEmpty() ? null : a.positional.get(0), Path.of(a.get("out")));
  }

  private static AgentOptions txOptions(Args a, String entry, Path out) throws IOException {
    return new AgentOptions(
        entry,
        out,
        ModernizeCommand.classpath(a, "legacy-cp"),
        List.of(),
        a.get("seed") == null ? null : Path.of(a.get("seed")),
        null,
        1,
        a.get("tx"),
        a.get("cases") == null ? null : Path.of(a.get("cases")),
        ModernizeCommand.properties(a.get("legacy-prop")),
        a.get("channel-cp") == null ? List.of() : ModernizeCommand.classpath(a, "channel-cp"),
        List.of(),
        ModernizeCommand.portRules(a.get("ext-port")),
        List.of(),
        ModernizeCommand.settings(a));
  }

  /**
   * 지금(AS-IS) 코드에 회귀 테스트(D-098): 진입점마다 원본을 돌려 기록하고({@code --out/<진입점>/record.json}), 레거시 모듈에 JUnit
   * 을 넣는다. {@code --run} 이면 넣은 테스트를 원본 라이브러리로 돌려 보고서.
   */
  private int asisTests(Args a) throws IOException {
    String root = a.get("src") != null ? a.get("src") : a.get("root");
    if (root == null || a.get("out") == null || a.get("project") == null) {
      throw new CliException(
          "asis-tests 는 --src <원본>·--project <테스트를 넣을 지금 모듈>·--out <기록·보고서 폴더> 가 필요하다");
    }
    int junit = junitOption(a);
    Path outDir = Path.of(a.get("out"));
    List<AsIsTests.Plan> plans = plans(a, root, outDir);
    AsIsTests.Written w =
        AsIsTests.write(Path.of(a.get("project")), plans, a.get("test-package"), junit);
    printWritten(w);
    AsIsTests.Run r = null;
    if (a.flag("run")) {
      if (a.get("junit-cp") == null) {
        throw new CliException("--run 은 --junit-cp(JUnit 콘솔 런처, JUnit 4 면 junit 4 jar 도)가 필요하다");
      }
      r =
          AsIsTests.run(
              w,
              ModernizeCommand.classpath(a, "legacy-cp"),
              ModernizeCommand.classpath(a, "junit-cp"),
              outDir.resolve("run"));
    } else {
      out.println("돌리기: 그 모듈에서 mvn test (결과 줄: -Dsysmri.asis.results=<파일>)");
    }
    return finish(w, r, plans, outDir);
  }

  private static int junitOption(Args a) {
    int junit = a.get("junit") == null ? 0 : Integer.parseInt(a.get("junit"));
    if (junit != 0 && junit != 4 && junit != 5) {
      throw new CliException("--junit 은 4 또는 5 다");
    }
    return junit;
  }

  /** 보고서를 쓰고 종료 코드: 안 돌렸으면 0, 돌렸으면 전부 통과일 때만 0. */
  private int finish(AsIsTests.Written w, AsIsTests.Run r, List<AsIsTests.Plan> plans, Path outDir)
      throws IOException {
    String md = AsIsTests.markdown(w, r, plans);
    Files.createDirectories(outDir);
    Files.writeString(outDir.resolve("report.md"), md, StandardCharsets.UTF_8);
    if (r == null) {
      return 0;
    }
    if (!r.compiled()) {
      out.print(Files.readString(r.log(), StandardCharsets.UTF_8));
      return 1;
    }
    out.print(md);
    out.println("\n산출물: " + outDir.resolve("report.md") + " · JUnit 로그 " + r.log());
    return r.results().failed() == 0 && r.results().rows().size() == w.cases() ? 0 : 1;
  }

  /** 진입점마다 원본을 돌려 기록하고 회귀 테스트 재료를 만든다. */
  private List<AsIsTests.Plan> plans(Args a, String root, Path outDir) throws IOException {
    CodeGraph g = loader.load(a);
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternCommands.rules(a)).classifyAll();
    DifficultyResult d =
        new DifficultyScorer(
                q, c, TechStack.of(g, StackCommands.eol(a)), DifficultyCommands.weights(a))
            .score();
    ApiAgent api = new ApiAgent(g, c, d, Path.of(root));
    List<String> entries = new ArrayList<>();
    if (a.positional.isEmpty()) {
      entries.add(null);
    } else {
      for (String e : a.positional.get(0).split(",")) {
        entries.add(e.strip());
      }
    }
    List<AsIsTests.Plan> plans = new ArrayList<>();
    for (String entry : entries) {
      Path recDir = outDir.resolve("records").resolve(entry == null ? "tx" : slug(entry));
      AsIsTests.Plan p;
      try {
        p =
            (entry != null && entry.startsWith("api:"))
                    || (entry == null && ModernizeCommand.apiOnly(a, g, c, d, root, api))
                ? api.asisPlan(apiOptions(a, entry, recDir))
                : new ModernizationAgent(g, c, d, Path.of(root))
                    .asisPlan(txOptions(a, entry, recDir));
      } catch (UnsupportedTransactionException e) {
        throw new CliException(e.getMessage());
      }
      plans.add(p);
      out.println(
          "기록: ["
              + p.label()
              + "] "
              + p.name()
              + " — 케이스 "
              + p.kept().size()
              + "개 → "
              + recDir.resolve(AsIsRecord.RECORD_FILE));
    }
    return plans;
  }

  private void printWritten(AsIsTests.Written w) {
    out.println(
        "AS-IS 회귀 테스트(JUnit "
            + w.junit()
            + ") "
            + w.testClasses().size()
            + "개 클래스 · 케이스 "
            + w.cases()
            + "개 → "
            + w.module());
    w.testClasses().forEach(x -> out.println("  " + x));
    if (!w.missing().isEmpty()) {
      out.println("모듈 빌드 파일에 더할 테스트 의존성:");
      w.missing().forEach(m -> out.println("  - " + m));
    }
  }

  private static String slug(String entry) {
    return entry.replaceAll("[^A-Za-z0-9가-힣]+", "-").replaceAll("^-|-$", "");
  }

  private static ApiOptions apiOptions(Args a, String entry, Path out) throws IOException {
    return new ApiOptions(
        entry,
        out,
        ModernizeCommand.classpath(a, "legacy-cp"),
        List.of(),
        List.of(),
        a.get("schema") == null ? null : Path.of(a.get("schema")),
        a.get("seed") == null ? null : Path.of(a.get("seed")),
        a.get("cases") == null ? null : Path.of(a.get("cases")),
        null,
        1,
        ModernizeCommand.properties(a.get("legacy-prop")));
  }

  private int recordApi(Args a, ApiAgent api, String entry) throws IOException {
    ApiOptions o =
        new ApiOptions(
            entry,
            Path.of(a.get("out")),
            ModernizeCommand.classpath(a, "legacy-cp"),
            List.of(),
            List.of(),
            a.get("schema") == null ? null : Path.of(a.get("schema")),
            a.get("seed") == null ? null : Path.of(a.get("seed")),
            a.get("cases") == null ? null : Path.of(a.get("cases")),
            null,
            1,
            ModernizeCommand.properties(a.get("legacy-prop")));
    try {
      printRecord(api.record(o), o.out());
      return 0;
    } catch (UnsupportedTransactionException e) {
      throw new CliException(e.getMessage());
    }
  }

  private void printRecord(AsIsRecord r, Path dir) {
    out.println("AS-IS 기록: [" + r.label() + "] " + r.name() + " — " + r.legacy());
    out.println(
        "케이스 "
            + r.cases().size()
            + "개 · 입력 키 "
            + r.inputKeys()
            + " · 오류 코드 "
            + r.errorCodes().keySet()
            + (r.tables().isEmpty() ? "" : " · 테이블 " + r.tables())
            + (r.ports().isEmpty() ? "" : " · 외부 연동 " + r.ports()));
    out.println(
        "산출물: "
            + dir.resolve(AsIsRecord.RECORD_FILE)
            + ", 매핑 초안 "
            + dir.resolve(AsIsRecord.MAPPING_FILE));
  }

  /**
   * {@code --record <기록 폴더>[,…]} 과 매핑(기본 기록 폴더의 mapping.properties, {@code --mappings <폴더>} 면 그 안
   * {@code <거래코드>.mapping.properties}).
   */
  static List<ToBeTests.Source> sources(Args a) throws IOException {
    if (a.get("record") == null) {
      throw new CliException("--record <AS-IS 기록 폴더>[,…] 가 필요하다(sysmri asis-record 결과)");
    }
    List<ToBeTests.Source> out = new ArrayList<>();
    for (String dir : a.get("record").split(",")) {
      Path d = Path.of(dir.strip());
      Path mapping = null;
      if (a.get("mappings") != null) {
        mapping = Path.of(a.get("mappings")).resolve(mappingName(AsIsRecord.read(d)));
        if (!Files.isRegularFile(mapping)) {
          throw new CliException("매핑 파일이 없다: " + mapping);
        }
      }
      out.add(ToBeTests.Source.read(d, mapping));
    }
    return out;
  }

  /**
   * {@code --mappings} 폴더 안 이름: 거래코드, REST 기록이면 API 묶음 이름(D-097) — {@code <이름>.mapping.properties}.
   */
  static String mappingName(AsIsRecord r) {
    return (r.api() ? r.key() : r.tx()) + ".mapping.properties";
  }

  private int tests(Args a) throws IOException {
    if (a.get("project") == null) {
      throw new CliException("tobe-tests 는 --project <TO-BE 프로젝트 폴더> 가 필요하다");
    }
    List<ToBeTests.Source> src = sources(a);
    List<Path> cp = a.get("tobe-cp") == null ? List.of() : ModernizeCommand.classpath(a, "tobe-cp");
    ToBeTests.Written w;
    try (URLClassLoader tobe =
        new URLClassLoader(
            cp.stream().map(ToBeCommand::url).toArray(java.net.URL[]::new),
            ClassLoader.getPlatformClassLoader())) {
      w = ToBeTests.write(Path.of(a.get("project")), src, tobe);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    out.println(
        "TO-BE 검증 테스트 "
            + w.testClasses().size()
            + "개 클래스 · 케이스 "
            + w.cases()
            + "개 → "
            + w.project());
    w.testClasses().forEach(c -> out.println("  " + c));
    if (!a.flag("run")) {
      out.println("돌리기: TO-BE 프로젝트에서 mvn test (결과 줄: -Dsysmri.asis.results=<파일>)");
      return 0;
    }
    if (a.get("out") == null || a.get("junit-cp") == null || cp.isEmpty()) {
      throw new CliException(
          "--run 은 --tobe-cp(TO-BE 클래스·라이브러리 + spring-boot-starter-test)·--junit-cp·--out 이 필요하다");
    }
    Path work = Path.of(a.get("out"));
    ToBeTests.Run r = ToBeTests.run(w, cp, ModernizeCommand.classpath(a, "junit-cp"), work);
    if (!r.compiled()) {
      out.print(Files.readString(r.log(), StandardCharsets.UTF_8));
      return 1;
    }
    String md =
        r.results()
            .markdown(
                "JUnit (" + w.project().getFileName() + ")",
                src.stream().map(ToBeTests.Source::record).toList());
    Files.writeString(work.resolve("report.md"), md, StandardCharsets.UTF_8);
    out.print(md);
    out.println("\n산출물: " + work.resolve("report.md") + " · JUnit 로그 " + r.log());
    return r.results().failed() == 0 && !r.results().rows().isEmpty() ? 0 : 1;
  }

  private int replay(Args a) throws IOException {
    if (a.get("base-url") == null || a.get("out") == null) {
      throw new CliException("tobe-replay 는 --base-url <TO-BE 서버> 와 --out <폴더> 가 필요하다");
    }
    ToBeReplay.Options o =
        new ToBeReplay.Options(
            URI.create(a.get("base-url")),
            a.get("db-url"),
            a.get("db-cp") == null ? List.of() : ModernizeCommand.classpath(a, "db-cp"),
            null);
    List<ToBeTests.Source> src = sources(a);
    ToBeResults r;
    try {
      r = ToBeReplay.run(src, o, Path.of(a.get("out")));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    out.print(Files.readString(Path.of(a.get("out")).resolve("report.md"), StandardCharsets.UTF_8));
    return r.failed() == 0 ? 0 : 1;
  }

  private int openApi(Args a) throws IOException {
    if (a.get("out") == null) {
      throw new CliException("asis-openapi 는 --out <폴더> 가 필요하다");
    }
    List<Path> files =
        AsIsOpenApi.write(
            sources(a), a.get("server", "http://localhost:8080"), Path.of(a.get("out")));
    files.forEach(f -> out.println("썼다: " + f));
    out.println("보기: 그 폴더에서 python3 -m http.server 후 /swagger.html");
    return 0;
  }

  private static java.net.URL url(Path p) {
    try {
      return p.toUri().toURL();
    } catch (java.net.MalformedURLException e) {
      throw new IllegalArgumentException(e);
    }
  }
}
