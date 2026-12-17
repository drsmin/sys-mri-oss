package io.github.drsmin.sysmri.core.contrib;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 담당자·지식 분포 기준(D-127). 결과서 기준 파일의 {@code contrib.*} 키(기본값은 core 자원 {@code default.criteria}).
 *
 * @param values {@code contrib.} 뒤 키 → 값
 */
public record ContribConfig(Map<String, String> values) {

  public static final List<String> NUMBERS =
      List.of(
          "active.days",
          "churn.days",
          "churn.min",
          "churn.top",
          "complexity",
          "scatter.authors",
          "scatter.share",
          "single.share",
          "gone.share",
          "unit.lines",
          "bus.min",
          "short.share",
          "bulk.files",
          "bulk.lines",
          "bulk.keyword.files");

  /** 글자 값 키(정규식·참거짓). */
  public static final List<String> WORDS =
      List.of("bulk.words", "bots", "skip.paths", "anonymize", "ai.tools");

  public ContribConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  public static ContribConfig defaults() {
    return of(io.github.drsmin.sysmri.core.mri.MriCriteria.defaults());
  }

  public static ContribConfig of(io.github.drsmin.sysmri.core.mri.MriCriteria k) {
    return new ContribConfig(k.prefixed("contrib."));
  }

  /** 값 하나를 바꾼 사본(CLI {@code --anonymize} 등). */
  public ContribConfig with(String key, String value) {
    Map<String, String> m = new TreeMap<>(values);
    m.put(key, value);
    return new ContribConfig(m);
  }

  public String level(ContribRule rule, String variant) {
    String p = rule.id() + ".level";
    if (variant != null && !variant.isEmpty() && values.containsKey(p + "." + variant)) {
      return values.get(p + "." + variant);
    }
    String v = values.get(p);
    if (v == null) {
      throw new IllegalArgumentException("기준에 담당자·지식 분포 규칙 중요도가 없다: contrib." + p);
    }
    return v;
  }

  public boolean off(ContribRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }

  double number(String key, double dflt) {
    String v = values.get(key);
    return v == null || v.isBlank() ? dflt : Double.parseDouble(v.trim());
  }

  /** 이 날수 안에 커밋했으면 활동 중. */
  public int activeDays() {
    return (int) number("active.days", 180);
  }

  public int churnDays() {
    return (int) number("churn.days", 365);
  }

  public int churnMin() {
    return (int) number("churn.min", 10);
  }

  public double churnTop() {
    return number("churn.top", 0.1);
  }

  public int complexity() {
    return (int) number("complexity", 15);
  }

  public int scatterAuthors() {
    return (int) number("scatter.authors", 5);
  }

  public double scatterShare() {
    return number("scatter.share", 0.3);
  }

  public double singleShare() {
    return number("single.share", 0.8);
  }

  public double goneShare() {
    return number("gone.share", 0.5);
  }

  public int unitLines() {
    return (int) number("unit.lines", 300);
  }

  public int busMin() {
    return (int) number("bus.min", 2);
  }

  public double shortShare() {
    return number("short.share", 0.5);
  }

  public int bulkFiles() {
    return (int) number("bulk.files", 200);
  }

  public int bulkLines() {
    return (int) number("bulk.lines", 20000);
  }

  public int bulkKeywordFiles() {
    return (int) number("bulk.keyword.files", 20);
  }

  /** 대량·포맷 커밋으로 볼 제목 낱말(정규식, 대소문자 무시). */
  public Pattern bulkWords() {
    return Pattern.compile(values.getOrDefault("bulk.words", "^$"), Pattern.CASE_INSENSITIVE);
  }

  /** 사람이 아닌 계정(정규식, 이름·메일에 맞춤). */
  public Pattern bots() {
    return Pattern.compile(values.getOrDefault("bots", "^$"), Pattern.CASE_INSENSITIVE);
  }

  /** AI 도우미 목록 {@code 이름:정규식; …}(D-154). */
  public String aiTools() {
    return values.getOrDefault("ai.tools", "");
  }

  /** 뺄 파일 경로(정규식: 생성 코드·외부 라이브러리·잠금 파일·압축 JS 등). */
  public Pattern skipPaths() {
    return Pattern.compile(values.getOrDefault("skip.paths", "^$"));
  }

  /** 사람 이름 대신 "개발자 A" 로. */
  public boolean anonymize() {
    return Boolean.parseBoolean(values.get("anonymize"));
  }
}
