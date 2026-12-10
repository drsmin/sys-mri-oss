package io.github.drsmin.sysmri.core.quality;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 코드 품질 점검 기준(D-123). 결과서 기준 파일의 {@code quality.*} 키(기본값은 core 자원 {@code default.criteria}).
 *
 * <ul>
 *   <li>{@code <규칙>.level}·{@code .level.<갈래>}·{@code .off}
 *   <li>{@code class.lines}·{@code class.methods}·{@code file.lines}·{@code method.lines}·{@code
 *       complexity}·{@code complexity.very}·{@code params}·{@code dup.lines}·{@code
 *       test.ratio.min}·{@code coverage.min}
 * </ul>
 *
 * @param values {@code quality.} 뒤 키 → 값
 */
public record QualityConfig(Map<String, String> values) {

  public static final List<String> NUMBERS =
      List.of(
          "class.lines",
          "class.methods",
          "file.lines",
          "method.lines",
          "complexity",
          "complexity.very",
          "params",
          "dup.lines",
          "test.ratio.min",
          "coverage.min");

  public QualityConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  public static QualityConfig defaults() {
    return of(io.github.drsmin.sysmri.core.mri.MriCriteria.defaults());
  }

  /** 결과서 기준의 {@code quality.*} 키. */
  public static QualityConfig of(io.github.drsmin.sysmri.core.mri.MriCriteria k) {
    return new QualityConfig(k.prefixed("quality."));
  }

  public String level(QualityRule rule, String variant) {
    String p = rule.id() + ".level";
    if (variant != null && !variant.isEmpty() && values.containsKey(p + "." + variant)) {
      return values.get(p + "." + variant);
    }
    String v = values.get(p);
    if (v == null) {
      throw new IllegalArgumentException("기준에 코드 품질 규칙 중요도가 없다: quality." + p);
    }
    return v;
  }

  public boolean off(QualityRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }

  private double number(String key, double dflt) {
    String v = values.get(key);
    return v == null || v.isBlank() ? dflt : Double.parseDouble(v.trim());
  }

  public int classLines() {
    return (int) number("class.lines", 1000);
  }

  public int classMethods() {
    return (int) number("class.methods", 40);
  }

  public int fileLines() {
    return (int) number("file.lines", 1000);
  }

  public int methodLines() {
    return (int) number("method.lines", 80);
  }

  public int complexity() {
    return (int) number("complexity", 15);
  }

  public int complexityVery() {
    return (int) number("complexity.very", 30);
  }

  public int params() {
    return (int) number("params", 7);
  }

  /** 중복으로 볼 최소 의미 줄(분석 때 실은 {@link QualityDup#MIN} 보다 작게 줘도 그만큼만 보인다). */
  public int dupLines() {
    return Math.max(QualityDup.MIN, (int) number("dup.lines", 12));
  }

  public double testRatioMin() {
    return number("test.ratio.min", 0.1);
  }

  public double coverageMin() {
    return number("coverage.min", 0.5);
  }
}
