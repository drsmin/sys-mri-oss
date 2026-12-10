package io.github.drsmin.sysmri.core.agent;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 에이전트 규칙 중요도·끄기·경계 값(D-108). 결과서 기준 파일의 {@code agent.*} 키에서 만든다 — 기본값은 core 자원 {@code
 * default.criteria} 하나뿐이다.
 *
 * @param values {@code agent.} 뒤 키 → 값
 */
public record AgentTuningConfig(Map<String, String> values) {

  /** 경계 숫자 키({@code agent.limit.*}). */
  public static final List<String> LIMITS =
      List.of(
          "limit.tools",
          "limit.desc",
          "limit.prompt",
          "limit.cache.length",
          "limit.cache.head",
          "limit.temperature",
          "limit.trace.steps",
          "limit.trace.growth",
          "limit.trace.slow.ms",
          "limit.trace.error.rate",
          "limit.trace.tokens",
          "limit.trace.light.out",
          "limit.rag.chunk.max",
          "limit.rag.chunk.min",
          "limit.rag.overlap",
          "limit.rag.k",
          "limit.rag.context",
          "limit.rag.slow.ms");

  /** 낱말 목록 키({@code agent.words.*}). */
  public static final List<String> WORDS =
      List.of(
          "words.heavy",
          "words.small",
          "words.light",
          "words.risky",
          "words.untrusted",
          "words.exec",
          "words.embed.english",
          "words.embed.old");

  /** 비용·지연 추정(D-114) 숫자 키: 원/달러 · 한 달 실행 수 · 최소 캐시 토큰 · 캐시 유지 초. */
  public static final List<String> COST_NUMBERS =
      List.of("cost.krw", "cost.runs", "cost.cache.min", "cost.cache.ttl");

  /** 비용 추정 낱말 키: 단가 없는·무료 모델을 매길 모델. 단가 키 {@code price.<모델>} 은 {@link AgentPrices#parse} 가 본다. */
  public static final List<String> COST_WORDS = List.of("cost.assume");

  /** 평가 회귀(D-116) 숫자 키: 답 겹침 경계 · 비용·지연 나빠짐 비율 · 지연 최소 차이(ms). */
  public static final List<String> EVAL_NUMBERS =
      List.of("eval.similar", "eval.cost.worse", "eval.latency.worse", "eval.latency.min.ms");

  /** 평가 회귀 낱말 키: 도구 비교 방식(order·set·off). */
  public static final List<String> EVAL_WORDS = List.of("eval.tools");

  public AgentTuningConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  /** 결과서 기준 값 전체에서 {@code agent.} 키만 골라 만든다. */
  public static AgentTuningConfig of(Map<String, String> criteria) {
    Map<String, String> m = new TreeMap<>();
    criteria.forEach(
        (k, v) -> {
          if (k.startsWith("agent.")) {
            m.put(k.substring("agent.".length()), v);
          }
        });
    return new AgentTuningConfig(m);
  }

  public String level(AgentRule rule, String variant) {
    if (variant != null) {
      String v = values.get(rule.id() + ".level." + variant);
      if (v != null) {
        return v;
      }
    }
    String v = values.get(rule.id() + ".level");
    if (v == null) {
      throw new IllegalArgumentException("기준에 에이전트 규칙 중요도가 없다: agent." + rule.id() + ".level");
    }
    return v;
  }

  public boolean off(AgentRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }

  /** 경계 숫자({@code limit.tools} 등). */
  public double limit(String key, double fallback) {
    String v = values.get(key);
    return v == null ? fallback : Double.parseDouble(v);
  }

  /** 쉼표로 가른 낱말(소문자). */
  public List<String> words(String key) {
    String v = values.getOrDefault(key, "");
    return Arrays.stream(v.split(","))
        .map(s -> s.trim().toLowerCase(java.util.Locale.ROOT))
        .filter(s -> !s.isEmpty())
        .toList();
  }
}
