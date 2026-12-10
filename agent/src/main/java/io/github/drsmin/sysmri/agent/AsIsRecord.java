package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * AS-IS 거래 기록(D-096, {@code sysmri asis-record}): 원본을 그대로 빌드·실행해(LLM 없이) 얻은 특성 케이스 결과. TO-BE 검증
 * 테스트(JUnit 생성·리플레이)의 기대값 원본이다 — 사람이 고치지 않는다. 폴더 하나 = 거래 하나: {@code record.json}(케이스·기대값·스키마+시드·비교
 * 테이블)과 처음 한 번 쓰는 매핑 초안 {@code mapping.properties}.
 *
 * @param tx 거래코드
 * @param name 거래 이름
 * @param legacy 원본 서비스 {@code 클래스#메서드}
 * @param entry 진입점 id(화면)
 * @param setup 스키마 + 시드 문장(원본 실행과 같은 것)
 * @param tables 거래 뒤 차이를 본 테이블(쓰기 거래만)
 * @param cases 케이스(하네스 오류 케이스는 뺐다)
 * @param http REST API 기록이면 AS-IS {@code 메서드 /경로/{변수}}(D-097), 거래코드 기록이면 빈 문자열. REST 기록의 케이스 입력은 경로
 *     변수·쿼리·JSON 본문 최상위 필드를 한 맵으로 편 것, 기대값은 HTTP 응답 그대로({@code status}·{@code body}·{@code db})
 * @param params REST API 의 정적 분석 매개변수({@code name}·{@code in}=path|query|body·{@code type}·{@code
 *     required}) — 스웨거 없는 AS-IS 명세의 뼈대
 */
public record AsIsRecord(
    String tx,
    String name,
    String legacy,
    String entry,
    List<String> setup,
    List<String> tables,
    List<Case> cases,
    String http,
    List<Map<String, Object>> params) {

  public static final String FORMAT = "sysmri-asis/1";
  public static final String RECORD_FILE = "record.json";
  public static final String MAPPING_FILE = "mapping.properties";

  /** 케이스 하나: 입력(AS-IS 키)과 원본이 실제로 낸 결과(정규화한 값). */
  public record Case(
      String id, String label, Map<String, Object> input, Map<String, Object> expected) {}

  public AsIsRecord {
    setup = List.copyOf(setup);
    tables = List.copyOf(tables);
    cases = List.copyOf(cases);
    http = http == null ? "" : http;
    params = params == null ? List.of() : List.copyOf(params);
  }

  /** REST API 기록인가(D-097). */
  public boolean api() {
    return !http.isEmpty();
  }

  /** 사람이 읽는 거래 이름표: 거래코드, REST 면 {@code 메서드 /경로}. */
  public String label() {
    return api() ? http : tx;
  }

  static AsIsRecord of(
      TransactionSlice s,
      List<String> setup,
      List<String> tables,
      List<CharacterizationCase> cases,
      Map<String, Object> golden) {
    List<Case> out = new ArrayList<>();
    for (CharacterizationCase c : cases) {
      if (!(golden.get(c.id()) instanceof Map<?, ?> m)
          || "HARNESS_ERROR".equals(m.get("errCode"))) {
        continue;
      }
      Map<String, Object> kept = new LinkedHashMap<>();
      m.forEach((k, v) -> kept.put(String.valueOf(k), v));
      // MCI 응답 전문은 채널 하네스가 있어야 비교된다(D-030·031) — TO-BE 는 거래 결과로 본다
      kept.remove("mci");
      out.add(new Case(c.id(), c.label(), new LinkedHashMap<>(c.input()), kept));
    }
    return new AsIsRecord(
        s.txCode(),
        s.name(),
        s.serviceClass() + "#" + s.serviceMethod(),
        s.entry(),
        setup,
        tables,
        out,
        "",
        List.of());
  }

  /**
   * REST API 기록(D-097): 케이스 입력을 경로 변수·쿼리·본문 최상위 필드 한 맵으로 펴고(TO-BE 매핑이 이름을 바꿀 단위), 기대값은 원본 HTTP 응답
   * 그대로 둔다. 거래 키는 API 묶음 이름({@link ApiSlice#slug}).
   */
  static AsIsRecord ofApi(ApiSlice s, ApiRun run) {
    String template = s.path().replaceAll("\\{([^}:]+):[^}]*}", "{$1}");
    List<Case> out = new ArrayList<>();
    for (CharacterizationCase c : run.cases()) {
      if (!(run.golden().get(c.id()) instanceof Map<?, ?> m)
          || "HARNESS_ERROR".equals(m.get("errCode"))) {
        continue;
      }
      Map<String, Object> kept = new LinkedHashMap<>();
      m.forEach((k, v) -> kept.put(String.valueOf(k), v));
      out.add(new Case(c.id(), c.label(), flat(template, c.input()), kept));
    }
    List<Map<String, Object>> params = new ArrayList<>();
    for (ApiSlice.Param p : s.params()) {
      if (p.kind() == ApiSlice.Kind.BODY) {
        for (String k : s.bodyKeys()) {
          params.add(param(k, "body", "", false));
        }
      } else {
        params.add(
            param(
                p.name(),
                p.kind() == ApiSlice.Kind.PATH ? "path" : "query",
                p.type(),
                p.required()));
      }
    }
    String http = s.verb() + " " + template;
    String cls = s.handlerClass().substring(s.handlerClass().lastIndexOf('.') + 1);
    return new AsIsRecord(
        s.slug(),
        s.name().endsWith(" " + s.path()) || s.name().endsWith(" " + template)
            ? cls + "#" + s.handlerMethod()
            : s.name(),
        s.handlerClass() + "#" + s.handlerMethod(),
        s.entry(),
        run.setup(),
        run.state(),
        out,
        http,
        params);
  }

  private static Map<String, Object> param(String name, String in, String type, boolean required) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", name);
    m.put("in", in);
    if (!type.isEmpty()) {
      m.put("type", type);
    }
    m.put("required", required);
    return m;
  }

  /** HTTP 요청 케이스({@code method}·{@code path}·{@code query}·{@code body}) → AS-IS 입력 한 맵. */
  static Map<String, Object> flat(String template, Map<String, ?> request) {
    Map<String, Object> out = new LinkedHashMap<>();
    String path = String.valueOf(request.get("path"));
    java.util.regex.Matcher names =
        java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(template);
    List<String> vars = new ArrayList<>();
    StringBuilder rx = new StringBuilder();
    int last = 0;
    while (names.find()) {
      rx.append(java.util.regex.Pattern.quote(template.substring(last, names.start())))
          .append("([^/]*)");
      vars.add(names.group(1));
      last = names.end();
    }
    rx.append(java.util.regex.Pattern.quote(template.substring(last)));
    java.util.regex.Matcher pm = java.util.regex.Pattern.compile(rx.toString()).matcher(path);
    if (!vars.isEmpty() && pm.matches()) {
      for (int i = 0; i < vars.size(); i++) {
        out.put(vars.get(i), java.net.URLDecoder.decode(pm.group(i + 1), StandardCharsets.UTF_8));
      }
    }
    for (String part : List.of("query", "body")) {
      Object v = request.get(part);
      if (v instanceof String text && !text.isBlank()) {
        v = JsonText.parse(text);
      }
      if (v instanceof Map<?, ?> m) {
        m.forEach((k, x) -> out.put(String.valueOf(k), x));
      } else if (v != null) {
        out.put(part, v);
      }
    }
    return out;
  }

  /** 폴더 이름·테스트 이름에 쓰는 소문자 키({@code TR0201} → {@code tr0201}). */
  public String key() {
    if (api() && !tx.isEmpty()) {
      return tx;
    }
    String k =
        (tx.isEmpty() ? legacy.substring(legacy.indexOf('#') + 1) : tx)
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]", "");
    return k.isEmpty() ? "tx" : k;
  }

  /**
   * 비교 모양으로 본 기대값(케이스 순서). 거래코드 기록은 그대로, REST 기록은 본문에서 추정한 오류 코드·data 자리로 줄인 것({@link ApiShape}).
   */
  public List<Map<String, Object>> views() {
    if (!api()) {
      return cases.stream().map(Case::expected).toList();
    }
    ToBeMapping m = ToBeMapping.of(ApiShape.guess(this).keys(http));
    return cases.stream().map(c -> m.asis(c.expected())).toList();
  }

  /** 원본 성공 코드(성공 케이스의 errCode, 없으면 0000). */
  public String successCode() {
    if (api()) {
      String ok = ApiShape.guess(this).success();
      return ok.isEmpty() ? "0000" : ok;
    }
    return views().stream()
        .filter(e -> e.containsKey("data"))
        .map(e -> String.valueOf(e.get("errCode")))
        .findFirst()
        .orElse("0000");
  }

  public Set<String> inputKeys() {
    Set<String> out = new java.util.LinkedHashSet<>();
    cases.forEach(c -> out.addAll(c.input().keySet()));
    return out;
  }

  /** 원본 응답 data 의 필드 이름(목록이면 원소의 필드, 한 단계). */
  public Set<String> outputFields() {
    Set<String> out = new TreeSet<>();
    for (Map<String, Object> e : views()) {
      Object d = e.containsKey("data") || !api() ? e.get("data") : e.get("body");
      List<?> rows = d instanceof List<?> l ? l : d == null ? List.of() : List.of(d);
      for (Object r : rows) {
        if (r instanceof Map<?, ?> m) {
          m.keySet().forEach(k -> out.add(String.valueOf(k)));
        }
      }
    }
    return out;
  }

  /** 원본이 낸 업무 오류 코드(성공·SYSTEM_ERROR 제외) → 첫 메시지. */
  public Map<String, String> errorCodes() {
    Map<String, String> out = new java.util.TreeMap<>();
    String ok = successCode();
    for (Map<String, Object> e : views()) {
      if (!e.containsKey("errCode")) {
        continue;
      }
      String code = String.valueOf(e.get("errCode"));
      if (!code.equals(ok) && !code.equals(ToBeMapping.SYSTEM_ERROR)) {
        out.putIfAbsent(code, String.valueOf(e.getOrDefault("errMsg", "")));
      }
    }
    return out;
  }

  /** 원본이 부른 외부 연동 {@code 포트.메서드}. */
  public Set<String> ports() {
    Set<String> out = new TreeSet<>();
    for (Case c : cases) {
      if (c.expected().get("ext") instanceof List<?> l) {
        for (Object x : l) {
          if (x instanceof Map<?, ?> m) {
            out.add(String.valueOf(m.get("call")));
          }
        }
      }
    }
    return out;
  }

  /** 기록을 쓴다. 매핑 파일은 없을 때만 초안으로(사람이 채운 것을 덮지 않는다). */
  public void write(Path dir) throws IOException {
    Files.createDirectories(dir);
    Files.writeString(dir.resolve(RECORD_FILE), json(), StandardCharsets.UTF_8);
    Path m = dir.resolve(MAPPING_FILE);
    if (!Files.exists(m)) {
      Files.writeString(m, ToBeMappingDraft.of(this), StandardCharsets.UTF_8);
    }
  }

  private String json() {
    StringBuilder sb = new StringBuilder("{\n");
    sb.append("  \"format\": ").append(AgentJson.write(FORMAT)).append(",\n");
    sb.append("  \"tx\": ").append(AgentJson.write(tx)).append(",\n");
    sb.append("  \"name\": ").append(AgentJson.write(name)).append(",\n");
    sb.append("  \"legacy\": ").append(AgentJson.write(legacy)).append(",\n");
    sb.append("  \"entry\": ").append(AgentJson.write(entry)).append(",\n");
    sb.append("  \"tables\": ").append(AgentJson.write(tables)).append(",\n");
    if (api()) {
      sb.append("  \"http\": ").append(AgentJson.write(http)).append(",\n");
      sb.append("  \"params\": ").append(AgentJson.write(params)).append(",\n");
    }
    sb.append("  \"setup\": [\n");
    for (int i = 0; i < setup.size(); i++) {
      sb.append("    ")
          .append(AgentJson.write(setup.get(i)))
          .append(i + 1 < setup.size() ? ",\n" : "\n");
    }
    sb.append("  ],\n  \"cases\": [\n");
    for (int i = 0; i < cases.size(); i++) {
      Case c = cases.get(i);
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", c.id());
      row.put("label", c.label());
      row.put("input", c.input());
      row.put("expected", c.expected());
      sb.append("    ").append(AgentJson.write(row)).append(i + 1 < cases.size() ? ",\n" : "\n");
    }
    return sb.append("  ]\n}\n").toString();
  }

  /** 기록 폴더(또는 record.json)를 읽는다. */
  @SuppressWarnings("unchecked")
  public static AsIsRecord read(Path dirOrFile) throws IOException {
    Path f = Files.isDirectory(dirOrFile) ? dirOrFile.resolve(RECORD_FILE) : dirOrFile;
    if (!Files.isRegularFile(f)) {
      throw new IOException("AS-IS 기록이 없다: " + f);
    }
    Object v = JsonText.parse(Files.readString(f, StandardCharsets.UTF_8));
    if (!(v instanceof Map<?, ?> m) || !FORMAT.equals(m.get("format"))) {
      throw new IOException("AS-IS 기록 형식(" + FORMAT + ")이 아니다: " + f);
    }
    List<Case> cases = new ArrayList<>();
    for (Object o : (List<Object>) m.get("cases")) {
      Map<String, Object> c = (Map<String, Object>) o;
      cases.add(
          new Case(
              String.valueOf(c.get("id")),
              String.valueOf(c.get("label")),
              (Map<String, Object>) c.get("input"),
              (Map<String, Object>) c.get("expected")));
    }
    return new AsIsRecord(
        String.valueOf(m.get("tx")),
        String.valueOf(m.get("name")),
        String.valueOf(m.get("legacy")),
        String.valueOf(m.get("entry")),
        ((List<Object>) m.get("setup")).stream().map(String::valueOf).toList(),
        ((List<Object>) m.get("tables")).stream().map(String::valueOf).toList(),
        cases,
        m.get("http") == null ? "" : String.valueOf(m.get("http")),
        m.get("params") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of());
  }
}
