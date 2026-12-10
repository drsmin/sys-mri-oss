package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 스웨거 없는 AS-IS 를 위한 명세(D-096): AS-IS 기록(케이스 = 실제 원본 입력·응답)과 매핑으로 OpenAPI 3.0 문서를 만든다. 매핑에
 * 컨트롤러({@code tobe.http})가 있으면 그 TO-BE 경로에, 케이스를 TO-BE 이름으로 바꾼 요청 예시와 AS-IS 가 낸 응답 예시를 단다 — 스웨거
 * 화면({@code swagger.html})의 "Try it out" 으로 dummy 거래를 골라 TO-BE 서버에 바로 날릴 수 있다. 매핑이 아직 없는 거래는 {@code
 * /asis/<거래코드>} 아래 문서로만(원본 입력 키·예시).
 */
public final class AsIsOpenApi {

  private AsIsOpenApi() {}

  /**
   * @param server TO-BE 서버 주소(스웨거 화면이 요청을 보낼 곳, 예 {@code http://localhost:8080})
   * @return 쓴 파일(openapi.json·swagger.html)
   */
  public static List<Path> write(List<ToBeTests.Source> sources, String server, Path out)
      throws IOException {
    Files.createDirectories(out);
    Map<String, Object> doc = new LinkedHashMap<>();
    doc.put("openapi", "3.0.3");
    Map<String, Object> info = new LinkedHashMap<>();
    info.put("title", "AS-IS 거래 명세 (SYS-MRI 기록)");
    info.put("version", "asis");
    info.put(
        "description",
        "원본을 실제로 돌려 기록한 케이스를 예시로 단 명세다. 요청 예시를 고르고 Try it out 으로 TO-BE 서버에 dummy 거래를 날린다."
            + " 응답 예시는 AS-IS 가 낸 값(AS-IS 이름)이다 — 자동 비교는 `sysmri tobe-replay`.");
    doc.put("info", info);
    doc.put("servers", List.of(map("url", server)));
    Map<String, Object> paths = new LinkedHashMap<>();
    for (ToBeTests.Source s : sources) {
      ToBeMapping m = s.mapping();
      AsIsRecord r = s.record();
      if (m.hasHttp()) {
        String[] mp = m.http().split("\\s+", 2);
        String path = mp[1];
        @SuppressWarnings("unchecked")
        Map<String, Object> ops =
            (Map<String, Object>) paths.computeIfAbsent(path, k -> new LinkedHashMap<>());
        ops.put(mp[0].toLowerCase(java.util.Locale.ROOT), operation(r, m, path, mp[0]));
      } else {
        Map<String, Object> ops = new LinkedHashMap<>();
        ops.put("post", operation(r, null, "", "POST"));
        paths.put("/asis/" + r.tx(), ops);
      }
    }
    doc.put("paths", paths);
    Path json = out.resolve("openapi.json");
    Files.writeString(json, ToBeTests.pretty(doc, "") + "\n", StandardCharsets.UTF_8);
    Path html = out.resolve("swagger.html");
    Files.writeString(html, SWAGGER, StandardCharsets.UTF_8);
    return List.of(json, html);
  }

  private static Map<String, Object> operation(
      AsIsRecord r, ToBeMapping m, String path, String method) {
    Map<String, Object> op = new LinkedHashMap<>();
    op.put("tags", List.of(tag(r)));
    op.put("summary", (r.api() ? "" : r.tx() + " ") + r.name());
    op.put("description", description(r, m));
    op.put("operationId", r.key() + (m == null ? "Asis" : "Tobe"));
    Set<String> vars = pathVariables(path);
    boolean query = m != null && query(m, method);
    Map<String, Map<String, Object>> examples = new LinkedHashMap<>();
    Set<String> names = new LinkedHashSet<>();
    for (AsIsRecord.Case c : r.cases()) {
      Map<String, Object> in = m == null ? new LinkedHashMap<>(c.input()) : m.input(c.input());
      names.addAll(in.keySet());
      examples.put(c.id(), in);
    }
    names.addAll(staticNames(r, m));
    List<Object> params = new ArrayList<>();
    Map<String, Object> props = new LinkedHashMap<>();
    for (String n : names) {
      if (vars.contains(n) || query) {
        params.add(parameter(r, n, vars.contains(n), examples));
      } else {
        props.put(n, schemaOf(examples.values().stream().map(x -> x.get(n)).toList()));
      }
    }
    if (!params.isEmpty()) {
      op.put("parameters", params);
    }
    if (!props.isEmpty()) {
      op.put("requestBody", body(r, m, vars, props, examples));
    }
    op.put("responses", r.api() ? httpResponses(r) : responses(r));
    return op;
  }

