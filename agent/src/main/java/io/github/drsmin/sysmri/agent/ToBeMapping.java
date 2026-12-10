package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.Reader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * AS-IS 거래 ↔ 사람이 짠 TO-BE 진입점 매핑(D-096). 매핑 파일({@code mapping.properties}, UTF-8) 한 장을 JUnit 생성(방식
 * 1)과 실행 중인 서버 리플레이(방식 2)가 똑같이 따른다 — 같은 규칙으로 요청을 만들고 응답을 AS-IS 모양으로 되돌린다. 그래서 이 클래스는 JDK 만 쓰고, 생성한
 * TO-BE 테스트에도 원문 그대로(패키지만 바꿔) 실린다.
 *
 * <p>비교는 AS-IS 말로 한다: TO-BE 결과를 매핑으로 AS-IS 이름·값·오류 코드로 되돌려, 원본이 실제로 낸 응답(기록 그대로)과 맞춘다. 키:
 *
 * <ul>
 *   <li>{@code tobe.app} — Spring Boot 애플리케이션 클래스(JUnit 이 띄운다)
 *   <li>{@code tobe.call = FQCN#메서드} — 빈 메서드를 바로 부른다(JUnit). {@code tobe.call.args} 는 단순 타입 매개변수의
 *       TO-BE 입력 이름(순서대로, 매개변수 이름이 컴파일에 안 남았을 때)
 *   <li>{@code tobe.http = 메서드 /경로/{변수}} — 컨트롤러(MockMvc JUnit·리플레이). {@code tobe.http.body =
 *       json|form|query} (기본: GET·DELETE 는 query, 나머지는 json)
 *   <li>{@code in.<AS-IS 키> = <TO-BE 이름>} (값 {@code -} 면 보내지 않는다), {@code out.<AS-IS 필드> = <TO-BE
 *       필드>}
 *   <li>{@code out.data}·{@code out.error}·{@code out.message} — HTTP 응답 본문에서 data·오류 코드·메시지 자리(점
 *       경로, 비면 본문 전체)
 *   <li>{@code err.<AS-IS 코드> = <TO-BE 코드>} (쉼표로 여럿), {@code asis.success} — 원본 성공 코드
 *   <li>{@code value.<AS-IS 필드>.<AS-IS 값> = <TO-BE 값>}, {@code date.<AS-IS 필드> = yyyyMMdd} — TO-BE
 *       가 ISO 날짜로 바꾼 필드
 *   <li>{@code ext.<AS-IS 포트.메서드> = <TO-BE 인터페이스 FQCN>#<메서드>} — 비면 외부 연동은 비교하지 않는다
 *   <li>{@code db.tables} — 거래 뒤 차이를 볼 테이블(쉼표), {@code ignore} — 비교에서 뺄 경로(쉼표, {@code
 *       data[].x}·{@code db.TB_X}·{@code errMsg})
 * </ul>
 *
 * <p>REST API 기록(D-097, {@code asis.http = 메서드 /경로})은 기대값이 HTTP 응답 그대로({@code status}·{@code
 * body}·{@code db})다. {@code tobe.http} 를 비우면 TO-BE 도 같은 경로로 본다. 비교 모양은 둘 중 하나:
 *
 * <ul>
 *   <li>{@code asis.error} 를 비우면 <b>본문 전체</b> — {@code status}·{@code body} 를 그대로(TO-BE 본문은 {@code
 *       out.} 이름 대응만 거친다). 봉투(응답 공통 틀)를 그대로 옮긴 TO-BE 용
 *   <li>{@code asis.error}·{@code asis.message}·{@code asis.data} — AS-IS 본문에서 오류 코드·메시지·data 자리(점
 *       경로). 주면 AS-IS 응답을 {@code errCode}·{@code errMsg}·{@code data} 로 줄여 TO-BE 의 {@code
 *       out.error}·{@code out.message}·{@code out.data} 와 맞춘다 — 봉투·HTTP 상태를 바꾼 TO-BE 용. 5xx 는 양쪽 다
 *       {@link #SYSTEM_ERROR}
 * </ul>
 *
 * 값이 {@code TODO} 로 시작하면 아직 안 채운 것으로 본다.
 */
public final class ToBeMapping {

  /** 원본이 업무 오류 코드 없이 실패한 결과(게이트웨이가 종류·메시지를 묻지 않는 오류). */
  public static final String SYSTEM_ERROR = "SYSTEM_ERROR";

  private final Properties p;
  private final Map<String, String> in = new LinkedHashMap<>();

  /** TO-BE 필드 → AS-IS 필드. */
  private final Map<String, String> outBack = new LinkedHashMap<>();

  /** TO-BE 코드 → AS-IS 코드. */
  private final Map<String, String> errBack = new LinkedHashMap<>();

  /** AS-IS 필드 → (AS-IS 값 → TO-BE 값). */
  private final Map<String, Map<String, String>> values = new TreeMap<>();

  /** AS-IS 필드 → AS-IS 날짜 형식. */
  private final Map<String, String> dates = new TreeMap<>();

  /** TO-BE {@code 인터페이스 단순 이름#메서드} → AS-IS {@code 포트.메서드}. */
  private final Map<String, String> extBack = new LinkedHashMap<>();

  /** AS-IS {@code 포트.메서드} → TO-BE {@code FQCN#메서드}. */
  private final Map<String, String> ext = new LinkedHashMap<>();

  private ToBeMapping(Properties p) {
    this.p = p;
    for (String k : new TreeMap<>(asMap(p)).keySet()) {
      String v = get(k);
      if (!v.isEmpty()) {
        entry(k, v);
      }
    }
  }

  private void entry(String k, String v) {
    if (k.startsWith("in.")) {
      in.put(k.substring(3), v);
    } else if (k.startsWith("out.")
        && !List.of("out.data", "out.error", "out.message").contains(k)) {
      outBack.put(v, k.substring(4));
    } else if (k.startsWith("err.")) {
      for (String t : split(v)) {
        errBack.put(t, k.substring(4));
      }
    } else if (k.startsWith("value.")) {
      value(k.substring(6), v);
    } else if (k.startsWith("date.")) {
      dates.put(k.substring(5), v);
    } else if (k.startsWith("ext.") && v.contains("#")) {
      String port = v.substring(0, v.indexOf('#'));
      extBack.put(
          port.substring(port.lastIndexOf('.') + 1) + v.substring(v.indexOf('#')), k.substring(4));
      ext.put(k.substring(4), v);
    }
  }

  /** {@code value.<필드>.<AS-IS 값>} 의 뒷부분. */
  private void value(String rest, String v) {
    int dot = rest.lastIndexOf('.');
    if (dot > 0) {
      values
          .computeIfAbsent(rest.substring(0, dot), x -> new LinkedHashMap<>())
          .put(rest.substring(dot + 1), v);
    }
  }

  public static ToBeMapping read(Reader r) throws IOException {
    Properties p = new Properties();
    p.load(r);
    return new ToBeMapping(p);
  }

  public static ToBeMapping of(Map<String, String> entries) {
    Properties p = new Properties();
    p.putAll(entries);
    return new ToBeMapping(p);
  }

  private static Map<String, String> asMap(Properties p) {
    Map<String, String> m = new LinkedHashMap<>();
    p.stringPropertyNames().forEach(k -> m.put(k, p.getProperty(k)));
    return m;
  }

  /** 키의 값(앞뒤 공백 제거, 없거나 {@code TODO…} 면 빈 문자열). */
  public String get(String key) {
    String v = p.getProperty(key, "").strip();
    return v.startsWith("TODO") ? "" : v;
  }

  public String tx() {
    return get("asis.tx");
  }

  public String successCode() {
    String v = get("asis.success");
    return v.isEmpty() ? "0000" : v;
  }

  /** {@code tobe.call} 의 클래스(없으면 빈 문자열). */
  public String callClass() {
    String c = get("tobe.call");
    return c.contains("#") ? c.substring(0, c.indexOf('#')) : "";
  }

  public String callMethod() {
    String c = get("tobe.call");
    return c.contains("#") ? c.substring(c.indexOf('#') + 1) : "";
  }

  public List<String> callArgs() {
    return split(get("tobe.call.args"));
  }

  public boolean hasHttp() {
    return http().contains(" ");
  }

  /** TO-BE 컨트롤러 {@code 메서드 /경로}: {@code tobe.http}, REST 기록이면 비었을 때 AS-IS 경로 그대로. */
  public String http() {
    String t = get("tobe.http");
    return t.isEmpty() && api() ? get("asis.http") : t;
  }

  /** REST API 기록인가({@code asis.http}, D-097). */
  public boolean api() {
    return get("asis.http").contains(" ");
  }

  /** REST 기록을 오류 코드·data 로 줄여 비교하나({@code asis.error}). 아니면 본문 전체. */
  public boolean projected() {
    return api() && !get("asis.error").isEmpty();
  }

  public List<String> tables() {
    return split(get("db.tables"));
  }

  /** 외부 연동 매핑: AS-IS {@code 포트.메서드} → TO-BE {@code FQCN#메서드}. */
  public Map<String, String> ext() {
    return Map.copyOf(ext);
  }

  /** TO-BE 포트 호출의 AS-IS 이름(매핑에 없으면 null). */
  public String extName(String tobeInterfaceSimpleName, String method) {
    return extBack.get(tobeInterfaceSimpleName + "#" + method);
  }

  /** 비교에서 뺄 경로. 외부 연동 매핑이 없으면 {@code ext} 도 뺀다. */
  public List<String> ignored() {
    List<String> out = new ArrayList<>(split(get("ignore")));
    if (ext.isEmpty()) {
      out.add("ext");
    }
    return out;
  }

  // ---------------------------------------------------------------- 요청

  /** AS-IS 입력 → TO-BE 입력(이름·값 대응). 매핑에 없는 키는 같은 이름으로 넘긴다. */
  public Map<String, Object> input(Map<String, ?> asis) {
    Map<String, Object> out = new LinkedHashMap<>();
    asis.forEach(
        (k, v) -> {
          String to = in.getOrDefault(k, k);
          if (!to.equals("-")) {
            Map<String, String> vm = values.get(k);
            out.put(
                to,
                vm != null && v != null && vm.containsKey(String.valueOf(v))
                    ? vm.get(String.valueOf(v))
                    : v);
          }
        });
    return out;
  }

  /**
   * HTTP 요청 하나.
   *
   * @param method GET·POST…
   * @param path 경로 변수를 채우고 쿼리까지 붙인 경로(인코딩 끝)
   * @param body JSON 본문(없으면 null) 또는 form 본문 문자열
   * @param form 본문이 form 인가
   */
  public record Request(String method, String path, Object body, boolean form) {}

  /** TO-BE 입력 → HTTP 요청({@code tobe.http}). */
  public Request request(Map<String, Object> tobe) {
    String[] mp = http().split("\\s+", 2);
    String method = mp[0].toUpperCase(Locale.ROOT);
    String path = mp[1];
    Map<String, Object> rest = new LinkedHashMap<>(tobe);
    StringBuilder sb = new StringBuilder();
    int i = 0;
    while (i < path.length()) {
      int open = path.indexOf('{', i);
      if (open < 0) {
        sb.append(path, i, path.length());
        break;
      }
      int close = path.indexOf('}', open);
      sb.append(path, i, open);
      String name = path.substring(open + 1, close);
      Object v = rest.remove(name);
      sb.append(
          URLEncoder.encode(v == null ? "" : String.valueOf(v), StandardCharsets.UTF_8)
              .replace("+", "%20"));
      i = close + 1;
    }
    String style = get("tobe.http.body");
    if (style.isEmpty()) {
      style = method.equals("GET") || method.equals("DELETE") ? "query" : "json";
    }
    String full = sb.toString();
    return switch (style) {
      case "query" ->
          new Request(method, full + query(rest, full.contains("?") ? "&" : "?"), null, false);
      case "form" -> new Request(method, full, query(rest, ""), true);
      default -> new Request(method, full, rest, false);
    };
  }

  private static String query(Map<String, Object> params, String lead) {
    StringBuilder sb = new StringBuilder();
    for (Map.Entry<String, Object> e : params.entrySet()) {
      if (e.getValue() == null) {
        continue;
      }
      sb.append(sb.isEmpty() ? lead : "&")
          .append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
          .append('=')
          // 공백은 %20 — '+' 는 서블릿 컨테이너만 공백으로 읽고 MockMvc 는 그대로 둔다
          .append(
              URLEncoder.encode(String.valueOf(e.getValue()), StandardCharsets.UTF_8)
                  .replace("+", "%20"));
    }
    return sb.toString();
  }

  // ---------------------------------------------------------------- 결과 → AS-IS 모양

  /** 빈 메서드가 값을 돌려줬다(이미 Map·List·스칼라로 바꾼 값). {@code out.data} 는 HTTP 본문에만 쓴다. */
  public Map<String, Object> returned(Object data) {
    return success(data);
  }

  private Map<String, Object> success(Object data) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("errCode", successCode());
    Object d = back(data);
    if (d != null) {
      out.put("data", d);
    }
    return out;
  }

  /** TO-BE 가 업무 오류 코드로 실패했다. 코드가 없으면(null) {@link #SYSTEM_ERROR}. */
  public Map<String, Object> failed(String tobeCode, String message) {
    Map<String, Object> out = new LinkedHashMap<>();
    if (tobeCode == null || tobeCode.isEmpty()) {
      out.put("errCode", SYSTEM_ERROR);
      return out;
    }
    String asis = errBack.getOrDefault(tobeCode, tobeCode);
    out.put("errCode", asis);
    // 원본의 시스템 오류는 게이트웨이가 메시지를 묻지 않는다 — 대응한 TO-BE 코드의 메시지도 보지 않는다
    if (message != null && !asis.equals(SYSTEM_ERROR)) {
      out.put("errMsg", message);
    }
    return out;
  }

  /** HTTP 응답(본문은 이미 읽은 JSON 값, 비었으면 null). 2xx 면 성공, 아니면 {@code out.error} 자리의 코드. */
  public Map<String, Object> response(int status, Object body) {
    if (api()) {
      return apiResponse(status, body);
    }
    if (status >= 200 && status < 300) {
      return success(at(body, get("out.data")));
    }
    Object code = at(body, get("out.error").isEmpty() ? "code" : get("out.error"));
    Object msg = at(body, get("out.message").isEmpty() ? "message" : get("out.message"));
    return failed(
        code instanceof Map || code instanceof Collection
            ? null
            : code == null ? null : String.valueOf(code),
        msg == null ? null : String.valueOf(msg));
  }

  // ---------------------------------------------------------------- REST 기록(D-097)

  /**
   * AS-IS 기대값을 비교 모양으로. 거래코드 기록은 그대로, REST 기록은 본문 전체({@code status}·{@code body}) 또는 오류 코드·data 로
   * 줄인 것. 거래 뒤 테이블 차이({@code db})·외부 연동({@code ext})은 그대로 둔다.
   */
  public Map<String, Object> asis(Map<String, Object> expected) {
    if (!api()) {
      return expected;
    }
    int status = status(expected.get("status"));
    Object body = expected.get("body");
    Map<String, Object> out = projected() ? asisProjected(status, body) : whole(status, body);
    for (String k : List.of("db", "ext")) {
      if (expected.containsKey(k)) {
        out.put(k, expected.get(k));
      }
    }
    return out;
  }

  private static Map<String, Object> whole(int status, Object body) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("status", status);
    if (body != null) {
      out.put("body", body);
    }
    return out;
  }

  /** AS-IS 본문을 {@code asis.error}·{@code asis.message}·{@code asis.data} 자리로 줄인 것. */
  private Map<String, Object> asisProjected(int status, Object body) {
    Map<String, Object> out = new LinkedHashMap<>();
    String code =
        status >= 500
            ? SYSTEM_ERROR
            : scalar(at(body, get("asis.error")), ok(status) ? successCode() : "HTTP_" + status);
    out.put("errCode", code);
    String path = code.equals(successCode()) ? get("asis.data") : get("asis.message");
    Object v = path.isEmpty() || code.equals(SYSTEM_ERROR) ? null : at(body, path);
    if (v != null) {
      out.put(
          code.equals(successCode()) ? "data" : "errMsg",
          code.equals(successCode()) ? v : String.valueOf(v));
    }
    return out;
  }

  private static boolean ok(int status) {
    return status >= 200 && status < 300;
  }

  /** REST 기록에 대는 TO-BE HTTP 응답 — {@link #asis} 와 같은 모양. */
  private Map<String, Object> apiResponse(int status, Object body) {
    if (!projected()) {
      return whole(status, back(body));
    }
    if (status >= 500) {
      return failed(null, null);
    }
    String m =
        scalarOrNull(at(body, get("out.message").isEmpty() ? "message" : get("out.message")));
    String code = get("out.error").isEmpty() ? null : scalarOrNull(at(body, get("out.error")));
    if (code == null && ok(status)) {
      return success(at(body, get("out.data")));
    }
    if (code == null) {
      code = scalar(at(body, "code"), "HTTP_" + status);
    }
    return errBack.getOrDefault(code, code).equals(successCode())
        ? success(at(body, get("out.data")))
        : failed(code, m);
  }

  private static String scalarOrNull(Object v) {
    return v == null || v instanceof Map || v instanceof Collection ? null : plain(v);
  }

  private static int status(Object v) {
    if (v instanceof Number n) {
      return n.intValue();
    }
    try {
      return v == null ? 200 : Integer.parseInt(String.valueOf(v));
    } catch (NumberFormatException e) {
      return 200;
    }
  }

  private static String scalar(Object v, String otherwise) {
    return v == null || v instanceof Map || v instanceof Collection ? otherwise : plain(v);
  }

  /** 숫자는 끝 0 없이(정규화한 BigDecimal 1 과 문자열 "1" 을 같은 코드로). */
  private static String plain(Object v) {
    return v instanceof java.math.BigDecimal b
        ? b.stripTrailingZeros().toPlainString()
        : String.valueOf(v);
  }

  /** 점 경로의 값(빈 경로면 값 전체). */
  static Object at(Object v, String path) {
    if (path == null || path.isEmpty()) {
      return v;
    }
    Object cur = v;
    for (String seg : path.split("\\.")) {
      if (!(cur instanceof Map<?, ?> m)) {
        return null;
      }
      cur = m.get(seg);
    }
    return cur;
  }

  /** TO-BE 값 → AS-IS 이름·값(재귀). 외부 연동 인자에도 쓴다. */
  public Object back(Object v) {
    if (v instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      m.forEach(
          (k, x) -> {
            String name = outBack.getOrDefault(String.valueOf(k), String.valueOf(k));
            out.put(name, field(name, back(x)));
          });
      return out;
    }
    if (v instanceof Collection<?> c) {
      List<Object> out = new ArrayList<>();
      c.forEach(x -> out.add(back(x)));
      return out;
    }
    return v;
  }

  /** AS-IS 값 → TO-BE 이름·값(재귀, {@link #back} 의 반대) — 원본 외부 연동이 받은 값을 TO-BE 포트 반환 타입으로 재생할 때. */
  public Object toTobe(Object v) {
    if (v instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      m.forEach(
          (k, x) -> {
            String asis = String.valueOf(k);
            String name = asis;
            for (Map.Entry<String, String> e : outBack.entrySet()) {
              if (e.getValue().equals(asis)) {
                name = e.getKey();
              }
            }
            Object y = toTobe(x);
            Map<String, String> vm = values.get(asis);
            out.put(
                name,
                vm != null && y != null && vm.containsKey(String.valueOf(y))
                    ? vm.get(String.valueOf(y))
                    : y);
          });
      return out;
    }
    if (v instanceof Collection<?> c) {
      List<Object> out = new ArrayList<>();
      c.forEach(x -> out.add(toTobe(x)));
      return out;
    }
    return v;
  }

  private Object field(String asisName, Object v) {
    if (v == null || v instanceof Map || v instanceof Collection) {
      return v;
    }
    Map<String, String> vm = values.get(asisName);
    if (vm != null) {
      for (Map.Entry<String, String> e : vm.entrySet()) {
        if (e.getValue().equals(String.valueOf(v))) {
          return e.getKey();
        }
      }
    }
    String fmt = dates.get(asisName);
    if (fmt != null) {
      return date(String.valueOf(v), fmt);
    }
    return v;
  }

  private static Object date(String iso, String fmt) {
    DateTimeFormatter f = DateTimeFormatter.ofPattern(fmt);
    try {
      return LocalDate.parse(iso).format(f);
    } catch (DateTimeParseException e) {
      // 다음 모양
    }
    try {
      return LocalDateTime.parse(iso).format(f);
    } catch (DateTimeParseException e) {
      // 다음 모양
    }
    try {
      return OffsetDateTime.parse(iso).format(f);
    } catch (DateTimeParseException e) {
      return iso;
    }
  }

  // ---------------------------------------------------------------- 가림

  /** 가림 경로를 뺀 사본(정규화한 값에 쓴다 — 기대값·실제값 둘 다). */
  public Object mask(Object v) {
    Object out = copy(v);
    for (String path : ignored()) {
      remove(out, Arrays.asList(path.split("\\.")));
    }
    return out;
  }

  private static Object copy(Object v) {
    if (v instanceof Map<?, ?> m) {
      Map<String, Object> out = new TreeMap<>();
      m.forEach((k, x) -> out.put(String.valueOf(k), copy(x)));
      return out;
    }
    if (v instanceof Collection<?> c) {
      List<Object> out = new ArrayList<>();
      c.forEach(x -> out.add(copy(x)));
      return out;
    }
    return v;
  }

  @SuppressWarnings("unchecked")
  private static void remove(Object v, List<String> path) {
    if (path.isEmpty() || !(v instanceof Map)) {
      return;
    }
    Map<String, Object> m = (Map<String, Object>) v;
    String seg = path.get(0);
    boolean each = seg.endsWith("[]");
    String key = each ? seg.substring(0, seg.length() - 2) : seg;
    if (path.size() == 1 && !each) {
      m.remove(key);
      return;
    }
    Object next = m.get(key);
    List<String> rest = path.subList(1, path.size());
    if (each && next instanceof List<?> l) {
      l.forEach(x -> remove(x, rest));
    } else {
      remove(next, rest);
    }
  }

  private static List<String> split(String v) {
    List<String> out = new ArrayList<>();
    for (String s : v.split(",")) {
      if (!s.isBlank()) {
        out.add(s.strip());
      }
    }
    return out;
  }
}
