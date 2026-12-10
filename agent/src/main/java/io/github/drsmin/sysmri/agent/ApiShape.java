package io.github.drsmin.sysmri.agent;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * REST AS-IS 응답 봉투 추정(D-097): 기록한 응답 본문들에서 오류 코드·메시지·data 자리와 성공 코드를 고른다 — 매핑 초안의 {@code
 * asis.error}·{@code asis.message}·{@code asis.data}·{@code asis.success} 가 된다. 사람이 고칠 수 있는
 * 추정이다(기대값 자체는 손대지 않는다).
 *
 * <p>오류 코드 = 모든 2xx 본문에 스칼라로 있는 {@code …Cd}·{@code …Code} 최상위 필드, 메시지 = {@code …Msg}·{@code
 * …Message}, data = 객체·목록 값을 가진 최상위 필드(이름이 data·result·list… 면 먼저). data 값이 늘 같은 키 하나뿐인 객체({@code
 * rtnData.result})면 한 단계 내려간다. 성공 코드 = data 가 있는 2xx 응답에 가장 흔한 코드. 오류 코드 필드가 없으면 본문 전체 비교.
 *
 * @param error 오류 코드 점 경로(없으면 빈 문자열 = 본문 전체 비교)
 * @param message 메시지 점 경로
 * @param data data 점 경로
 * @param success 성공 코드
 */
record ApiShape(String error, String message, String data, String success) {

  private static final Pattern CODE = Pattern.compile("(?i).*(cd|code)");
  private static final Pattern MSG = Pattern.compile("(?i).*(msg|message)");
  private static final Pattern DATA =
      Pattern.compile("(?i).*(data|result|results|list|body|payload|items|content|rows)");
  private static final List<String> PREFERRED =
      List.of("code", "rtncd", "resultcode", "errcode", "errorcode", "retcode", "rescode");

  /** 매핑 키(초안·비교용). */
  Map<String, String> keys(String http) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("asis.http", http);
    m.put("asis.error", error);
    m.put("asis.message", message);
    m.put("asis.data", data);
    m.put("asis.success", success);
    return m;
  }

  static ApiShape guess(AsIsRecord r) {
    List<Map<?, ?>> ok = new java.util.ArrayList<>();
    for (AsIsRecord.Case c : r.cases()) {
      int status = status(c.expected().get("status"));
      if (status >= 200 && status < 300 && c.expected().get("body") instanceof Map<?, ?> b) {
        ok.add(b);
      }
    }
    if (ok.isEmpty()) {
      return new ApiShape("", "", "", "");
    }
    String error = pick(ok, CODE, true);
    if (error.isEmpty()) {
      return new ApiShape("", "", "", "");
    }
    String message = pick(ok, MSG, false);
    String data = data(ok, error, message);
    Map<String, Integer> freq = new TreeMap<>();
    for (Map<?, ?> b : ok) {
      if (data.isEmpty() || ToBeMapping.at(b, data) != null) {
        freq.merge(plain(b.get(error)), 1, Integer::sum);
      }
    }
    String success =
        freq.entrySet().stream()
            .max(Map.Entry.comparingByValue())
            .map(Map.Entry::getKey)
            .orElse("");
    return new ApiShape(error, message, data, success);
  }

  /** 이름이 맞는 최상위 스칼라 필드. {@code all} 이면 모든 본문에 있어야 한다. */
  private static String pick(List<Map<?, ?>> bodies, Pattern name, boolean all) {
    Set<String> found = new LinkedHashSet<>();
    for (Map<?, ?> b : bodies) {
      b.forEach(
          (k, v) -> {
            if (name.matcher(String.valueOf(k)).matches() && scalar(v)) {
              found.add(String.valueOf(k));
            }
          });
    }
    List<String> ok =
        found.stream()
            .filter(
                k -> !all || bodies.stream().allMatch(b -> scalar(b.get(k)) && b.get(k) != null))
            .sorted(
                java.util.Comparator.comparingInt(
                        (String k) -> {
                          int i = PREFERRED.indexOf(k.toLowerCase(Locale.ROOT));
                          return i < 0 ? PREFERRED.size() : i;
                        })
                    .thenComparing(k -> k))
            .toList();
    return ok.isEmpty() ? "" : ok.get(0);
  }

  private static String data(List<Map<?, ?>> bodies, String error, String message) {
    Set<String> found = new LinkedHashSet<>();
    for (Map<?, ?> b : bodies) {
      b.forEach(
          (k, v) -> {
            String key = String.valueOf(k);
            if (!key.equals(error) && !key.equals(message) && !scalar(v)) {
              found.add(key);
            }
          });
    }
    String key =
        found.stream()
            .filter(k -> DATA.matcher(k).matches())
            .findFirst()
            .orElse(found.isEmpty() ? "" : found.iterator().next());
    if (key.isEmpty()) {
      return "";
    }
    return descend(bodies, key);
  }

  /** 늘 같은 키 하나뿐인 객체(rtnData = {result: …})면 그 안이 data 다. */
  private static String descend(List<Map<?, ?>> bodies, String key) {
    String inner = null;
    for (Map<?, ?> b : bodies) {
      Object v = b.get(key);
      if (v == null) {
        continue;
      }
      String k =
          v instanceof Map<?, ?> m && m.size() == 1
              ? String.valueOf(m.keySet().iterator().next())
              : null;
      if (k == null || (inner != null && !inner.equals(k))) {
        return key;
      }
      inner = k;
    }
    return inner != null && (DATA.matcher(inner).matches() || listValued(bodies, key, inner))
        ? key + "." + inner
        : key;
  }

  private static boolean listValued(List<Map<?, ?>> bodies, String key, String inner) {
    return bodies.stream()
        .map(b -> ToBeMapping.at(b, key + "." + inner))
        .anyMatch(v -> v instanceof Collection);
  }

  private static boolean scalar(Object v) {
    return !(v instanceof Map) && !(v instanceof Collection);
  }

  static int status(Object v) {
    if (v instanceof Number n) {
      return n.intValue();
    }
    try {
      return v == null ? 200 : Integer.parseInt(String.valueOf(v));
    } catch (NumberFormatException e) {
      return 200;
    }
  }

  private static String plain(Object v) {
    return v instanceof java.math.BigDecimal b
        ? b.stripTrailingZeros().toPlainString()
        : String.valueOf(v);
  }
}
