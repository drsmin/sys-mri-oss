package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.Step;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.FlowPath;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 분류된 거래(D-021)에서 현대화 분석 묶음을 만든다(D-026). 채널 → 백엔드 경계(연결 단계 {@code {…}})가 있는 거래만 다룬다 — 거래코드
 * 게이트웨이·MCI HTTP 허브·MCI TCP 전문(D-029) 모두 원본은 백엔드를 메서드(Map)로 부르고, 원본 실행기도 그렇게 부르기 때문이다. 백엔드 = 마지막 연결
 * 단계 다음의 SERVICE(없으면 DAO) 단계. 경계 종류는 그 경로의 경계 엣지 속성({@code tx.code}·{@code mci.protocol})으로 가른다.
 */
final class SliceBuilder {

  static final List<String> BUILD_MARKERS =
      List.of("pom.xml", "build.gradle", "build.gradle.kts", "build.xml");
  private static final Pattern LINE = Pattern.compile(":\\d+$");
  private static final Pattern STATEMENT_END =
      Pattern.compile(
          "</(select|insert|update|delete|statement|procedure|sql)>", Pattern.CASE_INSENSITIVE);
  private static final int MAX_QUERY_LINES = 200;

  private final CodeGraph graph;
  private final PatternClassifier classifier;
  private final Path root;

  SliceBuilder(CodeGraph graph, PatternClassifier classifier, Path sourceRoot) {
    this.graph = graph;
    this.classifier = classifier;
    this.root = sourceRoot.toAbsolutePath().normalize();
  }

  /**
   * 거래 하나의 묶음. 화면 하나가 거래코드 여럿을 부르면(로드 때 조회 + 버튼에 이체) {@code code} 로 고른다 — 흐름은 단계 순서로 묶여 첫 경로만 싣기
   * 때문에, 그 거래코드를 지나는 경로를 다시 추적해 백엔드·SQL·테이블·소스 파일을 모은다.
   *
   * @param code 거래코드. null 이면 하나뿐일 때 그것, 여럿이면 거절(고르라고 알린다)
   */
  TransactionSlice build(Transaction t, String code) throws IOException {
    if (t.flows().isEmpty() || t.pattern() == null) {
      throw new UnsupportedTransactionException(t.entry() + ": 분류된 흐름이 없다");
    }
    String tx = code(t, code);
    Set<String> backendNodes = new LinkedHashSet<>();
    Map<String, String> edge = new LinkedHashMap<>();
    List<List<Step>> flows = codePaths(t, tx, backendNodes, edge);
    List<Step> steps = flows.get(0);
    Step backend = backend(t.entry(), steps);
    Boundary boundary = new BoundaryResolver(graph, root).resolve(t.entry(), tx, edge);
    String ref = backend.ref();
    if (!ref.startsWith("java:") || !ref.contains("#")) {
      throw new UnsupportedTransactionException(t.entry() + ": 백엔드가 Java 메서드가 아니다(" + ref + ")");
    }
    String cls = ref.substring("java:".length(), ref.indexOf('#'));
    String method = ref.substring(ref.indexOf('#') + 1).replaceAll("\\(.*$", "");
    String serviceFile = file(backend.location());
    Map<String, SliceQuery> queries = new LinkedHashMap<>();
    Set<String> tables = new LinkedHashSet<>();
    collect(flows, queries, tables);
    if (tables.isEmpty()) {
      t.endpoints().forEach(e -> tables.add(e.table()));
    }
    if (tables.isEmpty()) {
      throw new UnsupportedTransactionException(t.entry() + ": 닿는 테이블이 없다");
    }
    Path module = module(root.resolve(serviceFile));
    for (String id : executed(backendNodes)) {
      if (!queries.containsKey(id) && graph.nodes().containsKey(id)) {
        queries.put(id, query(id));
      }
    }
    List<SliceQuery> qs = List.copyOf(queries.values());
    List<InputKey> inputs = inputs(serviceFile, method, qs);
    if (boundary.telegram() != null) {
      inputs = BoundaryResolver.telegramInputs(boundary.telegram(), inputs);
    }
    return new TransactionSlice(
        t.entry(),
        t.name(),
        t.patternId(),
        boundary,
        steps,
        cls,
        method,
        serviceFile,
        qs,
        List.copyOf(tables),
        module,
        schema(tables),
        inputs,
        sourceFiles(serviceFile, backendNodes, module));
  }

