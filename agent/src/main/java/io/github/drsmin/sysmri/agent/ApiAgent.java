package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 화면 없는 REST 백엔드의 API 하나를 현대화한다(D-095). 거래코드 경계 대신 HTTP 핸들러가 거래 단위다: ① API 선정(현대화 순서, 빠른 성과 우선) ②
 * 묶음({@link ApiSliceBuilder}) ③ 원본(Spring Boot 2 + MyBatis 3)을 그대로 컴파일해 Boot 자동 구성 없이 핸들러와 그 의존 빈만
 * 띄우고 MockMvc 로 같은 요청을 보내 특성 결과(골든) 기록({@code LegacyApiProbe}) ④ 브리프 ⑤ 생성 → 컴파일 → 같은 DB·요청으로 차등
 * 검증({@code TargetApiProbe}) → 피드백 루프 ⑥ 통과하면 원본 결과를 기대값으로 고정한 JUnit 특성 테스트와 pom.xml 을 넣는다. 통과 판정은
 * 에이전트가 한다.
 */
public final class ApiAgent {

  static final String LEGACY_PROBE = "sysmri.probe.LegacyApiProbe";
  static final String TARGET_PROBE = "sysmri.probe.TargetApiProbe";
  static final String H2_MODE = "MySQL";
  static final int LEGACY_RELEASE = 8;

  /** 마지막으로 원본을 돌린 실행기 설정(D-098). */
  private AsIsTests.Probe lastProbe;

  private final CodeGraph graph;
  private final Classification classification;
  private final DifficultyResult difficulty;
  private final Path root;

  public ApiAgent(
      CodeGraph graph,
      Classification classification,
      DifficultyResult difficulty,
      Path sourceRoot) {
    this.graph = graph;
    this.classification = classification;
    this.difficulty = difficulty;
    this.root = sourceRoot.toAbsolutePath().normalize();
  }

  /** 분석한 시스템에 API 진입점이 있나 — {@code sysmri modernize} 가 이 경로로 보낼지 가른다. */
  public boolean hasApis() {
    return !new ApiSliceBuilder(graph, root).entries().isEmpty();
  }

  /** API 를 고른다. 주면 그것, 아니면 현대화 순서(빠른 성과 먼저)로 이번 판이 다룰 수 있는 첫 API. */
  public ApiSlice select(String entry) throws IOException {
    ApiSliceBuilder b = new ApiSliceBuilder(graph, root);
    if (entry != null) {
      return b.build(entry, pattern(entry));
    }
    List<String> order = new ArrayList<>();
    List<TransactionScore> scored = new ArrayList<>(difficulty.transactions());
    scored.sort(
        Comparator.comparing((TransactionScore t) -> !t.quickWin())
            .thenComparingInt(TransactionScore::rank));
    scored.forEach(t -> order.add(t.entry()));
    order.addAll(b.entries());
    List<String> skipped = new ArrayList<>();
    for (String e : new LinkedHashSet<>(order)) {
      if (!e.startsWith("api:")) {
        continue;
      }
      try {
        return b.build(e, pattern(e));
      } catch (UnsupportedTransactionException x) {
        skipped.add(x.getMessage());
      }
    }
    throw new UnsupportedTransactionException("다룰 수 있는 API 가 없다:\n" + String.join("\n", skipped));
  }

  private String pattern(String entry) {
    return classification.transactions().stream()
        .filter(t -> t.entry().equals(entry))
        .map(Transaction::patternId)
        .filter(Objects::nonNull)
        .findFirst()
        .orElse("");
  }

  /**
   * 실행 결과.
   *
   * @param status 통과·실패·생성기가 더 내지 않음
   * @param slice 다룬 API
   * @param cases 특성 케이스 수
   * @param attempts 시도별 결과
   * @param generator 생성기 이름
   * @param out 산출물 폴더
   * @param pkg 새 코드 base 패키지
   * @param tests 통과한 코드에 넣은 JUnit 특성 테스트와 실행 결과(통과 못 했으면 null)
   */
  public record Report(
      AgentReport.Status status,
      ApiSlice slice,
      int cases,
      List<AgentReport.Attempt> attempts,
      String generator,
      Path out,
      String pkg,
      CharacterizationTests.Result tests) {

    public Report {
      attempts = List.copyOf(attempts);
    }
  }

