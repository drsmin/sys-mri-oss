package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.AgentOptions;
import io.github.drsmin.sysmri.agent.AgentReport;
import io.github.drsmin.sysmri.agent.AgentSettings;
import io.github.drsmin.sysmri.agent.ApiAgent;
import io.github.drsmin.sysmri.agent.ApiOptions;
import io.github.drsmin.sysmri.agent.BuildCheck;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import io.github.drsmin.sysmri.agent.CodeGenerator;
import io.github.drsmin.sysmri.agent.DirectoryGenerator;
import io.github.drsmin.sysmri.agent.LlmGenerator;
import io.github.drsmin.sysmri.agent.ModernizationAgent;
import io.github.drsmin.sysmri.agent.UnsupportedTransactionException;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code sysmri modernize}(FR-50·51, D-026): 거래 하나를 골라 원본을 돌려 특성 케이스를 기록하고, {@code --generated} 폴더의
 * 새 코드(또는 {@code --llm} 어댑터가 낸 코드)를 시도별로 컴파일·차등 검증한다. 클래스패스는 {@code ./gradlew
 * :agent:harnessClasspath} 가 쓴 파일({@code @파일})이나 경로 목록.
 */
final class ModernizeCommand {

  private final PrintStream out;
  private final PatternCommands.GraphLoader loader;

