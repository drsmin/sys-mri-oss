package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 현대화 에이전트(FR-50·51, D-026). ① 거래 선정(난이도 순서, 빠른 성과 우선) ② 분석 묶음 ③ 원본을 그대로 빌드·실행해 특성 케이스 결과(골든) 기록 ④
 * 브리프 ⑤ 생성 → 컴파일 → 같은 DB·입력으로 차등 검증 → 다르면 차이를 피드백으로 다시 생성(상한 {@link AgentOptions#maxAttempts()}).
 * 통과 판정은 에이전트가 한다 — 생성기는 코드를 낼 뿐이다.
 */
public final class ModernizationAgent {

  private final CodeGraph graph;
  private final Classification classification;
  private final DifficultyResult difficulty;
  private final Path root;

  public ModernizationAgent(
      CodeGraph graph,
      Classification classification,
      DifficultyResult difficulty,
      Path sourceRoot) {
    this.graph = graph;
    this.classification = classification;
    this.difficulty = difficulty;
    this.root = sourceRoot.toAbsolutePath().normalize();
  }

  /**
   * 거래를 고른다. 진입점을 주면 그 거래, 아니면 현대화 순서(FR-113)대로 빠른 성과 후보를 먼저, 그다음 나머지에서 이번 판이 다룰 수 있는 첫 거래.
   *
   * @throws UnsupportedTransactionException 준 거래를 다룰 수 없거나 다룰 수 있는 거래가 없다
   */
  public TransactionSlice select(String entry) throws IOException {
    return select(entry, null);
  }

  /**
   * @param txCode 화면이 거래코드 여럿을 부를 때 고를 것(진입점을 줄 때만 쓴다). null 이면 하나뿐일 때 그것
   */
  public TransactionSlice select(String entry, String txCode) throws IOException {
    SliceBuilder b =
        new SliceBuilder(
            graph, new PatternClassifier(new GraphQuery(graph), classification.rules()), root);
    if (entry != null) {
      return b.build(transaction(entry), txCode);
    }
    List<TransactionScore> order = new ArrayList<>(difficulty.transactions());
    order.sort(
        Comparator.comparing((TransactionScore t) -> !t.quickWin())
            .thenComparingInt(TransactionScore::rank));
    List<String> skipped = new ArrayList<>();
    for (TransactionScore t : order) {
      try {
        return b.build(transaction(t.entry()), null);
      } catch (UnsupportedTransactionException e) {
        skipped.add(e.getMessage());
      }
    }
    throw new UnsupportedTransactionException("다룰 수 있는 거래가 없다:\n" + String.join("\n", skipped));
  }

  private Transaction transaction(String entry) {
    return classification.transactions().stream()
        .filter(t -> t.entry().equals(entry))
        .findFirst()
        .orElseThrow(() -> new UnsupportedTransactionException("거래가 없다: " + entry));
  }

  public AgentReport run(AgentOptions given, CodeGenerator generator) throws IOException {
    return run(given, generator, null);
  }

  /**
   * @param commonProject 이미 모은 프로젝트({@code sysmri assemble} 결과, D-062). 주면 그 공통 타입을 브리프에 싣고, 생성 코드가
   *     import 해 쓰면 원문 그대로 넣는다. null 이면 없음
   */
  public AgentReport run(AgentOptions given, CodeGenerator generator, Path commonProject)
      throws IOException {
    CommonTypes commons =
        commonProject == null ? CommonTypes.NONE : CommonTypes.read(commonProject);
    Ready r = ready(given, commons);
    try (URLClassLoader channel =
        ChannelLoader.prepare(
            r.s().boundary(), r.o().channelClasspath(), r.out().resolve("channel"))) {
      return verify(r.s(), r.o(), generator, r.out(), r.p(), channel);
    }
  }

  /**
   * AS-IS 거래 기록(D-096): 원본을 그대로 빌드·실행해 특성 케이스 결과만 남긴다 — 생성기·LLM 없이. 사람(또는 SI)이 짠 TO-BE 를 검증할
   * JUnit·리플레이의 기대값 원본이다. 산출 폴더에 {@code record.json} 과(없으면) 매핑 초안 {@code mapping.properties}.
   */
  public AsIsRecord record(AgentOptions given) throws IOException {
    return recorded(given).record();
  }

  /**
   * 지금(AS-IS) 프로젝트에 넣을 회귀 테스트 재료(D-098): 기록과 같이 원본을 돌리고, 실행기 설정(빈 구성·iBATIS 설정 경로)까지 남긴다. 기록 {@code
   * record.json} 도 같이 쓴다 — 같은 기대값으로 나중에 TO-BE 도 검증한다.
   */
  public AsIsTests.Plan asisPlan(AgentOptions given) throws IOException {
    Recorded rc = recorded(given);
    TransactionSlice s = rc.ready().s();
    return new AsIsTests.Plan(
        s.txCode().isEmpty() ? s.serviceMethod() : s.txCode(),
        s.txCode(),
        s.name(),
        s.serviceClass() + "#" + s.serviceMethod(),
        s.legacyModule(),
        rc.probe(),
        rc.ready().p().setup(),
        rc.ready().p().cases(),
        rc.golden());
  }

  /** 기록 한 번의 결과: 준비물·원본 결과·실행기 설정(닫기 전에 떠 둔 것)·기록. */
  private record Recorded(
      Ready ready, Map<String, Object> golden, AsIsTests.Probe probe, AsIsRecord record) {}

  private Recorded recorded(AgentOptions given) throws IOException {
    Ready r = ready(given, CommonTypes.NONE);
    Map<String, Object> golden;
    AsIsTests.Probe probe;
    try (URLClassLoader channel =
            ChannelLoader.prepare(
                r.s().boundary(), r.o().channelClasspath(), r.out().resolve("channel"));
        TxRunner legacy =
            LegacyHarness.prepare(
                    r.s(), r.o(), r.p().setup(), r.p().state(), r.out().resolve("legacy"))
                .reply(MciReply.legacy(r.s().boundary(), new java.util.TreeMap<>(), channel))
                .wire(WireShape.forBoundary(r.s().boundary()))) {
      golden = golden(legacy, r.p().cases());
      probe = AsIsTests.Probe.of(legacy);
    }
    AsIsRecord rec = AsIsRecord.of(r.s(), r.p().setup(), r.p().state(), r.p().cases(), golden);
    rec.write(r.out());
    return new Recorded(r, golden, probe, rec);
  }

  /** 거래 하나를 돌릴 준비: 고른 거래, 설정을 반영한 옵션, 산출 폴더, 원본·새 코드가 같이 쓰는 준비물. */
  private record Ready(TransactionSlice s, AgentOptions o, Path out, Prepared p) {}

  private Ready ready(AgentOptions given, CommonTypes commons) throws IOException {
    TransactionSlice s = select(given.entry(), given.txCode());
    // 시스템 공통 설정 파일(D-041): 주지 않았으면 스키마 옆 agent.properties
    AgentOptions o = given.withSettings(AgentSettings.resolve(given.settings(), s.schema()));
    Path out = o.out().toAbsolutePath().normalize();
    Files.createDirectories(out);
    List<String> schema = SqlTexts.statements(Files.readString(s.schema(), StandardCharsets.UTF_8));
    Path seedFile = o.seed() != null ? o.seed() : s.schema().resolveSibling("seed.sql");
    List<String> seed =
        new ArrayList<>(
            Files.isRegularFile(seedFile)
                ? SqlTexts.statements(Files.readString(seedFile, StandardCharsets.UTF_8))
                : List.of());
    // 그 거래만 쓰는 추가 시드(공용 시드에 넣으면 다른 거래의 자동 케이스 값이 바뀐다, D-029)
    Path txSeed = s.schema().resolveSibling("cases").resolve(s.txCode() + ".seed.sql");
    if (Files.isRegularFile(txSeed)) {
      seed.addAll(SqlTexts.statements(Files.readString(txSeed, StandardCharsets.UTF_8)));
    }
    List<String> setup = new ArrayList<>(schema);
    setup.addAll(seed);
    List<CharacterizationCase> cases =
        InputCases.derive(
            s.inputs(),
            SqlTexts.insertedValues(seed),
            extraCases(s, o),
            ValueHints.ofQueries(s.queries()));
    if (s.boundary().telegram() != null) {
      // MCI TCP: 백엔드는 전문을 레이아웃으로 잘라 읽은 값을 받는다 — 원본·새 코드 모두 그 값으로 돈다(D-029)
      cases = s.boundary().telegram().shape(cases);
    }
    List<String> state = s.writes() ? tableNames(s.tables()) : List.of();
    return new Ready(s, o, out, new Prepared(schema, setup, cases, state, commons));
  }

  /** 원본·새 코드가 같이 쓰는 준비물: 스키마 문장, 스키마+시드, 특성 케이스, 상태를 비교할 테이블. */
  private record Prepared(
      List<String> schema,
      List<String> setup,
      List<CharacterizationCase> cases,
      List<String> state,
      CommonTypes commons) {}

  private AgentReport verify(
      TransactionSlice s,
      AgentOptions o,
      CodeGenerator generator,
      Path out,
      Prepared p,
      ClassLoader channel)
      throws IOException {
    List<String> setup = p.setup();
    List<CharacterizationCase> cases = p.cases();
    List<String> state = p.state();
    // 채널 로더에 없는데 원본 응답에 든 클래스 → 직렬 버전. 운영 채널엔 공유 jar 로 있다고 본다(D-030·031)
    Map<String, Long> shared = new java.util.TreeMap<>();
    Map<String, Object> golden;
    List<ExternalPorts.Port> ports;
    WireShape wire = WireShape.forBoundary(s.boundary());
    try (TxRunner legacy =
        LegacyHarness.prepare(s, o, setup, state, out.resolve("legacy"))
            .reply(MciReply.legacy(s.boundary(), shared, channel))
            .wire(wire)) {
      golden = golden(legacy, cases);
      ports = ExternalPorts.called(legacy.ports(), golden);
    }
    if (channel != null && !shared.isEmpty()) {
      Files.writeString(
          out.resolve("channel/shared-classes.txt"),
          String.join("\n", shared.keySet()) + "\n",
          StandardCharsets.UTF_8);
    }
    Files.writeString(
        out.resolve("golden.json"), casesJson(cases, golden, null), StandardCharsets.UTF_8);
    String pkg = o.targetPackage() != null ? o.targetPackage() : defaultPackage(s);
    String brief = brief(s, p, pkg, ports, golden);
    Files.writeString(out.resolve("brief.md"), brief, StandardCharsets.UTF_8);
    TargetAttempts.Expected expected =
        new TargetAttempts.Expected(cases, golden, state, new Channel(shared, channel));
    TargetAttempts attempts =
        new TargetAttempts(s, pkg, o.targetClasspath(), setup, expected).commons(p.commons());
    List<AgentReport.Attempt> done = new ArrayList<>();
    AgentReport.Status status = AgentReport.Status.FAILED;
    String feedback = "";
    for (int n = 1; n <= o.maxAttempts(); n++) {
      Optional<GeneratedCode> code = generator.generate(new GenerationRequest(n, brief, feedback));
      if (code.isEmpty()) {
        status = AgentReport.Status.NO_MORE_CODE;
        break;
      }
      AgentReport.Attempt a = attempts.run(n, code.get(), out.resolve("attempt-" + n));
      done.add(a);
      if (a.feedback().isEmpty()) {
        status = AgentReport.Status.PASSED;
        break;
      }
      feedback = a.feedback();
    }
    Delivered d =
        status == AgentReport.Status.PASSED
            ? deliver(
                s,
                o,
                new Target(pkg, setup, ports, wire, p.commons()),
                expected,
                out.resolve("attempt-" + done.size()))
            : new Delivered(null, null, null);
    TransactionScore score = difficulty.find(s.entry()).orElse(null);
    AgentReport report =
        new AgentReport(
            status,
            s,
            score == null ? -1 : score.score(),
            score != null && score.quickWin(),
            cases.size(),
            done,
            generator.name(),
            out,
            d.tests(),
            d.build(),
            d.buildCheck());
    writeReport(out, report, o.settingsOrNone());
    return report;
  }

  /** 생성기에 줄 브리프 — 이미 모은 공통 타입(D-062)이 있으면 그 원문 절을 끝에 붙인다. */
  private String brief(
      TransactionSlice s,
      Prepared p,
      String pkg,
      List<ExternalPorts.Port> ports,
      Map<String, Object> golden)
      throws IOException {
    return Brief.write(
            s,
            root,
            Brief.contract(s, pkg, outputFields(golden), p.state(), ports, p.commons()),
            ddl(p.schema(), s.tables(), s.queries()),
            p.cases(),
            golden)
        + p.commons().briefSection();
  }

  private static void writeReport(Path out, AgentReport report, AgentSettings settings)
      throws IOException {
    Files.writeString(
        out.resolve("report.md"),
        ReportWriter.markdown(report) + ReportWriter.settings(settings),
        StandardCharsets.UTF_8);
  }

  /** 통과한 코드에 넣은 것: JUnit 특성 테스트(D-035)와 빌드 파일(D-037), 빌드 확인 결과(D-039, 안 돌렸으면 null). */
  private record Delivered(
      CharacterizationTests.Result tests,
      ProjectBuild.Written build,
      BuildCheck.Result buildCheck) {}

  /** 새 코드 쪽 설정: base 패키지, 스키마+시드, 원본이 부른 외부 연동 포트. */
  private record Target(
      String pkg,
      List<String> setup,
      List<ExternalPorts.Port> ports,
      WireShape wire,
      CommonTypes commons) {}

  /** 통과한 코드를 원본 없이도 서게: 특성 테스트를 넣고, 검증에 쓴 라이브러리 버전 그대로 빌드 파일을 쓴다. */
  private static Delivered deliver(
      TransactionSlice s, AgentOptions o, Target t, TargetAttempts.Expected expected, Path attempt)
      throws IOException {
    // 생성 코드가 이미 모은 공통 타입을 쓰면(D-062) 특성 테스트·실행 클래스가 그 패키지도 스캔한다
    String commonPkg =
        t.commons().usedIn(attempt.resolve("generated")).isEmpty() ? "" : t.commons().pkg();
    CharacterizationTests.Result tests = characterize(s, o, t, commonPkg, expected, attempt);
    LegacyCompat.write(attempt.resolve("generated"), s, t.pkg(), t.wire());
    ProjectBuild.Written build =
        ProjectBuild.write(
            attempt.resolve("generated"),
            s,
            commonPkg.isEmpty() ? List.of(t.pkg()) : List.of(t.pkg(), commonPkg),
            t.ports(),
            new ProjectBuild.Inputs(
                o.targetClasspath(),
                Optional.of(tests.written().testClass()),
                o.settingsOrNone().was()));
    BuildCheck.Result check =
        o.buildCheck().isEmpty()
            ? null
            : BuildCheck.run(
                o.buildCheck(), attempt.resolve("generated"), attempt.resolve("build-check.log"));
    return new Delivered(tests, build, check);
  }

  /** 통과한 코드에 원본 결과를 기대값으로 고정한 JUnit 특성 테스트를 넣고(D-035), JUnit 클래스패스가 있으면 돌린다 — 원본 퇴역 뒤의 안전망. */
  private static CharacterizationTests.Result characterize(
      TransactionSlice s,
      AgentOptions o,
      Target t,
      String commonPkg,
      TargetAttempts.Expected expected,
      Path attempt)
      throws IOException {
    CharacterizationTests.Written w =
        CharacterizationTests.write(
            attempt.resolve("generated"), s, t.pkg(), commonPkg, t.setup(), expected);
    return CharacterizationTests.run(
        w,
        attempt.resolve("classes"),
        o.targetClasspath(),
        o.junitClasspath(),
        attempt.resolve("junit"));
  }

  /** 업무 케이스: {@code --cases}, 없으면 스키마 옆 {@code cases/<거래코드>.tsv}(있을 때만). */
  private static List<CaseFile.Row> extraCases(TransactionSlice s, AgentOptions o)
      throws IOException {
    Path f =
        o.cases() != null
            ? o.cases()
            : s.schema().resolveSibling("cases").resolve(s.txCode() + ".tsv");
    List<CaseFile.Row> rows = Files.isRegularFile(f) ? CaseFile.read(f) : List.of();
    if (o.cases() != null && rows.isEmpty()) {
      throw new IllegalArgumentException("업무 케이스 파일이 없거나 비었다: " + o.cases());
    }
    return rows;
  }

  /**
   * 새 코드 쪽 채널 판정 재료(D-031).
   *
   * @param known 채널 로더에 없지만 원본 응답에 나온 클래스(공유로 본다) → 직렬 버전
   * @param loader 채널 클래스로더. null 이면 근사
   */
  record Channel(Map<String, Long> known, ClassLoader loader) {}

  /** 원본 결과(케이스 id → 결과). */
  private static Map<String, Object> golden(TxRunner legacy, List<CharacterizationCase> cases) {
    Map<String, Object> golden = new LinkedHashMap<>();
    for (CharacterizationCase c : cases) {
      golden.put(c.id(), legacy.run(c));
    }
    boolean allBroken =
        golden.values().stream()
            .allMatch(v -> v instanceof Map<?, ?> m && "HARNESS_ERROR".equals(m.get("errCode")));
    if (allBroken) {
      throw new IllegalStateException("원본 실행이 모든 케이스에서 실패했다: " + golden.values().iterator().next());
    }
    return golden;
  }

  static String casesJson(
      List<CharacterizationCase> cases, Map<String, Object> expected, Map<String, Object> actual) {
    StringBuilder sb = new StringBuilder("[\n");
    for (int i = 0; i < cases.size(); i++) {
      CharacterizationCase c = cases.get(i);
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", c.id());
      row.put("label", c.label());
      row.put("input", c.input());
      row.put("expected", expected.get(c.id()));
      if (actual != null) {
        row.put("actual", actual.get(c.id()));
        row.put("pass", java.util.Objects.equals(expected.get(c.id()), actual.get(c.id())));
      }
      sb.append("  ").append(AgentJson.write(row)).append(i + 1 < cases.size() ? ",\n" : "\n");
    }
    return sb.append("]\n").toString();
  }

  /** 원본 결과에 나온 데이터 필드 이름(목록이면 원소의 필드). */
  static Set<String> outputFields(Map<String, Object> golden) {
    Set<String> out = new TreeSet<>();
    for (Object g : golden.values()) {
      if (g instanceof Map<?, ?> m) {
        Object data = m.get("data");
        List<?> rows = data instanceof List<?> l ? l : data == null ? List.of() : List.of(data);
        for (Object r : rows) {
          if (r instanceof Map<?, ?> fields) {
            fields.keySet().forEach(k -> out.add(String.valueOf(k)));
          }
        }
      }
    }
    return out;
  }

  static String defaultPackage(TransactionSlice s) {
    String[] parts = s.serviceClass().split("\\.");
    String head = parts.length >= 3 ? parts[0] + "." + parts[1] : "modern";
    String tail = s.txCode().isEmpty() ? s.serviceMethod() : s.txCode();
    return head + ".modern." + tail.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
  }

  /** {@code table:TB_X} → {@code TB_X}. */
  static List<String> tableNames(List<String> tables) {
    return tables.stream()
        .map(t -> t.substring(t.indexOf(':') + 1).toUpperCase(Locale.ROOT))
        .toList();
  }

  /** 스키마 문장 중 거래가 닿는 테이블의 CREATE 문 + SQL 이 쓰는 시퀀스의 CREATE 문. */
  static List<String> ddl(List<String> schema, List<String> tables, List<SliceQuery> queries) {
    List<String> out = new ArrayList<>();
    String sql =
        queries.stream()
            .map(q -> q.source() + "\n" + q.sql())
            .collect(java.util.stream.Collectors.joining("\n"))
            .toUpperCase(Locale.ROOT);
    for (String st : schema) {
      String up = st.toUpperCase(Locale.ROOT);
      java.util.regex.Matcher seq =
          java.util.regex.Pattern.compile("(?s)CREATE\\s+SEQUENCE\\s+([\\w$.]+).*").matcher(up);
      if (seq.matches()
          && java.util.regex.Pattern.compile(
                  "\\b" + java.util.regex.Pattern.quote(seq.group(1)) + "\\b")
              .matcher(sql)
              .find()) {
        out.add(st);
        continue;
      }
      for (String t : tables) {
        String name = t.substring(t.indexOf(':') + 1).toUpperCase(Locale.ROOT);
        if (up.matches("(?s)CREATE\\s+TABLE\\s+" + java.util.regex.Pattern.quote(name) + "\\b.*")) {
          out.add(st);
        }
      }
    }
    return out;
  }
}