  public Report run(ApiOptions o, CodeGenerator generator) throws IOException {
    ApiSlice s = select(o.entry());
    Path out = o.out().toAbsolutePath().normalize();
    Files.createDirectories(out);
    Path schemaFile = o.schema() != null ? o.schema() : schema(s);
    List<String> schema = SqlTexts.statements(Files.readString(schemaFile, StandardCharsets.UTF_8));
    Resources res = resources(s.module().resolve("src/main/resources"));
    ApiRun run = golden(s, o, res, schema, schemaFile, out);
    String pkg = o.targetPackage() != null ? o.targetPackage() : defaultPackage(s);
    String brief =
        ApiBrief.write(
            root,
            new ApiBrief.Inputs(
                s,
                pkg,
                rel(commonFiles(s.module().resolve("src/main/java"))),
                rel(res.messageFiles()),
                ModernizationAgent.ddl(schema, s.tables(), s.queries()),
                run));
    Files.writeString(out.resolve("brief.md"), brief, StandardCharsets.UTF_8);
    List<AgentReport.Attempt> done = new ArrayList<>();
    AgentReport.Status status =
        loop(
            new Target(s, pkg, o.targetClasspath(), run, res.messageFiles()),
            o.maxAttempts(),
            generator,
            brief,
            out,
            done);
    CharacterizationTests.Result tests = null;
    if (status == AgentReport.Status.PASSED) {
      Path attempt = out.resolve("attempt-" + done.size());
      CharacterizationTests.Written w =
          ApiProject.write(attempt.resolve("generated"), s, pkg, run, o.targetClasspath());
      tests =
          CharacterizationTests.run(
              w,
              attempt.resolve("classes"),
              o.targetClasspath(),
              o.junitClasspath(),
              attempt.resolve("junit"));
    }
    List<CharacterizationCase> cases = run.cases();
    Report r = new Report(status, s, cases.size(), done, generator.name(), out, pkg, tests);
    Files.writeString(out.resolve("report.md"), markdown(r), StandardCharsets.UTF_8);
    return r;
  }

  /**
   * REST API 의 AS-IS 기록(D-097): 원본을 그대로 돌려 특성 케이스 결과만 남긴다 — 생성기·LLM 없이. 사람(또는 SI)이 짠 TO-BE 를 검증할
   * JUnit·리플레이의 기대값 원본이다. 산출 폴더에 {@code record.json} 과(없으면) 매핑 초안 {@code mapping.properties}.
   */
  public AsIsRecord record(ApiOptions o) throws IOException {
    ApiSlice s = select(o.entry());
    Path out = o.out().toAbsolutePath().normalize();
    Files.createDirectories(out);
    Path schemaFile = o.schema() != null ? o.schema() : schema(s);
    List<String> schema = SqlTexts.statements(Files.readString(schemaFile, StandardCharsets.UTF_8));
    Resources res = resources(s.module().resolve("src/main/resources"));
    ApiRun run = golden(s, o, res, schema, schemaFile, out);
    AsIsRecord rec = AsIsRecord.ofApi(s, run);
    rec.write(out);
    return rec;
  }

  /**
   * 지금(AS-IS) REST 프로젝트에 넣을 회귀 테스트 재료(D-098): 기록과 같이 원본 핸들러를 MockMvc 로 돌리고 실행기 설정(매퍼·설정 경로)까지 남긴다.
   * 기록 {@code record.json} 도 같이 쓴다.
   */
  public AsIsTests.Plan asisPlan(ApiOptions o) throws IOException {
    ApiSlice s = select(o.entry());
    Path out = o.out().toAbsolutePath().normalize();
    Files.createDirectories(out);
    Path schemaFile = o.schema() != null ? o.schema() : schema(s);
    List<String> schema = SqlTexts.statements(Files.readString(schemaFile, StandardCharsets.UTF_8));
    Resources res = resources(s.module().resolve("src/main/resources"));
    ApiRun run = golden(s, o, res, schema, schemaFile, out);
    AsIsRecord rec = AsIsRecord.ofApi(s, run);
    rec.write(out);
    return new AsIsTests.Plan(
        s.slug(),
        rec.http(),
        rec.name(),
        rec.legacy(),
        s.module(),
        lastProbe,
        run.setup(),
        run.cases(),
        run.golden());
  }

