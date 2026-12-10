package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * API 진입점({@code api:…}, D-093)에서 현대화 묶음을 만든다(D-095). 진입점 → ROUTES_TO 핸들러 → CALLS(모듈 안, 깊이 {@value
 * #DEPTH}) → EXECUTES SQL → READS·WRITES 테이블. 핸들러 매개변수는 원문 시그니처에서
 * 읽는다({@code @PathVariable}·{@code @RequestParam}· {@code @RequestBody}). JSON 이 아닌
 * 응답(ModelAndView·뷰 이름·파일 내려받기)은 이번 판이 다루지 않는다.
 */
final class ApiSliceBuilder {

  static final int DEPTH = 6;
  private static final Pattern LINE = Pattern.compile(":\\d+$");
  private static final Pattern STATEMENT_END =
      Pattern.compile("</(select|insert|update|delete|sql)>", Pattern.CASE_INSENSITIVE);
  private static final Pattern TEST_IDENT =
      Pattern.compile("test\\s*=\\s*[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);
  private static final Pattern IDENT = Pattern.compile("\\b([a-z][A-Za-z0-9_]*)\\b");
  private static final Set<String> OGNL_WORDS =
      Set.of("null", "and", "or", "not", "eq", "neq", "lt", "gt", "true", "false", "empty", "size");
  private static final Pattern DOLLAR = Pattern.compile("\\$\\{\\s*([A-Za-z_][\\w.]*)");
  private static final Pattern GET_KEY = Pattern.compile("\\.get\\(\\s*\"([A-Za-z_]\\w*)\"\\s*\\)");
  private static final Pattern FIELD =
      Pattern.compile(
          "(?m)^\\s*private\\s+(?!static)(?:final\\s+)?[\\w.<>, ?\\[\\]]+\\s+(\\w+)\\s*(?:=[^;]*)?;");
  private static final Set<String> NOT_JSON =
      Set.of("ModelAndView", "View", "void", "ResponseEntity<byte[]>", "ResponseEntity<Resource>");

  private final CodeGraph graph;
  private final Path root;

  ApiSliceBuilder(CodeGraph graph, Path sourceRoot) {
    this.graph = graph;
    this.root = sourceRoot.toAbsolutePath().normalize();
  }

  /** 분석한 시스템의 API 진입점 id(그래프 순서). */
  List<String> entries() {
    List<String> out = new ArrayList<>();
    for (CodeNode n : graph.nodes().values()) {
      if (n.kind() == NodeKind.ENTRYPOINT && "api".equals(n.attributes().get("entry.type"))) {
        out.add(n.id());
      }
    }
    return out;
  }

  ApiSlice build(String entry, String pattern) throws IOException {
    CodeNode e = graph.nodes().get(entry);
    if (e == null || !"api".equals(e.attributes().get("entry.type"))) {
      throw new UnsupportedTransactionException(
          entry + ": API 진입점(api:…)이 아니다 — 화면 없는 REST 백엔드의 핸들러만 이 경로로 옮긴다(D-093)");
    }
    String handler = handlerOf(entry);
    CodeNode h = graph.nodes().get(handler);
    String cls = handler.substring("java:".length(), handler.indexOf('#'));
    String method = handler.substring(handler.indexOf('#') + 1).replaceAll("\\(.*$", "");
    String handlerFile = file(h.location());
    Path module = SliceBuilder.module(root, root.resolve(handlerFile));
    String source = Files.readString(root.resolve(handlerFile), StandardCharsets.UTF_8);
    String decl = declaration(source, method, line(h.location()));
    String returns = returnType(decl, method);
    if (NOT_JSON.contains(returns) || returns.startsWith("ModelAndView")) {
      throw new UnsupportedTransactionException(
          entry + ": JSON 응답이 아니다(반환 " + returns + ") — 뷰·파일 내려받기 핸들러는 이번 판이 옮기지 않는다");
    }
    Set<String> reached = reach(handler, module);
    Map<String, SliceQuery> queries = queries(reached);
    if (queries.isEmpty()) {
      throw new UnsupportedTransactionException(
          entry + ": 핸들러에서 닿는 SQL 이 없다 — DB 없이 도는 API 는 이번 판이 옮기지 않는다");
    }
    List<ApiSlice.Param> params = params(decl, method);
    String verb = verb(e.attributes().getOrDefault("http.verbs", ""), params);
    String path =
        e.attributes().getOrDefault("web.path", entry.substring(4).replaceAll("#.*$", ""));
    List<String> sources = sourceFiles(handlerFile, reached, module);
    List<String> keys = bodyKeys(params, source, method, queries.values(), module);
    return new ApiSlice(
        entry,
        e.name(),
        pattern == null ? "" : pattern,
        verb,
        path,
        cls,
        method,
        handlerFile,
        params,
        keys,
        List.copyOf(queries.values()),
        tables(queries),
        module,
        sources);
  }

  /** 진입점이 ROUTES_TO 로 가리키는 Java 핸들러 메서드 id. */
  private String handlerOf(String entry) {
    String handler =
        graph.edges().stream()
            .filter(x -> x.kind() == EdgeKind.ROUTES_TO && x.from().equals(entry))
            .map(CodeEdge::to)
            .findFirst()
            .orElseThrow(() -> new UnsupportedTransactionException(entry + ": 핸들러가 없다"));
    CodeNode h = graph.nodes().get(handler);
    if (h == null
        || h.location() == null
        || !handler.startsWith("java:")
        || !handler.contains("#")) {
      throw new UnsupportedTransactionException(entry + ": 핸들러가 Java 메서드가 아니다(" + handler + ")");
    }
    return handler;
  }

  /** 닿는 메서드가 EXECUTES 로 실행하는 SQL(매퍼 원문 포함). */
  private Map<String, SliceQuery> queries(Set<String> reached) throws IOException {
    Map<String, SliceQuery> queries = new LinkedHashMap<>();
    for (CodeEdge x : graph.edges()) {
      if (x.kind() == EdgeKind.EXECUTES
          && reached.contains(x.from())
          && !queries.containsKey(x.to())) {
        CodeNode q = graph.nodes().get(x.to());
        if (q != null && q.location() != null) {
          String src = statementSource(q.location());
          queries.put(
              x.to(),
              new SliceQuery(
                  x.to(),
                  q.location(),
                  src,
                  q.attributes().getOrDefault("text.sql", ""),
                  SqlTexts.params(src)));
        }
      }
    }
    return queries;
  }

  /** SQL 이 READS·WRITES 로 닿는 테이블(대문자). */
  private List<String> tables(Map<String, SliceQuery> queries) {
    Set<String> tables = new LinkedHashSet<>();
    for (CodeEdge x : graph.edges()) {
      if ((x.kind() == EdgeKind.READS || x.kind() == EdgeKind.WRITES)
          && queries.containsKey(x.from())) {
        tables.add(x.to().substring(x.to().indexOf(':') + 1).toUpperCase(Locale.ROOT));
      }
    }
    return List.copyOf(tables);
  }

  /** 핸들러에서 CALLS 로 닿는 메서드(모듈 안 원문이 있는 것만 더 따라간다). */
  private Set<String> reach(String handler, Path module) {
    Set<String> seen = new LinkedHashSet<>(List.of(handler));
    Set<String> frontier = Set.of(handler);
    for (int d = 0; d < DEPTH && !frontier.isEmpty(); d++) {
      Set<String> next = new LinkedHashSet<>();
      for (CodeEdge x : graph.edges()) {
        if (x.kind() == EdgeKind.CALLS && frontier.contains(x.from()) && seen.add(x.to())) {
          CodeNode n = graph.nodes().get(x.to());
          if (n != null
              && n.location() != null
              && root.resolve(file(n.location())).normalize().startsWith(module)) {
            next.add(x.to());
          }
        }
      }
      frontier = next;
    }
    return seen;
  }

  private List<String> sourceFiles(String handlerFile, Set<String> nodes, Path module) {
    Set<String> out = new LinkedHashSet<>(List.of(handlerFile));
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

  /** 메서드 선언(앞의 어노테이션부터 여는 중괄호까지). 줄 번호 근처의 같은 이름을 고른다. */
  static String declaration(String source, String method, int line) {
    int best = nearest(source, method, line);
    int start = best;
    // 앞쪽 어노테이션·수식어: 직전 문장 끝(; } {) 다음부터
    for (int i = best - 1; i >= 0; i--) {
      char c = source.charAt(i);
      if (c == ';' || c == '}' || c == '{') {
        start = i + 1;
        break;
      }
    }
    int end = source.indexOf('{', best);
    return source.substring(start, end).strip();
  }

  /** 줄 번호에 가장 가까운 메서드 선언(본문이 있는 것) 위치. */
  private static int nearest(String source, String method, int line) {
    Matcher m = Pattern.compile("\\b" + Pattern.quote(method) + "\\s*\\(").matcher(source);
    int best = -1;
    int bestGap = Integer.MAX_VALUE;
    while (m.find()) {
      int ln = (int) source.substring(0, m.start()).chars().filter(c -> c == '\n').count() + 1;
      int open = source.indexOf('{', m.end());
      int semi = source.indexOf(';', m.end());
      if (open < 0 || (semi >= 0 && semi < open)) {
        continue;
      }
      int gap = Math.abs(ln - line);
      if (gap < bestGap) {
        best = m.start();
        bestGap = gap;
      }
    }
    if (best < 0) {
      throw new UnsupportedTransactionException("핸들러 선언을 원문에서 못 찾았다: " + method);
    }
    return best;
  }

  static String returnType(String decl, String method) {
    Matcher at = Pattern.compile("\\b" + Pattern.quote(method) + "\\s*\\(").matcher(decl);
    String head = at.find() ? decl.substring(0, at.start()) : decl;
    head = head.replaceAll("@\\w+(\\.\\w+)*(\\((?:[^()]|\\([^()]*\\))*\\))?", " ").strip();
    head =
        head.replaceAll("\\b(public|protected|private|static|final|synchronized)\\b", "").strip();
    return head.replaceAll("\\s+", " ").replace("< ", "<").replace(" >", ">");
  }

  /** 선언의 매개변수 목록에서 HTTP 값 매개변수. */
  static List<ApiSlice.Param> params(String decl, String method) {
    String inside = paramList(decl, method);
    List<ApiSlice.Param> out = new ArrayList<>();
    if (inside == null) {
      return out;
    }
    for (String p : splitTop(inside)) {
      ApiSlice.Param one = param(p.strip());
      if (one != null) {
        out.add(one);
      }
    }
    return out;
  }

  /** 메서드 이름 뒤 괄호 안(어노테이션 인자 괄호는 건너뛴다). 없으면 null. */
  private static String paramList(String decl, String method) {
    int open = -1;
    Matcher name = Pattern.compile("\\b" + Pattern.quote(method) + "\\s*\\(").matcher(decl);
    while (open < 0 && name.find()) {
      if (!precededByAt(decl, name.start()) && decl.charAt(Math.max(0, name.start() - 1)) != '"') {
        open = name.end() - 1;
      }
    }
    if (open < 0) {
      return null;
    }
    int depth = 0;
    for (int i = open; i < decl.length(); i++) {
      char c = decl.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')' && --depth == 0) {
        return decl.substring(open + 1, i);
      }
    }
    return decl.substring(open + 1);
  }

  /** 매개변수 하나. 서블릿 객체·Model 처럼 HTTP 값이 아니면 null. */
  private static ApiSlice.Param param(String t) {
    String bare =
        t.replaceAll("@\\w+(\\.\\w+)*(\\((?:[^()]|\\([^()]*\\))*\\))?", " ")
            .replace("final ", " ")
            .strip();
    int sp = bare.lastIndexOf(' ');
    if (sp < 0) {
      return null;
    }
    String type = bare.substring(0, sp).strip().replaceAll("\\s+", " ");
    String var = bare.substring(sp + 1).strip();
    ApiSlice.Kind kind = kind(t);
    boolean annotated = kind != null;
    if (kind == null && type.matches("(?:String|Integer|int|Long|long|Boolean|boolean)")) {
      // 어노테이션 없는 단순 값은 쿼리(폼) 값으로 묶인다
      kind = ApiSlice.Kind.QUERY;
    }
    if (kind == null) {
      return null;
    }
    String named = annotationName(t, kind);
    boolean required =
        annotated && !t.matches("(?s).*required\\s*=\\s*false.*") && !t.contains("defaultValue");
    return new ApiSlice.Param(kind, named == null ? var : named, type, required);
  }

  private static ApiSlice.Kind kind(String t) {
    if (t.contains("@PathVariable")) {
      return ApiSlice.Kind.PATH;
    }
    if (t.contains("@RequestBody")) {
      return ApiSlice.Kind.BODY;
    }
    return t.contains("@RequestParam") ? ApiSlice.Kind.QUERY : null;
  }

  private static boolean precededByAt(String s, int at) {
    int i = at - 1;
    while (i >= 0
        && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '.' || s.charAt(i) == '_')) {
      i--;
    }
    return i >= 0 && s.charAt(i) == '@';
  }

  private static String annotationName(String p, ApiSlice.Kind kind) {
    String ann =
        kind == ApiSlice.Kind.PATH
            ? "PathVariable"
            : kind == ApiSlice.Kind.QUERY ? "RequestParam" : null;
    if (ann == null) {
      return null;
    }
    Matcher m =
        Pattern.compile("@" + ann + "\\s*\\(\\s*(?:(?:value|name)\\s*=\\s*)?\"([^\"]+)\"")
            .matcher(p);
    return m.find() ? m.group(1) : null;
  }

  static List<String> splitTop(String s) {
    List<String> out = new ArrayList<>();
    int depth = 0;
    StringBuilder cur = new StringBuilder();
    for (char c : s.toCharArray()) {
      if (c == '<' || c == '(') {
        depth++;
      } else if (c == '>' || c == ')') {
        depth--;
      }
      if (c == ',' && depth == 0) {
        out.add(cur.toString());
        cur.setLength(0);
      } else {
        cur.append(c);
      }
    }
    out.add(cur.toString());
    return out;
  }

  /** 검증에 쓸 HTTP 메서드: 선언된 것 중 첫째, 없으면(@RequestMapping 만) 본문이 있으면 POST, 아니면 GET. */
  static String verb(String verbs, List<ApiSlice.Param> params) {
    for (String v : verbs.split(",")) {
      String t = v.strip().toUpperCase(Locale.ROOT);
      if (t.matches("GET|POST|PUT|DELETE|PATCH")) {
        return t;
      }
    }
    return params.stream().anyMatch(p -> p.kind() == ApiSlice.Kind.BODY) ? "POST" : "GET";
  }

  /**
   * 본문이 Map·DTO 일 때 쓰는 키: 매퍼의 바인드 변수({@code #{x}}·{@code ${x}})·조건 식({@code test="x != null"})의 이름,
   * 핸들러 본문의 {@code 매개변수.get("x")}, DTO 면 그 필드.
   */
  private List<String> bodyKeys(
      List<ApiSlice.Param> params,
      String source,
      String method,
      java.util.Collection<SliceQuery> queries,
      Path module)
      throws IOException {
    Set<String> out = new LinkedHashSet<>();
    ApiSlice.Param body =
        params.stream().filter(p -> p.kind() == ApiSlice.Kind.BODY).findFirst().orElse(null);
    if (body == null) {
      return List.of();
    }
    String t = body.type().replaceAll("<.*$", "");
    boolean map = t.endsWith("Map");
    if (!map) {
      out.addAll(dtoFields(t, module));
    }
    String m = SliceBuilder.methodBody(source, method);
    if (m != null) {
      Matcher g = GET_KEY.matcher(m);
      while (g.find()) {
        out.add(g.group(1));
      }
    }
    sqlKeys(queries, out);
    if (!map && !out.isEmpty()) {
      // DTO 면 필드에 있는 키만(바인드 변수 중 DTO 에 없는 것은 다른 매개변수 값이다)
      List<String> fields = dtoFields(t, module);
      if (!fields.isEmpty()) {
        out.retainAll(Set.copyOf(fields));
      }
    }
    out.removeIf(k -> k.contains("."));
    return List.copyOf(out);
  }

  /** 매퍼 원문의 바인드 변수·{@code ${x}}·조건 식 이름. */
  private static void sqlKeys(java.util.Collection<SliceQuery> queries, Set<String> out) {
    for (SliceQuery q : queries) {
      q.params().forEach(p -> out.add(p.name()));
      Matcher d = DOLLAR.matcher(q.source());
      while (d.find()) {
        out.add(d.group(1));
      }
      Matcher test = TEST_IDENT.matcher(q.source());
      while (test.find()) {
        Matcher id = IDENT.matcher(test.group(1).replaceAll("'[^']*'|\"[^\"]*\"", " "));
        while (id.find()) {
          if (!OGNL_WORDS.contains(id.group(1))) {
            out.add(id.group(1));
          }
        }
      }
    }
  }

  private List<String> dtoFields(String simpleType, Path module) throws IOException {
    String simple = simpleType.substring(simpleType.lastIndexOf('.') + 1);
    try (Stream<Path> s = Files.walk(module)) {
      for (Path f : s.filter(p -> p.getFileName().toString().equals(simple + ".java")).toList()) {
        List<String> out = new ArrayList<>();
        Matcher m = FIELD.matcher(Files.readString(f, StandardCharsets.UTF_8));
        while (m.find()) {
          out.add(m.group(1));
        }
        return out;
      }
    }
    return List.of();
  }

  private String statementSource(String location) throws IOException {
    Path f = root.resolve(file(location));
    List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
    int from = Math.max(0, line(location) - 1);
    StringBuilder sb = new StringBuilder();
    for (int i = from; i < Math.min(lines.size(), from + 200); i++) {
      sb.append(lines.get(i)).append('\n');
      if (STATEMENT_END.matcher(lines.get(i)).find()) {
        break;
      }
    }
    return sb.toString();
  }

  static String file(String location) {
    return LINE.matcher(location).replaceFirst("");
  }

  static int line(String location) {
    Matcher m = Pattern.compile(":(\\d+)$").matcher(location);
    return m.find() ? Integer.parseInt(m.group(1)) : 1;
  }
}