  ModernizeCommand(PrintStream out, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    String root = a.get("src") != null ? a.get("src") : a.get("root");
    if (root == null) {
      throw new CliException("modernize 는 원본이 필요하다: --src <경로> 또는 --db 와 --root <분석 루트>");
    }
    if (a.get("out") == null || (a.get("generated") == null) == (a.get("llm") == null)) {
      throw new CliException("--out <산출물 폴더> 와, --generated <생성 코드 폴더> 또는 --llm <어댑터> 중 하나가 필요하다");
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
    // 화면 없는 REST 백엔드(D-093)의 API 진입점이면 HTTP 핸들러 단위로 옮긴다(D-095)
    if ((entry != null && entry.startsWith("api:"))
        || (entry == null && apiOnly(a, g, c, d, root, api))) {
      return runApi(a, api, entry);
    }
    AgentOptions o = options(a);
    try {
      // --common <모은 프로젝트>: 그 공통 타입을 브리프에 싣고 생성 코드가 import 해 쓰게 한다(D-062)
      Path common = a.get("common") == null ? null : Path.of(a.get("common"));
      AgentReport r =
          new ModernizationAgent(g, c, d, Path.of(root)).run(o, generator(a, o.out()), common);
      out.print(Files.readString(r.out().resolve("report.md"), StandardCharsets.UTF_8));
      out.println("\n산출물: " + r.out());
      return exitCode(r);
    } catch (UnsupportedTransactionException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** 진입점을 안 줬을 때: {@code --api} 이거나, 거래코드 경계 거래가 하나도 없고 API 진입점이 있으면 API 경로. */
  static boolean apiOnly(
      Args a, CodeGraph g, Classification c, DifficultyResult d, String root, ApiAgent api)
      throws IOException {
    if (a.flag("api")) {
      return true;
    }
    if (!api.hasApis()) {
      return false;
    }
    try {
      new ModernizationAgent(g, c, d, Path.of(root)).select(null);
      return false;
    } catch (UnsupportedTransactionException e) {
      return true;
    }
  }

  private int runApi(Args a, ApiAgent api, String entry) throws IOException {
    ApiOptions o =
        new ApiOptions(
            entry,
            Path.of(a.get("out")),
            classpath(a, "legacy-cp"),
            classpath(a, "target-cp"),
            a.get("junit-cp") == null ? List.of() : classpath(a, "junit-cp"),
            a.get("schema") == null ? null : Path.of(a.get("schema")),
            a.get("seed") == null ? null : Path.of(a.get("seed")),
            a.get("cases") == null ? null : Path.of(a.get("cases")),
            a.get("package"),
            a.intValue("max-attempts", AgentOptions.DEFAULT_MAX_ATTEMPTS),
            properties(a.get("legacy-prop")));
    try {
      ApiAgent.Report r = api.run(o, generator(a, o.out()));
      out.print(Files.readString(r.out().resolve("report.md"), StandardCharsets.UTF_8));
      out.println("\n산출물: " + r.out());
      return r.status() == AgentReport.Status.PASSED ? 0 : 1;
    } catch (UnsupportedTransactionException e) {
      throw new CliException(e.getMessage());
    }
  }

  private static AgentOptions options(Args a) throws IOException {
    return new AgentOptions(
        a.positional.isEmpty() ? null : a.positional.get(0),
        Path.of(a.get("out")),
        classpath(a, "legacy-cp"),
        classpath(a, "target-cp"),
        a.get("seed") == null ? null : Path.of(a.get("seed")),
        a.get("package"),
        a.intValue("max-attempts", AgentOptions.DEFAULT_MAX_ATTEMPTS),
        a.get("tx"),
        a.get("cases") == null ? null : Path.of(a.get("cases")),
        properties(a.get("legacy-prop")),
        a.get("channel-cp") == null ? List.of() : classpath(a, "channel-cp"),
        a.get("junit-cp") == null ? List.of() : classpath(a, "junit-cp"),
        portRules(a.get("ext-port")),
        buildCheck(a),
        settings(a));
  }

  /** 0 = 통과, 1 = 검증 실패, 2 = 검증은 통과했는데 생성 폴더가 혼자 빌드·테스트되지 않는다(CI 가 가를 수 있게, D-039). */
  static int exitCode(AgentReport r) {
    if (r.status() != AgentReport.Status.PASSED) {
      return 1;
    }
    return r.buildCheck() != null && !r.buildCheck().ok() ? 2 : 0;
  }

  /** {@code --legacy-prop a=1,b=2} → 맵. */
  static Map<String, String> properties(String text) {
    Map<String, String> out = new LinkedHashMap<>();
    if (text == null || text.isBlank()) {
      return out;
    }
    for (String kv : text.split(",")) {
      int eq = kv.indexOf('=');
      if (eq <= 0) {
        throw new CliException("--legacy-prop 은 이름=값(쉼표로 여럿): " + kv);
      }
      out.put(kv.substring(0, eq).strip(), kv.substring(eq + 1).strip());
    }
    return out;
  }

  /** {@code --ext-port FeePolicy=port,NoticeSender=logic} → 포트 판정 덮어쓰기(D-039). */
  static Map<String, Boolean> portRules(String text) {
    Map<String, Boolean> out = new LinkedHashMap<>();
    if (text == null || text.isBlank()) {
      return out;
    }
    for (String kv : text.split(",")) {
      int eq = kv.indexOf('=');
      String v = eq <= 0 ? "" : kv.substring(eq + 1).strip();
      if (!v.equals("port") && !v.equals("logic")) {
        throw new CliException("--ext-port 는 인터페이스=port|logic(쉼표로 여럿): " + kv);
      }
      out.put(kv.substring(0, eq).strip(), v.equals("port"));
    }
    return out;
  }

  /**
   * {@code --agent-config <파일>}(D-041)과 {@code --was-config}(D-072). 둘 다 없으면 null — 에이전트가 스키마 옆
   * agent.properties 를 찾는다.
   */
  static AgentSettings settings(Args a) throws IOException {
    // --was-config <파일·폴더,…>: 앱 모듈 밖 WAS 설정(D-072). 파일의 was.config 를 대신한다
    List<Path> was =
        a.get("was-config") == null ? List.of() : AgentSettings.paths(a.get("was-config"), null);
    try {
      if (a.get("agent-config") == null) {
        return was.isEmpty() ? null : AgentSettings.wasOnly(was);
      }
      return AgentSettings.load(Path.of(a.get("agent-config")))
          .withWas(AgentSettings.wasOnly(was).was());
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** {@code --build-check}(와 {@code --build-cmd}) → 생성 폴더에서 돌릴 명령. 없으면 빈 목록. */
  static List<String> buildCheck(Args a) {
    if (a.get("build-cmd") != null && !a.flag("build-check")) {
      throw new CliException("--build-cmd 는 --build-check 와 함께 쓴다");
    }
    if (!a.flag("build-check")) {
      return List.of();
    }
    String cmd = a.get("build-cmd");
    return cmd == null
        ? BuildCheck.defaultCommand()
        : Arrays.stream(cmd.strip().split("\\s+")).toList();
  }

  /** {@code --generated} 폴더 또는 {@code --llm} 어댑터(D-027). LLM 응답은 {@code <out>/llm} 에 녹화한다. */
  static CodeGenerator generator(Args a, Path out) {
    if (a.get("generated") != null) {
      return new DirectoryGenerator(Path.of(a.get("generated")));
    }
    Map<String, String> settings = new LinkedHashMap<>();
    for (String k : List.of("model", "effort", "max-tokens", "fallbacks")) {
      if (a.get("llm-" + k) != null) {
        settings.put(k, a.get("llm-" + k));
      }
    }
    try {
      return new LlmGenerator(ChatModelProvider.open(a.get("llm"), settings), out.resolve("llm"));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** {@code @파일}(경로 목록이 든 파일) 또는 경로 목록. */
  static List<Path> classpath(Args a, String name) throws IOException {
    String v = a.get(name);
    if (v == null) {
      throw new CliException(
          "--" + name + " 가 필요하다(./gradlew :agent:harnessClasspath → @agent/build/harness/*.cp)");
    }
    String list =
        v.startsWith("@")
            ? Files.readString(Path.of(v.substring(1)), StandardCharsets.UTF_8).strip()
            : v;
    return Arrays.stream(list.split(File.pathSeparator))
        .filter(s -> !s.isBlank())
        .map(Path::of)
        .toList();
  }
}