  /** 원본을 돌려 특성 케이스 결과(골든)를 기록한다 — 시드·업무 케이스 파일은 스키마 옆이 기본. */
  private ApiRun golden(
      ApiSlice s, ApiOptions o, Resources res, List<String> schema, Path schemaFile, Path out)
      throws IOException {
    Path seedFile = o.seed() != null ? o.seed() : schemaFile.resolveSibling("seed.sql");
    List<String> seed =
        Files.isRegularFile(seedFile)
            ? SqlTexts.statements(Files.readString(seedFile, StandardCharsets.UTF_8))
            : List.of();
    List<String> setup = new ArrayList<>(schema);
    setup.addAll(seed);
    Path casesFile =
        o.cases() != null
            ? o.cases()
            : schemaFile.resolveSibling("cases").resolve(s.slug() + ".json");
    List<CharacterizationCase> cases =
        ApiCases.derive(
            s, SqlTexts.insertedValues(seed), ApiCases.read(casesFile, o.cases() != null));
    List<String> state = s.writes() ? s.tables() : List.of();
    Map<String, Object> golden = new LinkedHashMap<>();
    try (TxRunner legacy = legacy(s, o, res, setup, state, out.resolve("legacy"))) {
      for (CharacterizationCase c : cases) {
        golden.put(c.id(), legacy.run(c));
      }
      // AS-IS 회귀 테스트(D-098)가 쓸 실행기 설정을 닫기 전에 떠 둔다
      lastProbe = AsIsTests.Probe.of(legacy);
    }
    if (golden.values().stream()
        .allMatch(v -> v instanceof Map<?, ?> m && "HARNESS_ERROR".equals(m.get("errCode")))) {
      throw new IllegalStateException("원본 실행이 모든 케이스에서 실패했다: " + golden.values().iterator().next());
    }
    Files.writeString(
        out.resolve("golden.json"),
        ModernizationAgent.casesJson(cases, golden, null),
        StandardCharsets.UTF_8);
    return new ApiRun(setup, cases, golden, state);
  }

  /** 생성 → 검증 → 피드백 루프. 시도 결과는 {@code done} 에 쌓는다. */
  private static AgentReport.Status loop(
      Target t,
      int max,
      CodeGenerator generator,
      String brief,
      Path out,
      List<AgentReport.Attempt> done)
      throws IOException {
    String feedback = "";
    for (int n = 1; n <= max; n++) {
      Optional<GeneratedCode> code = generator.generate(new GenerationRequest(n, brief, feedback));
      if (code.isEmpty()) {
        return AgentReport.Status.NO_MORE_CODE;
      }
      AgentReport.Attempt a = t.attempt(n, code.get(), out.resolve("attempt-" + n));
      done.add(a);
      if (a.feedback().isEmpty()) {
        return AgentReport.Status.PASSED;
      }
      feedback = a.feedback();
    }
    return AgentReport.Status.FAILED;
  }

  /** 스키마: 모듈의 {@code db/schema.sql}, 없으면 분석 루트의 {@code db/schema.sql}. */
  private Path schema(ApiSlice s) {
    for (Path p : List.of(s.module().resolve("db/schema.sql"), root.resolve("db/schema.sql"))) {
      if (Files.isRegularFile(p)) {
        return p;
      }
    }
    throw new UnsupportedTransactionException(
        s.entry()
            + ": 검증 DB 스키마가 없다 — --schema 로 H2(MySQL 모드)에서 도는 CREATE 문 파일을 준다(모듈의 db/schema.sql 이 기본)");
  }