  /**
   * 게이트웨이 거래 표의 백엔드 메서드 하나의 입력 키(D-055). 채널 흐름 없이 백엔드 메서드부터 본다: 그 메서드와 거기서 부르는 메서드(깊이 {@value
   * #BACKEND_DEPTH})가 실행하는 SQL 의 바인드 변수·입력 Map 키 — {@link #build} 와 같은 {@link #inputs} 규칙.
   */
  List<InputKey> backendInputs(String methodId) throws IOException {
    CodeNode n = graph.nodes().get(methodId);
    if (n == null || n.location() == null || !methodId.contains("#")) {
      throw new UnsupportedTransactionException("백엔드 메서드가 그래프에 없다: " + methodId);
    }
    Set<String> nodes = new LinkedHashSet<>(List.of(methodId));
    for (int d = 0; d < BACKEND_DEPTH; d++) {
      for (CodeEdge e : graph.edges()) {
        if (e.kind() == EdgeKind.CALLS && nodes.contains(e.from())) {
          nodes.add(e.to());
        }
      }
    }
    List<SliceQuery> qs = new ArrayList<>();
    for (String id : executed(nodes)) {
      if (graph.nodes().containsKey(id)) {
        qs.add(query(id));
      }
    }
    String method = methodId.substring(methodId.indexOf('#') + 1).replaceAll("\\(.*$", "");
    return inputs(file(n.location()), method, qs);
  }

  private static final int BACKEND_DEPTH = 3;

  /**
   * 거래코드 {@code tx} 를 지나는 경로의 단계들. 거래코드 뒤 노드를 {@code backendNodes} 에, 첫 경계 엣지의 속성을 {@code edge} 에
   * 모은다. 없으면 대표 흐름 하나.
   */
  private List<List<Step>> codePaths(
      Transaction t, String tx, Set<String> backendNodes, Map<String, String> edge) {
    List<List<Step>> flows = new ArrayList<>();
    for (FlowPath p : classifier.trace(t.entry()).paths()) {
      int at = codeHop(p, tx);
      if (at >= 0) {
        if (edge.isEmpty()) {
          edge.putAll(p.hops().get(at).attributes());
          String where = p.hops().get(at).location();
          if (where != null) {
            edge.put(BoundaryResolver.CALL_SITE, where);
          }
        }
        flows.add(classifier.steps(p));
        p.hops().subList(at, p.hops().size()).forEach(h -> backendNodes.add(h.to()));
      }
    }
    if (flows.isEmpty()) {
      flows.add(t.flows().get(0).steps());
    }
    return flows;
  }

  /** 고를 거래코드. 주지 않았으면 하나뿐일 때 그것(없으면 null), 여럿이면 거절. */
  private static String code(Transaction t, String code) {
    Set<String> codes = new TreeSet<>();
    t.flows().forEach(f -> codes.addAll(f.codes()));
    if (code != null && !codes.contains(code)) {
      throw new UnsupportedTransactionException(
          t.entry() + ": 거래코드 " + code + " 를 지나는 흐름이 없다(있는 것: " + String.join(", ", codes) + ")");
    }
    if (code == null && codes.size() > 1) {
      throw new UnsupportedTransactionException(
          t.entry() + ": 거래코드가 여럿이다(" + String.join(", ", codes) + ") — 하나를 고른다(--tx <거래코드>)");
    }
    return code != null ? code : codes.stream().findFirst().orElse(null);
  }

  private void collect(List<List<Step>> flows, Map<String, SliceQuery> queries, Set<String> tables)
      throws IOException {
    for (List<Step> f : flows) {
      for (Step s : f) {
        if (s.stage().equals("QUERY") && !queries.containsKey(s.ref())) {
          queries.put(s.ref(), query(s.ref()));
        } else if (s.stage().equals("TABLE")) {
          tables.add(s.ref());
        }
      }
    }
  }

  /**
   * 경로의 백엔드 메서드와 그 메서드가 바로 부르는 메서드가 실행하는 SQL({@code EXECUTES}). 테이블이 없는 문장(시퀀스 채번 FROM DUAL)은 경로가
   * 테이블에서 끝나지 않아 흐름에 안 나온다.
   */
  private List<String> executed(Set<String> nodes) {
    Set<String> methods = new LinkedHashSet<>(nodes);
    for (CodeEdge e : graph.edges()) {
      if (e.kind() == EdgeKind.CALLS && nodes.contains(e.from())) {
        methods.add(e.to());
      }
    }
    Set<String> out = new LinkedHashSet<>();
    for (CodeEdge e : graph.edges()) {
      if (e.kind() == EdgeKind.EXECUTES && methods.contains(e.from())) {
        out.add(e.to());
      }
    }
    return List.copyOf(out);
  }

  /** 경로에서 거래코드 {@code code} 를 지나는 홉 위치. code 가 null 이면 거래코드 홉 아무거나. 없으면 -1. */
  private static int codeHop(FlowPath p, String code) {
    for (int i = 0; i < p.hops().size(); i++) {
      String c = p.hops().get(i).transactionCode();
      if (c != null && (code == null || code.equals(c))) {
        return i;
      }
    }
    return -1;
  }

