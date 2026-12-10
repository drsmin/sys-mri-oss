package io.github.drsmin.sysmri.core.difficulty;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 난이도 결과 → JSON 으로 쓸 Map·List 모양. CLI {@code --json}·MCP {@code difficulty_scores}·웹 API 가 이것만
 * 쓴다(FR-45 — 소비자마다 모양이 갈라지지 않게). 키 순서가 정해진 {@link LinkedHashMap} 만 쓴다.
 */
public final class DifficultyMaps {

  /** 정렬 방향. */
  public enum Order {
    /** 쉬운 것부터 = 현대화 순서(FR-113). */
    EASY_FIRST,
    /** 어려운 것부터. */
    HARD_FIRST
  }

  /** 범위. */
  public enum Scope {
    /** 거래별. */
    TRANSACTION,
    /** 모듈별. */
    MODULE
  }

  private DifficultyMaps() {}

  /**
   * {@code difficulty_scores} 결과.
   *
   * @param factors 거래마다 항목 근거를 실을까(아니면 구성 요소 점수만)
   */
  public static Map<String, Object> scores(
      DifficultyResult r, Scope scope, Order order, int limit, boolean factors) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("weights", r.weights().version());
    m.put("rules", r.rules());
    m.put("eolAsOf", r.eolAsOf());
    m.put("systemScore", r.score());
    m.put("systemComponents", components(r.components()));
    m.put("scope", scope.name().toLowerCase(java.util.Locale.ROOT));
    m.put("order", order == Order.EASY_FIRST ? "easy_first" : "hard_first");
    if (scope == Scope.MODULE) {
      List<ModuleScore> mods = ordered(r.modules(), order);
      m.put("total", mods.size());
      m.put("modules", mods.stream().limit(limit).map(DifficultyMaps::module).toList());
      m.put("truncated", mods.size() > limit);
    } else {
      List<TransactionScore> txs = ordered(r.transactions(), order);
      m.put("total", txs.size());
      m.put("transactions", txs.stream().limit(limit).map(t -> transaction(t, factors)).toList());
      m.put("truncated", txs.size() > limit);
    }
    m.put("formula", formula(r.weights()));
    return m;
  }

  /** 거래 하나. */
  public static Map<String, Object> transaction(TransactionScore t, boolean factors) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rank", t.rank());
    m.put("entry", t.entry());
    m.put("name", t.name());
    m.put("location", t.location());
    m.put("score", t.score());
    m.put("components", components(t.components()));
    m.put("pattern", t.pattern());
    m.put("match", t.match());
    m.put("rate", t.rate());
    m.put("modules", t.modules());
    m.put("quickWin", t.quickWin());
    if (factors) {
      List<Object> fs = new ArrayList<>();
      for (Factor f : t.factors()) {
        if (f.count() == 0 && f.points() == 0) {
          continue; // 0 인 항목은 줄인다 — 설정 전체는 formula 에 있다
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("component", f.component().key());
        o.put("key", f.key());
        o.put("label", f.label());
        o.put("count", f.count());
        o.put("points", f.points());
        if (!f.detail().isEmpty()) {
          o.put("detail", f.detail());
        }
        fs.add(o);
      }
      m.put("factors", fs);
    }
    if (!t.notes().isEmpty()) {
      m.put("notes", t.notes());
    }
    return m;
  }

  /** 모듈 하나. */
  public static Map<String, Object> module(ModuleScore s) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("module", s.module());
    m.put("score", s.score());
    m.put("components", components(s.components()));
    m.put("transactions", s.transactions());
    m.put("min", s.min());
    m.put("max", s.max());
    m.put("shared", s.shared());
    m.put("entries", s.entries());
    return m;
  }

  /** 점수 계산식과 가중치(답에 근거로 함께 싣는다). */
  public static Map<String, Object> formula(DifficultyWeights w) {
    Map<String, Object> m = new LinkedHashMap<>();
    StringBuilder total = new StringBuilder("총점 = (");
    int sum = 0;
    for (Component c : Component.values()) {
      if (sum > 0) {
        total.append(" + ");
      }
      total.append(w.weight(c)).append("×").append(c.label());
      sum += w.weight(c);
    }
    total.append(") ÷ ").append(sum);
    m.put("total", total.toString());
    m.put("component", "구성 요소 = min(Σ 항목, 100), 항목 = min(개수 × 단위, 상한)");
    m.put("order", "현대화 순서 = 총점 낮은 순 → 의존성 낮은 순 → 진입점 id 순");
    m.put("settings", w.asMap());
    return m;
  }

  private static Map<String, Object> components(Map<Component, Integer> c) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (Component k : Component.values()) {
      m.put(k.key(), c.getOrDefault(k, 0));
    }
    return m;
  }

  private static <T> List<T> ordered(List<T> easyFirst, Order order) {
    if (order == Order.EASY_FIRST) {
      return easyFirst;
    }
    List<T> out = new ArrayList<>(easyFirst);
    java.util.Collections.reverse(out);
    return out;
  }
}