  /** 원본 자원 폴더에서 찾은 것: MyBatis 설정·매퍼 XML·앱 설정·메시지 묶음. */
  record Resources(
      Path mybatisConfig,
      List<Path> mappers,
      List<Path> appProperties,
      List<Path> messageFiles,
      List<String> bundles) {}

  static Resources resources(Path dir) throws IOException {
    Path config = null;
    List<Path> mappers = new ArrayList<>();
    List<Path> app = new ArrayList<>();
    List<Path> messages = new ArrayList<>();
    Set<String> bundles = new LinkedHashSet<>();
    if (Files.isDirectory(dir)) {
      try (Stream<Path> st = Files.walk(dir)) {
        for (Path p : st.filter(Files::isRegularFile).sorted().toList()) {
          String name = p.getFileName().toString();
          String rel = dir.relativize(p).toString().replace('\\', '/');
          if (name.endsWith(".xml")) {
            String t = Files.readString(p, StandardCharsets.UTF_8);
            if (t.contains("<mapper") && t.contains("namespace")) {
              mappers.add(p);
              continue;
            }
            if (config == null
                && t.contains("<configuration")
                && t.toLowerCase(Locale.ROOT).contains("mybatis")) {
              config = p;
              continue;
            }
          }
          if (rel.matches("application\\.(properties|ya?ml)")) {
            app.add(p);
          } else if (name.startsWith("message") && name.matches(".*\\.(properties|xml)")) {
            messages.add(p);
            bundles.add(
                "classpath:" + rel.replaceAll("(_[a-z]{2}(_[A-Z]{2})?)?\\.(properties|xml)$", ""));
          }
        }
      }
    }
    return new Resources(config, mappers, app, messages, List.copyOf(bundles));
  }

  private TxRunner legacy(
      ApiSlice s, ApiOptions o, Resources res, List<String> setup, List<String> state, Path out)
      throws IOException {
    List<Path> libs = o.legacyClasspath();
    Path java = s.module().resolve("src/main/java");
    List<Path> sources = new ArrayList<>(JavaBuild.javaFiles(java));
    sources.add(Probes.write("LegacyApiProbe", out.resolve("probe")));
    Path classes = out.resolve("classes");
    JavaBuild.Result r = JavaBuild.compile(sources, libs, classes, LEGACY_RELEASE, true);
    Files.writeString(out.resolve("compile.log"), r.log(), StandardCharsets.UTF_8);
    if (!r.ok()) {
      throw new IllegalStateException(
          "원본이 컴파일되지 않는다(원본 라이브러리 --legacy-cp 확인, 예: 원본 pom 을 mvn dependency:build-classpath 로 푼 목록):\n"
              + r.log());
    }
    List<Path> cp = new ArrayList<>(List.of(classes, s.module().resolve("src/main/resources")));
    cp.addAll(libs);
    Map<String, String> config = new LinkedHashMap<>();
    config.put("handler.class", s.handlerClass());
    config.put("module.packages", String.join("\n", modulePackages(s.handlerClass())));
    config.put("module.classes", String.join("\n", classNames(classes)));
    config.put("mybatis.config", res.mybatisConfig() == null ? "" : res.mybatisConfig().toString());
    config.put(
        "mybatis.mappers",
        res.mappers().stream().map(Path::toString).collect(Collectors.joining("\n")));
    config.put(
        "app.properties",
        res.appProperties().stream().map(Path::toString).collect(Collectors.joining("\n")));
    config.put("messages.basenames", String.join("\n", res.bundles()));
    config.put(
        "legacy.props",
        o.legacyProperties().entrySet().stream()
            .map(e -> e.getKey() + "=" + e.getValue())
            .collect(Collectors.joining("\n")));
    return new TxRunner("legacy", cp, LEGACY_PROBE, config, setup, state).mode(H2_MODE);
  }

