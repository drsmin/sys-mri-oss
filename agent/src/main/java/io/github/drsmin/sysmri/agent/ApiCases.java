package io.github.drsmin.sysmri.agent;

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

/**
 * REST API 특성 케이스(D-095). 케이스 입력은 HTTP 요청 하나다: {@code method}·{@code path}(경로 변수를 채운 것), 있으면 {@code
 * query}(JSON 객체 원문)·{@code body}(JSON 원문). 값은 시드 INSERT 의 같은 이름 컬럼(카멜 → 대문자 밑줄)에서 고른다.
 *
 * <p>자동 케이스: ① 기준(경로 변수 = 첫 시드 값, 쿼리 없음, 본문이 있으면 빈 객체) ② 키마다 시드 값으로 하나(값이 둘 이상이면 둘째 값도) ③ 키마다 없는 값
 * {@value #MISSING} 하나 ④ 본문이 꼭 필요하면 본문 없는 요청. 업무 케이스는 스키마 옆 {@code cases/<slug>.json}(또는 {@code
 * --cases}) — 객체 배열, 각 원소 {@code label}·{@code query}·{@code body}·{@code path}·{@code method}(빠진
 * 것은 기준 요청 값).
 */
final class ApiCases {

  static final String MISSING = "ZZ_NONE";
  static final int MAX_AUTO = 16;

  private ApiCases() {}

  static List<CharacterizationCase> derive(
      ApiSlice s, Map<String, List<String>> seed, List<Map<String, Object>> extra) {
    List<CharacterizationCase> out = new ArrayList<>();
    Map<String, String> pathVars = new LinkedHashMap<>();
    for (ApiSlice.Param p : s.params()) {
      if (p.kind() == ApiSlice.Kind.PATH) {
        pathVars.put(p.name(), first(seed, p.name(), "1"));
      }
    }
    ApiSlice.Param body = s.body();
    Set<String> seen = new LinkedHashSet<>();
    add(out, seen, "기준", request(s, pathVars, body == null, Map.of(), body != null));
    if (body != null && body.required()) {
      add(out, seen, "본문 없음", request(s, pathVars, true, Map.of(), false));
    }
    keyCases(s, seed, pathVars, out, seen);
    probeCases(s, seed, pathVars, out, seen);
    pathCases(s, seed, pathVars, out, seen);
    for (Map<String, Object> e : extra) {
      Map<String, String> in = new LinkedHashMap<>();
      in.put("method", String.valueOf(e.getOrDefault("method", s.verb())).toUpperCase(Locale.ROOT));
      in.put("path", String.valueOf(e.getOrDefault("path", fill(s.path(), pathVars))));
      if (e.get("query") != null) {
        in.put("query", AgentJson.write(e.get("query")));
      }
      if (e.containsKey("body")) {
        in.put("body", AgentJson.write(e.get("body")));
      }
      add(out, seen, String.valueOf(e.getOrDefault("label", "업무 케이스")), in);
    }
    return out;
  }

  /** 쿼리 또는 본문 키마다 시드 값(둘까지)·없는 값 하나 — 모두 합쳐 {@value #MAX_AUTO} 개까지. */
  private static void keyCases(
      ApiSlice s,
      Map<String, List<String>> seed,
      Map<String, String> pathVars,
      List<CharacterizationCase> out,
      Set<String> seen) {
    boolean form = s.body() == null;
    List<String> keys = new ArrayList<>();
    if (form) {
      s.params().stream()
          .filter(p -> p.kind() == ApiSlice.Kind.QUERY)
          .forEach(p -> keys.add(p.name()));
    } else {
      keys.addAll(s.bodyKeys());
    }
    int auto = 0;
    for (String k : keys) {
      List<String> vals = new ArrayList<>(seed.getOrDefault(column(k), List.of()));
      vals = new ArrayList<>(vals.subList(0, Math.min(2, vals.size())));
      vals.add(MISSING);
      for (String v : vals) {
        String label = v.equals(MISSING) ? k + " 없는 값" : k + "=" + v;
        if (auto < MAX_AUTO
            && add(out, seen, label, request(s, pathVars, form, Map.of(k, v), !form))) {
          auto++;
        }
      }
    }
  }