  /**
   * 거래 입력 키. 백엔드 메서드가 게이트웨이 입력 Map 에서 꺼내는 문자열 키({@code input.get("k")})가 있으면 그것(나온 순서), 없으면 SQL 바인드
   * 변수. 컬럼은 같은 이름 바인드 변수가 비교하는 컬럼, 숫자 여부는 그 키 값을 {@code parseLong} 류로 바꾸는지로 본다.
   */
  List<InputKey> inputs(String serviceFile, String method, List<SliceQuery> queries)
      throws IOException {
    Map<String, String> columns = sqlColumns(queries);
    String source = Files.readString(root.resolve(serviceFile), StandardCharsets.UTF_8);
    String body = methodBody(source, method);
    Matcher m = body == null ? null : MAP_PARAM.matcher(body.substring(0, body.indexOf('{')));
    List<InputKey> out = new ArrayList<>();
    if (m != null && m.find()) {
      out.addAll(mapKeys(body, m.group(1), columns));
      Set<String> seen = new LinkedHashSet<>(out.stream().map(InputKey::name).toList());
      // 입력 Map 을 VO 에 바인딩하면 키는 그 VO 속성이다(D-038) — input.get 키 뒤에 붙인다
      for (InputKey vk : voKeys(serviceFile, source, body, m.group(1), columns)) {
        if (seen.add(vk.name())) {
          out.add(vk);
        }
      }
    }
    if (out.isEmpty()) {
      columns.forEach((k, c) -> out.add(new InputKey(k, c.isEmpty() ? null : c, false)));
    }
    return out;
  }

  /** SQL 바인드 변수 → 비교 컬럼(모르면 빈 문자열). */
  private static Map<String, String> sqlColumns(List<SliceQuery> queries) {
    Map<String, String> columns = new LinkedHashMap<>();
    for (SliceQuery q : queries) {
      for (SqlParam p : q.params()) {
        columns.merge(
            p.name(), p.column() == null ? "" : p.column(), (a, b) -> a.isEmpty() ? b : a);
      }
    }
    return columns;
  }

  /** 입력 Map 에서 {@code map.get("k")} 로 꺼내는 키(나온 순서). */
  private static List<InputKey> mapKeys(String body, String map, Map<String, String> columns) {
    Matcher k =
        Pattern.compile("\\b" + Pattern.quote(map) + "\\s*\\.\\s*get\\s*\\(\\s*\"([^\"]+)\"")
            .matcher(body);
    Set<String> seen = new LinkedHashSet<>();
    while (k.find()) {
      seen.add(k.group(1));
    }
    List<InputKey> out = new ArrayList<>();
    for (String key : seen) {
      String col = columns.getOrDefault(key, "");
      out.add(new InputKey(key, col.isEmpty() ? null : col, numeric(body, key)));
    }
    return out;
  }

  /** VO 바인딩 키(D-038). 바인딩이 없으면 빈 목록. */
  private List<InputKey> voKeys(
      String serviceFile, String source, String body, String mapParam, Map<String, String> columns)
      throws IOException {
    Path javaRoot = javaRoot(serviceFile);
    Optional<VoBinding.Bound> vo =
        javaRoot == null
            ? Optional.empty()
            : VoBinding.find(source, body, mapParam, javaRoot, columns.keySet());
    List<InputKey> out = new ArrayList<>();
    for (VoBinding.Property p : vo.map(VoBinding.Bound::properties).orElse(List.of())) {
      String col = columns.getOrDefault(p.name(), "");
      out.add(new InputKey(p.name(), col.isEmpty() ? null : col, p.numeric(), vo.get().voType()));
    }
    return out;
  }

  /** 백엔드 파일이 든 모듈의 {@code src/main/java}. Maven 배치가 아니면 null. */
  private Path javaRoot(String serviceFile) {
    String f = serviceFile.replace('\\', '/');
    int at = f.indexOf("src/main/java/");
    return at < 0 ? null : root.resolve(f.substring(0, at + "src/main/java".length()));
  }

  private static final Pattern MAP_PARAM =
      Pattern.compile("\\(\\s*(?:final\\s+)?(?:java\\.util\\.)?Map(?:<[^>]*>)?\\s+(\\w+)\\s*\\)");

  private static boolean numeric(String body, String key) {
    for (String st : body.split(";")) {
      if (st.contains("\"" + key + "\"")
          && st.matches(
              "(?s).*\\b(?:Long\\.parseLong|Integer\\.parseInt|Long\\.valueOf|Integer\\.valueOf|new\\s+BigDecimal|Double\\.parseDouble)\\s*\\(.*")) {
        return true;
      }
    }
    return false;
  }