  /** 모듈 패키지 뿌리 = 핸들러 패키지 앞 두 단계({@code kr.sample}·{@code com.vbank}). */
  static List<String> modulePackages(String handlerClass) {
    String[] p = handlerClass.split("\\.");
    return List.of(
        p.length >= 3
            ? p[0] + "." + p[1]
            : handlerClass.substring(0, handlerClass.lastIndexOf('.')));
  }

  /** 컴파일한 원본 클래스 이름(중첩·실행기는 뺀다). */
  static List<String> classNames(Path classes) throws IOException {
    try (Stream<Path> st = Files.walk(classes)) {
      return st.filter(
              p -> p.toString().endsWith(".class") && !p.getFileName().toString().contains("$"))
          .map(
              p ->
                  classes
                      .relativize(p)
                      .toString()
                      .replace('\\', '/')
                      .replaceAll("\\.class$", "")
                      .replace('/', '.'))
          .filter(n -> !n.startsWith("sysmri.probe."))
          .sorted()
          .toList();
    }
  }

  /** 모듈의 공통 처리 원문: {@code @ControllerAdvice}·{@code @RestControllerAdvice}·{@code @Aspect}. */
  static List<Path> commonFiles(Path java) throws IOException {
    List<Path> out = new ArrayList<>();
    for (Path f : JavaBuild.javaFiles(java)) {
      String t = Files.readString(f, StandardCharsets.UTF_8);
      if (t.matches("(?s).*@(Rest)?ControllerAdvice\\b.*") || t.matches("(?s).*@Aspect\\b.*")) {
        out.add(f);
      }
    }
    return out;
  }

  private List<String> rel(List<Path> files) {
    return files.stream()
        .map(p -> root.relativize(p.toAbsolutePath().normalize()).toString().replace('\\', '/'))
        .toList();
  }

  static String defaultPackage(ApiSlice s) {
    String[] parts = s.handlerClass().split("\\.");
    String head = parts.length >= 3 ? parts[0] + "." + parts[1] : "modern";
    return head + ".modern." + s.slug();
  }