  /**
   * SQL 이 LIKE·범위로 비교하는 쿼리·본문 키(D-098): 첫 시드 값의 앞부분·가운데·와일드카드, 시드 끝값과 바로 바깥 값. {@value #MAX_AUTO}
   * 상한과 따로 센다 — 부분 일치를 = 로 바꾼 TO-BE 를 잡는 케이스라 빼지 않는다.
   */
  private static void probeCases(
      ApiSlice s,
      Map<String, List<String>> seed,
      Map<String, String> pathVars,
      List<CharacterizationCase> out,
      Set<String> seen) {
    ValueHints hints = ValueHints.ofQueries(s.queries());
    if (!hints.any()) {
      return;
    }
    boolean form = s.body() == null;
    List<String> keys = new ArrayList<>();
    if (form) {
      s.params().stream()
          .filter(p -> p.kind() == ApiSlice.Kind.QUERY)
          .forEach(p -> keys.add(p.name()));
    } else {
      keys.addAll(s.bodyKeys());
    }
    for (String k : keys) {
      List<String> vals = seed.getOrDefault(column(k), List.of());
      Map<String, String> probes = new LinkedHashMap<>();
      if (hints.isLike(k) && !vals.isEmpty()) {
        probes.putAll(ValueHints.likeValues(k, vals.get(0)));
      }
      if (hints.isRange(k)) {
        probes.putAll(ValueHints.rangeValues(k, vals));
      }
      probes.forEach(
          (label, v) -> add(out, seen, label, request(s, pathVars, form, Map.of(k, v), !form)));
    }
  }

  /** 경로 변수마다 둘째 시드 값(있으면)·없는 값. */
  private static void pathCases(
      ApiSlice s,
      Map<String, List<String>> seed,
      Map<String, String> pathVars,
      List<CharacterizationCase> out,
      Set<String> seen) {
    boolean form = s.body() == null;
    for (String v : pathVars.keySet()) {
      Map<String, String> other = new LinkedHashMap<>(pathVars);
      List<String> vals = seed.getOrDefault(column(v), List.of());
      if (vals.size() > 1) {
        other.put(v, vals.get(1));
        add(out, seen, v + "=" + vals.get(1), request(s, other, form, Map.of(), !form));
      }
      other.put(v, MISSING);
      add(out, seen, v + " 없는 값", request(s, other, form, Map.of(), !form));
    }
  }

  /** 업무 케이스 파일: {@code --cases} 를 주면 그것, 아니면 스키마 옆 {@code cases/<slug>.json}(있을 때만). */
  @SuppressWarnings("unchecked")
  static List<Map<String, Object>> read(Path f, boolean given) throws IOException {
    if (f == null || !Files.isRegularFile(f)) {
      if (given) {
        throw new IllegalArgumentException("업무 케이스 파일이 없다: " + f);
      }
      return List.of();
    }
    Object v = JsonText.parse(Files.readString(f, StandardCharsets.UTF_8).strip());
    if (!(v instanceof List<?> l)) {
      throw new IllegalArgumentException("업무 케이스 파일은 객체 배열(JSON)이다: " + f);
    }
    List<Map<String, Object>> out = new ArrayList<>();
    for (Object o : l) {
      if (o instanceof Map<?, ?> m) {
        out.add((Map<String, Object>) m);
      }
    }
    return out;
  }

  private static Map<String, String> request(
      ApiSlice s,
      Map<String, String> pathVars,
      boolean form,
      Map<String, String> values,
      boolean withBody) {
    Map<String, String> in = new LinkedHashMap<>();
    in.put("method", s.verb());
    in.put("path", fill(s.path(), pathVars));
    if (form) {
      if (!values.isEmpty()) {
        in.put("query", AgentJson.write(values));
      }
    } else if (withBody) {
      in.put("body", AgentJson.write(values));
    }
    return in;
  }

  private static boolean add(
      List<CharacterizationCase> out, Set<String> seen, String label, Map<String, String> input) {
    if (!seen.add(input.toString())) {
      return false;
    }
    out.add(new CharacterizationCase(String.format("c%02d", out.size() + 1), label, input));
    return true;
  }

  static String fill(String template, Map<String, String> vars) {
    String p = template;
    for (Map.Entry<String, String> e : vars.entrySet()) {
      p =
          p.replaceAll(
              "\\{" + java.util.regex.Pattern.quote(e.getKey()) + "(?::[^}]*)?}",
              java.util.regex.Matcher.quoteReplacement(
                  java.net.URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)
                      .replace("+", "%20")));
    }
    return p.replaceAll("\\{[^}]*}", "1");
  }

  private static String first(Map<String, List<String>> seed, String key, String fallback) {
    List<String> v = seed.getOrDefault(column(key), List.of());
    return v.isEmpty() ? fallback : v.get(0);
  }

  /** {@code inqNo} → {@code INQ_NO}. */
  static String column(String key) {
    return key.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
  }
}
