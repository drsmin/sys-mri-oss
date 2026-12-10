package io.github.drsmin.sysmri.core.tuning;

import java.util.Map;
import java.util.TreeMap;

/**
 * 규칙 중요도·끄기·실측 경계(D-102). 결과서 기준 파일의 {@code sql.*} 키에서 만든다(기본값은 core 자원 {@code default.criteria}
 * 하나뿐 — 여기에 숫자를 따로 두지 않는다).
 *
 * @param values {@code sql.} 뒤 키 → 값({@code <규칙>.level}·{@code <규칙>.level.<갈래>}·{@code
 *     <규칙>.off}·{@code slow.ms}·{@code scan.rows}·{@code scan.ratio})
 */
public record SqlTuningConfig(Map<String, String> values) {

  public SqlTuningConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  /** 규칙 중요도(갈래가 있으면 갈래 값, 없으면 규칙 값). */
  public String level(SqlRule rule, String variant) {
    if (variant != null) {
      String v = values.get(rule.id() + ".level." + variant);
      if (v != null) {
        return v;
      }
    }
    String v = values.get(rule.id() + ".level");
    if (v == null) {
      throw new IllegalArgumentException("기준에 SQL 규칙 중요도가 없다: sql." + rule.id() + ".level");
    }
    return v;
  }

  public boolean off(SqlRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }

  /** 실측 평균이 이 값(ms) 이상이면 느린 SQL. */
  public double slowMs() {
    return Double.parseDouble(values.getOrDefault("slow.ms", "1000"));
  }

  /** 읽은 행이 이 값 이상이고 … */
  public double scanRows() {
    return Double.parseDouble(values.getOrDefault("scan.rows", "10000"));
  }

  /** … 돌려준 행의 이 배 이상이면 전체 스캔 추정. */
  public double scanRatio() {
    return Double.parseDouble(values.getOrDefault("scan.ratio", "100"));
  }
}