  /** 생성 코드 한 시도: 쓰기 → 컴파일(--release 21) → 같은 요청으로 실행 → 원본과 비교 → 피드백. */
  private record Target(
      ApiSlice slice, String pkg, List<Path> libs, ApiRun run, List<Path> messages) {

    private List<CharacterizationCase> cases() {
      return run.cases();
    }

    private Map<String, Object> golden() {
      return run.golden();
    }

    AgentReport.Attempt attempt(int n, GeneratedCode code, Path dir) throws IOException {
      Path src = dir.resolve("generated");
      Path base = src.toAbsolutePath().normalize();
      for (Map.Entry<String, String> e : code.files().entrySet()) {
        Path f = base.resolve(e.getKey()).normalize();
        if (!f.startsWith(base)) {
          throw new IllegalArgumentException("생성 파일 경로가 폴더 밖을 가리킨다: " + e.getKey());
        }
        Files.createDirectories(f.getParent());
        Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
      }
      List<Path> sources = new ArrayList<>(JavaBuild.javaFiles(src));
      if (sources.isEmpty()) {
        return failed(n, "생성 결과에 .java 파일이 없다.");
      }
      sources.add(Probes.write("TargetApiProbe", dir.resolve("probe")));
      Path classes = dir.resolve("classes");
      JavaBuild.Result r = JavaBuild.compile(sources, libs, classes, TargetAttempts.RELEASE);
      Files.writeString(dir.resolve("compile.log"), r.log(), StandardCharsets.UTF_8);
      if (!r.ok()) {
        return failed(n, "컴파일 실패:\n" + r.log());
      }
      Path resources = src.resolve("src/main/resources");
      ApiMessages.copy(slice.module().resolve("src/main/resources"), messages, resources);
      List<Path> cp = new ArrayList<>(List.of(classes, resources));
      cp.addAll(libs);
      Map<String, String> config = new LinkedHashMap<>();
      config.put("target.package", pkg);
      config.put("messages.basenames", String.join("\n", resources(resources).bundles()));
      Map<String, Object> actual = new LinkedHashMap<>();
      try (TxRunner target =
          new TxRunner("target", cp, TARGET_PROBE, config, run.setup(), run.state())
              .mode(H2_MODE)) {
        for (CharacterizationCase c : cases()) {
          actual.put(c.id(), target.run(c));
        }
      } catch (TxRunner.ProbeException e) {
        return failed(n, "새 코드를 띄우지 못했다(생성 규칙 확인): " + e.getMessage());
      }
      Files.writeString(
          dir.resolve("verify.json"),
          ModernizationAgent.casesJson(cases(), golden(), actual),
          StandardCharsets.UTF_8);
      return judge(n, actual);
    }

    private AgentReport.Attempt judge(int n, Map<String, Object> actual) {
      List<String> failed = new ArrayList<>();
      List<CharacterizationCase> timeOnly = new ArrayList<>();
      StringBuilder fb = new StringBuilder();
      int shown = 0;
      for (CharacterizationCase c : cases()) {
        Object want = golden().get(c.id());
        Object got = actual.get(c.id());
        if (Objects.equals(want, got)) {
          continue;
        }
        failed.add(c.id());
        if (TargetAttempts.timeFormatDiff(want, got, "") != null) {
          timeOnly.add(c);
        } else if (shown++ < TargetAttempts.MAX_FEEDBACK_CASES) {
          fb.append("- ")
              .append(c.id())
              .append(" (")
              .append(c.label())
              .append(") 요청 ")
              .append(AgentJson.write(c.input()))
              .append('\n');
          String where = firstDiff(want, got, "");
          if (where != null) {
            fb.append("  첫 차이: ").append(where).append('\n');
          }
          fb.append("  원본:   ")
              .append(clip(want))
              .append("\n  새 코드: ")
              .append(clip(got))
              .append('\n');
        }
      }
      if (!timeOnly.isEmpty()) {
        String id = timeOnly.get(0).id();
        fb.append("- 문자열 속 시각의 형식만 다른 케이스 ")
            .append(timeOnly.size())
            .append("개(")
            .append(
                timeOnly.stream().map(CharacterizationCase::id).collect(Collectors.joining(", ")))
            .append(") — 나머지 값은 같다. 예 ")
            .append(id)
            .append(' ')
            .append(TargetAttempts.timeFormatDiff(golden().get(id), actual.get(id), ""))
            .append('\n');
      }
      String feedback =
          failed.isEmpty()
              ? ""
              : "특성 케이스 " + cases().size() + "개 중 " + failed.size() + "개가 원본과 다르다:\n" + fb;
      return new AgentReport.Attempt(n, true, cases().size() - failed.size(), failed, feedback);
    }

    private AgentReport.Attempt failed(int n, String feedback) {
      return new AgentReport.Attempt(
          n, false, 0, cases().stream().map(CharacterizationCase::id).toList(), feedback);
    }
  }

  /** 두 값의 첫 차이 위치와 값({@code body.rtnData.list[0].title: "a" → "b"}). 같으면 null. */
  static String firstDiff(Object want, Object got, String path) {
    if (Objects.equals(want, got)) {
      return null;
    }
    if (want instanceof Map<?, ?> w && got instanceof Map<?, ?> g) {
      return mapDiff(w, g, path);
    }
    if (want instanceof List<?> w && got instanceof List<?> g) {
      return listDiff(w, g, path);
    }
    return "`" + path + "`: " + AgentJson.write(want) + " → " + AgentJson.write(got);
  }

  private static String mapDiff(Map<?, ?> w, Map<?, ?> g, String path) {
    Set<Object> keys = new LinkedHashSet<>(w.keySet());
    keys.addAll(g.keySet());
    for (Object k : keys) {
      String p = path.isEmpty() ? String.valueOf(k) : path + "." + k;
      if (!w.containsKey(k)) {
        return "`" + p + "` 원본에 없는 필드";
      }
      if (!g.containsKey(k)) {
        return "`" + p + "` 새 코드에 없는 필드";
      }
      String d = firstDiff(w.get(k), g.get(k), p);
      if (d != null) {
        return d;
      }
    }
    return null;
  }