  /** REST 기록: 정적 분석이 찾은 매개변수(케이스에 안 나온 것도) — 스웨거 없는 AS-IS 의 입력 목록(TO-BE 이름으로). */
  private static Set<String> staticNames(AsIsRecord r, ToBeMapping m) {
    Set<String> out = new LinkedHashSet<>();
    for (Map<String, Object> p : r.params()) {
      String n = String.valueOf(p.get("name"));
      out.addAll(m == null ? Set.of(n) : m.input(Map.of(n, "")).keySet());
    }
    return out;
  }

  /** 태그: 거래코드, REST 면 핸들러 클래스 단순 이름. */
  private static String tag(AsIsRecord r) {
    String cls = r.legacy().substring(0, Math.max(0, r.legacy().indexOf('#')));
    return r.api() ? cls.substring(cls.lastIndexOf('.') + 1) : r.tx();
  }

  private static String description(AsIsRecord r, ToBeMapping m) {
    String target;
    if (m == null) {
      target = " · TO-BE 매핑 전(문서만)";
    } else if (r.api() && m.get("tobe.http").isEmpty()) {
      target = " · AS-IS 경로 그대로(`" + r.http() + "`)";
    } else {
      target = " · TO-BE `" + m.http() + "`" + (r.api() ? " ← AS-IS `" + r.http() + "`" : "");
    }
    return "AS-IS `"
        + r.legacy()
        + "` · 기록 케이스 "
        + r.cases().size()
        + "개"
        + target
        + (r.api() ? " · 매개변수는 정적 분석(핸들러 시그니처·본문 키), 타입은 기록 값에서 추정" : "");
  }

  private static Set<String> pathVariables(String path) {
    Set<String> vars = new LinkedHashSet<>();
    java.util.regex.Matcher pv = java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(path);
    while (pv.find()) {
      vars.add(pv.group(1));
    }
    return vars;
  }

  /** 나머지 입력을 쿼리로 보내나(매핑 {@code tobe.http.body}, 기본 GET·DELETE). */
  private static boolean query(ToBeMapping m, String method) {
    String style = m.get("tobe.http.body");
    return style.equals("query")
        || (style.isEmpty()
            && (method.equalsIgnoreCase("GET") || method.equalsIgnoreCase("DELETE")));
  }

  private static Map<String, Object> parameter(
      AsIsRecord r, String name, boolean inPath, Map<String, Map<String, Object>> examples) {
    Map<String, Object> ex = new LinkedHashMap<>();
    for (AsIsRecord.Case c : r.cases()) {
      Object v = examples.get(c.id()).get(name);
      if (v != null) {
        ex.put(c.id(), map("summary", c.id() + " " + c.label(), "value", v));
      }
    }
    return map(
        "name",
        name,
        "in",
        inPath ? "path" : "query",
        "required",
        inPath,
        "schema",
        map("type", "string"),
        "examples",
        ex);
  }

  private static Map<String, Object> body(
      AsIsRecord r,
      ToBeMapping m,
      Set<String> vars,
      Map<String, Object> props,
      Map<String, Map<String, Object>> examples) {
    Map<String, Object> ex = new LinkedHashMap<>();
    for (AsIsRecord.Case c : r.cases()) {
      Map<String, Object> body = new LinkedHashMap<>(examples.get(c.id()));
      body.keySet().removeAll(vars);
      ex.put(c.id(), map("summary", c.id() + " " + c.label(), "value", body));
    }
    String type =
        m != null && m.get("tobe.http.body").equals("form")
            ? "application/x-www-form-urlencoded"
            : "application/json";
    return map(
        "content",
        map(type, map("schema", map("type", "object", "properties", props), "examples", ex)));
  }