  /** 메서드 선언부터 짝 맞는 닫는 중괄호까지(첫 번째 {@code name(…) {}). 못 찾으면 null. 문자열 안 중괄호는 세지 않는다. */
  static String methodBody(String source, String name) {
    Matcher m =
        Pattern.compile("\\b" + Pattern.quote(name) + "\\s*\\([^)]*\\)[^;{]*\\{").matcher(source);
    if (!m.find()) {
      return null;
    }
    int depth = 0;
    boolean quoted = false;
    for (int i = m.end() - 1; i < source.length(); i++) {
      char c = source.charAt(i);
      if (c == '"' && source.charAt(i - 1) != '\\') {
        quoted = !quoted;
      } else if (!quoted && c == '{') {
        depth++;
      } else if (!quoted && c == '}' && --depth == 0) {
        return source.substring(m.start(), i + 1);
      }
    }
    return null;
  }

  /** 거래코드 뒤 경로가 지나는 노드의 .java 파일 중 원본 모듈 안의 것(백엔드 파일 먼저, 나온 순서). */
  private List<String> sourceFiles(String serviceFile, Set<String> nodes, Path module) {
    Set<String> out = new LinkedHashSet<>();
    out.add(serviceFile);
    for (String id : nodes) {
      CodeNode n = graph.nodes().get(id);
      if (n != null && n.location() != null) {
        String f = file(n.location());
        if (f.endsWith(".java") && root.resolve(f).normalize().startsWith(module)) {
          out.add(f);
        }
      }
    }
    return List.copyOf(out);
  }

  private static Step backend(String entry, List<Step> steps) {
    int at = -1;
    for (int i = 0; i < steps.size(); i++) {
      if (isConnector(steps.get(i).stage())) {
        at = i;
      }
    }
    if (at < 0) {
      throw new UnsupportedTransactionException(
          entry + ": 채널 → 백엔드 경계(거래코드·MCI 연결 단계 {…})가 없다 — 경계 뒤 백엔드만 옮긴다");
    }
    for (Step s : steps.subList(at + 1, steps.size())) {
      if (s.stage().equals("SERVICE") || s.stage().equals("DAO")) {
        return s;
      }
    }
    throw new UnsupportedTransactionException(
        entry + ": 경계 " + steps.get(at).stage() + " 뒤에 SERVICE·DAO 단계가 없다");
  }

  /** 패턴 규칙의 연결(엣지) 단계 — {@code {TX}}·{@code {MCI_TCP}} 처럼 중괄호로 싼 이름. */
  static boolean isConnector(String stage) {
    return stage.startsWith("{") && stage.endsWith("}");
  }

  private SliceQuery query(String id) throws IOException {
    CodeNode n = graph.nodes().get(id);
    if (n == null) {
      throw new UnsupportedTransactionException("그래프에 SQL 노드가 없다: " + id);
    }
    String source = statementSource(n.location());
    String sql = n.attributes().getOrDefault("text.sql", "");
    return new SliceQuery(id, n.location(), source, sql, SqlTexts.params(source));
  }

  /** 매퍼 위치(파일:줄)부터 문장 끝 태그까지. */
  String statementSource(String location) throws IOException {
    Path f = root.resolve(file(location));
    List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
    int from = Math.max(0, line(location) - 1);
    StringBuilder sb = new StringBuilder();
    for (int i = from; i < Math.min(lines.size(), from + MAX_QUERY_LINES); i++) {
      sb.append(lines.get(i)).append('\n');
      if (STATEMENT_END.matcher(lines.get(i)).find()) {
        break;
      }
    }
    return sb.toString();
  }

  private Path module(Path file) {
    return module(root, file);
  }

  /** 파일을 담은 모듈 폴더(빌드 표지가 있는 가장 가까운 상위, 분석 루트 안). */
  static Path module(Path root, Path file) {
    for (Path d = file.getParent(); d != null && d.startsWith(root); d = d.getParent()) {
      for (String m : BUILD_MARKERS) {
        if (Files.isRegularFile(d.resolve(m))) {
          return d;
        }
      }
    }
    throw new UnsupportedTransactionException("빌드 표지(pom.xml 등)가 있는 모듈 폴더를 못 찾았다: " + file);
  }

  private Path schema(Set<String> tables) {
    for (String t : tables) {
      CodeNode n = graph.nodes().get(t);
      if (n != null && n.location() != null && file(n.location()).endsWith(".sql")) {
        return root.resolve(file(n.location()));
      }
    }
    throw new UnsupportedTransactionException("테이블 선언 스크립트(.sql)를 못 찾았다: " + tables);
  }

  static String file(String location) {
    return LINE.matcher(location).replaceFirst("");
  }

  static int line(String location) {
    int i = location.lastIndexOf(':');
    return i < 0 ? 1 : Integer.parseInt(location.substring(i + 1));
  }
}