  private static String listDiff(List<?> w, List<?> g, String path) {
    if (w.size() != g.size()) {
      return "`" + path + "` 원소 수 " + w.size() + " → " + g.size();
    }
    for (int i = 0; i < w.size(); i++) {
      String d = firstDiff(w.get(i), g.get(i), path + "[" + i + "]");
      if (d != null) {
        return d;
      }
    }
    return null;
  }

  private static String clip(Object v) {
    String s = AgentJson.write(v);
    return s.length() <= TargetAttempts.MAX_VALUE_CHARS
        ? s
        : s.substring(0, TargetAttempts.MAX_VALUE_CHARS) + " …";
  }

  static String markdown(Report r) {
    StringBuilder sb = new StringBuilder(summary(r));
    attempts(sb, r);
    tests(sb, r);
    return sb.toString();
  }

  private static String summary(Report r) {
    ApiSlice s = r.slice();
    StringBuilder sb = new StringBuilder();
    sb.append("# 현대화 에이전트 보고서 — API ").append(s.verb()).append(' ').append(s.path()).append("\n\n");
    sb.append("- 결과: **")
        .append(
            switch (r.status()) {
              case PASSED -> "통과";
              case FAILED -> "실패(시도 상한)";
              case NO_MORE_CODE -> "중단(생성기가 더 내지 않음)";
            })
        .append("**\n");
    sb.append("- 진입점 `")
        .append(s.entry())
        .append("` · 패턴 ")
        .append(s.pattern().isEmpty() ? "-" : s.pattern())
        .append(" · 원본 핸들러 `")
        .append(s.handlerClass())
        .append('#')
        .append(s.handlerMethod())
        .append("`\n");
    sb.append("- SQL ")
        .append(s.queries().size())
        .append("개 · 테이블 ")
        .append(String.join(", ", s.tables()))
        .append(s.writes() ? " (쓰기 — 요청 뒤 테이블 상태도 비교)" : "")
        .append('\n');
    sb.append("- 특성 케이스 ")
        .append(r.cases())
        .append("개(원본을 실제로 돌린 결과 `golden.json`) · 생성기 `")
        .append(r.generator())
        .append("` · 새 코드 패키지 `")
        .append(r.pkg())
        .append("`\n\n");
    return sb.toString();
  }

  private static void attempts(StringBuilder sb, Report r) {
    sb.append("| 시도 | 컴파일 | 원본과 같음 | 다른 케이스 |\n| --- | --- | --- | --- |\n");
    for (AgentReport.Attempt a : r.attempts()) {
      sb.append("| ")
          .append(a.number())
          .append(" | ")
          .append(a.compiled() ? "성공" : "실패")
          .append(" | ")
          .append(a.passed())
          .append('/')
          .append(r.cases())
          .append(" | ")
          .append(a.failedCases().isEmpty() ? "-" : String.join(", ", a.failedCases()))
          .append(" |\n");
    }
    for (AgentReport.Attempt a : r.attempts()) {
      if (!a.feedback().isEmpty()) {
        sb.append("\n## 시도 ")
            .append(a.number())
            .append(" 피드백\n\n```\n")
            .append(a.feedback().strip())
            .append("\n```\n");
      }
    }
  }

  private static void tests(StringBuilder sb, Report r) {
    if (r.tests() != null) {
      CharacterizationTests.Result t = r.tests();
      sb.append("\n## 특성 테스트(JUnit)\n\n- `")
          .append(t.written().testClass())
          .append("` 케이스 ")
          .append(t.written().cases())
          .append("개 · ")
          .append(
              !t.ran() ? "실행 안 함(JUnit 클래스패스 없음)" : t.passed() ? "통과" : "실패 " + t.failed() + "개")
          .append("\n- 생성 프로젝트: `attempt-")
          .append(r.attempts().size())
          .append("/generated` (pom.xml·특성 테스트 포함)\n");
    }
  }
}