  private static Map<String, Object> responses(AsIsRecord r) {
    Map<String, Object> ex = new LinkedHashMap<>();
    for (AsIsRecord.Case c : r.cases()) {
      ex.put(c.id(), map("summary", c.id() + " AS-IS 응답", "value", c.expected()));
    }
    return map(
        "default",
        map(
            "description",
            "AS-IS 가 낸 응답(AS-IS 이름: errCode·data·db 테이블 차이)",
            "content",
            map("application/json", map("examples", ex))));
  }

  /** REST 기록(D-097): HTTP 상태마다 AS-IS 가 실제로 낸 본문 예시와 그 값들에서 추정한 스키마. */
  private static Map<String, Object> httpResponses(AsIsRecord r) {
    Map<String, Map<String, Object>> byStatus = new java.util.TreeMap<>();
    Map<String, List<Object>> bodies = new LinkedHashMap<>();
    for (AsIsRecord.Case c : r.cases()) {
      String st = String.valueOf(ApiShape.status(c.expected().get("status")));
      Object body = c.expected().get("body");
      byStatus
          .computeIfAbsent(st, k -> new LinkedHashMap<>())
          .put(
              c.id(),
              map("summary", c.id() + " " + c.label(), "value", body == null ? Map.of() : body));
      bodies.computeIfAbsent(st, k -> new ArrayList<>()).add(body);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    for (Map.Entry<String, Map<String, Object>> e : byStatus.entrySet()) {
      out.put(
          e.getKey(),
          map(
              "description",
              "AS-IS 가 낸 응답(케이스 " + e.getValue().size() + "개)",
              "content",
              map(
                  "application/json",
                  map("schema", schemaOf(bodies.get(e.getKey())), "examples", e.getValue()))));
    }
    return out;
  }

  /** 기록 값들에서 추정한 JSON 스키마(객체는 필드 합집합, 목록은 원소 합). 값이 없으면 string. */
  static Map<String, Object> schemaOf(List<?> values) {
    List<Object> seen =
        values.stream().filter(java.util.Objects::nonNull).map(x -> (Object) x).toList();
    if (seen.isEmpty()) {
      return map("type", "string");
    }
    if (seen.stream().allMatch(x -> x instanceof Map)) {
      Map<String, List<Object>> fields = new java.util.TreeMap<>();
      for (Object x : seen) {
        ((Map<?, ?>) x)
            .forEach(
                (k, v) -> fields.computeIfAbsent(String.valueOf(k), q -> new ArrayList<>()).add(v));
      }
      Map<String, Object> props = new LinkedHashMap<>();
      fields.forEach((k, v) -> props.put(k, schemaOf(v)));
      return map("type", "object", "properties", props);
    }
    if (seen.stream().allMatch(x -> x instanceof java.util.Collection)) {
      List<Object> items = new ArrayList<>();
      seen.forEach(x -> items.addAll((java.util.Collection<?>) x));
      return map("type", "array", "items", schemaOf(items));
    }
    if (seen.stream().allMatch(x -> x instanceof Boolean)) {
      return map("type", "boolean");
    }
    if (seen.stream().allMatch(x -> x instanceof Number)) {
      boolean whole =
          seen.stream()
              .allMatch(
                  x ->
                      new java.math.BigDecimal(String.valueOf(x)).stripTrailingZeros().scale()
                          <= 0);
      return map("type", whole ? "integer" : "number");
    }
    return map("type", "string");
  }

  /** 키 순서를 지킨 맵(명세 파일이 돌릴 때마다 같게). */
  private static Map<String, Object> map(Object... kv) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      m.put((String) kv[i], kv[i + 1]);
    }
    return m;
  }

  private static final String SWAGGER =
      """
      <!doctype html>
      <html lang="ko">
      <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>AS-IS 거래 명세</title>
        <link rel="stylesheet" href="https://unpkg.com/swagger-ui-dist@5.17.14/swagger-ui.css">
      </head>
      <body>
        <div id="ui"></div>
        <script src="https://unpkg.com/swagger-ui-dist@5.17.14/swagger-ui-bundle.js"></script>
        <script>
          // 같은 폴더의 openapi.json 을 연다(파일로 열면 브라우저가 막는다 — 폴더를 정적 서버로 띄운다: python3 -m http.server)
          window.ui = SwaggerUIBundle({ url: "openapi.json", dom_id: "#ui", tryItOutEnabled: true });
        </script>
      </body>
      </html>
      """;
}
