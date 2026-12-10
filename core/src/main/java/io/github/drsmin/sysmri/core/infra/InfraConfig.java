package io.github.drsmin.sysmri.core.infra;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 인프라·설정 점검 기준(D-122). 결과서 기준 파일의 {@code infra.*} 키(기본값은 core 자원 {@code default.criteria}).
 *
 * <ul>
 *   <li>{@code <규칙>.level}·{@code .level.<갈래>}·{@code .off}
 *   <li>{@code jvm.heap.ratio} 힙/메모리 한도 문턱 · {@code pool.max} 풀 최대 문턱 · {@code pool.threads.ratio}
 *       스레드/풀 문턱 · {@code pool.wait.seconds} 대기 문턱 · {@code firewall.idle.minutes} 방화벽 유휴 끊김 ·
 *       {@code session.minutes} 세션 문턱 · {@code skip.profiles} 보지 않을 설정 프로필(쉼표)
 * </ul>
 *
 * @param values {@code infra.} 뒤 키 → 값
 */
public record InfraConfig(Map<String, String> values) {

  public static final List<String> NUMBERS =
      List.of(
          "jvm.heap.ratio",
          "pool.max",
          "pool.threads.ratio",
          "pool.wait.seconds",
          "firewall.idle.minutes",
          "session.minutes");

  public InfraConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  public static InfraConfig defaults() {
    return of(io.github.drsmin.sysmri.core.mri.MriCriteria.defaults());
  }

  /** 결과서 기준의 {@code infra.*} 키. */
  public static InfraConfig of(io.github.drsmin.sysmri.core.mri.MriCriteria k) {
    return new InfraConfig(k.prefixed("infra."));
  }

  public String level(InfraRule rule, String variant) {
    String p = rule.id() + ".level";
    if (variant != null && !variant.isEmpty() && values.containsKey(p + "." + variant)) {
      return values.get(p + "." + variant);
    }
    String v = values.get(p);
    if (v == null) {
      throw new IllegalArgumentException("기준에 인프라 규칙 중요도가 없다: infra." + p);
    }
    return v;
  }

  public boolean off(InfraRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }

  private double number(String key, double dflt) {
    String v = values.get(key);
    return v == null || v.isBlank() ? dflt : Double.parseDouble(v.trim());
  }

  public double heapRatio() {
    return number("jvm.heap.ratio", 0.8);
  }

  public int poolMax() {
    return (int) number("pool.max", 50);
  }

  public double threadsRatio() {
    return number("pool.threads.ratio", 10);
  }

  public long waitMillis() {
    return Math.round(number("pool.wait.seconds", 30) * 1000);
  }

  public long firewallMillis() {
    return Math.round(number("firewall.idle.minutes", 60) * 60_000);
  }

  public long sessionMinutes() {
    return Math.round(number("session.minutes", 60));
  }

  /** 보지 않을 설정 프로필(소문자). */
  public Set<String> skipProfiles() {
    return Arrays.stream(values.getOrDefault("skip.profiles", "local,dev,test").split(","))
        .map(s -> s.trim().toLowerCase(Locale.ROOT))
        .filter(s -> !s.isEmpty())
        .collect(Collectors.toSet());
  }

  /** 기준 파일 한 줄 검사({@code skip.profiles}). 그 밖 키는 null. */
  public static Boolean checkKey(String rest, String value) {
    return rest.equals("skip.profiles") ? Boolean.TRUE : null;
  }
}
