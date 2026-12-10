package io.github.drsmin.sysmri.core.size;

import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 규모 측정 기준(D-128). 결과서 기준 파일의 {@code size.*} 키(기본값은 core 자원 {@code default.criteria}).
 *
 * <ul>
 *   <li>{@code fp.weight.ilf|eif|ei|eo|eq} — 간이법(평균 복잡도) 가중치. 기본은 SW사업 대가산정 가이드 7.5·5.4·4.0·5.2·3.9
 *   <li>{@code fp.price} — 기능점수당 단가(원), {@code fp.price.basis} — 단가 근거 문구
 *   <li>{@code fp.adjust} — 보정계수 곱(규모·연계 복잡성·성능·운영환경·보안). 1 이면 "보정 전"
 *   <li>{@code fp.nodata} — 테이블에 닿지 않는 처리: {@code skip}(빼기, 기본)·{@code eq}(외부 조회로 세기)
 *   <li>{@code fp.eo.words} — 이름·경로에 이 낱말이 있으면 외부 출력(EO)으로 본다(정규식)
 * </ul>
 *
 * @param values {@code size.} 뒤 키 → 값
 */
public record SizeConfig(Map<String, String> values) {

  public SizeConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  public static SizeConfig defaults() {
    return of(io.github.drsmin.sysmri.core.mri.MriCriteria.defaults());
  }

  /** 결과서 기준의 {@code size.*} 키. */
  public static SizeConfig of(io.github.drsmin.sysmri.core.mri.MriCriteria k) {
    return new SizeConfig(k.prefixed("size."));
  }

  private double number(String key, double dflt) {
    String v = values.get(key);
    return v == null || v.isBlank() ? dflt : Double.parseDouble(v.trim().replace(",", ""));
  }

  /** 기능 유형의 가중치. */
  public double weight(SizeFp.Type t) {
    return number("fp.weight." + t.name().toLowerCase(java.util.Locale.ROOT), t.weight());
  }

  public long price() {
    return Math.round(number("fp.price", 605_784));
  }

  public String priceBasis() {
    return values.getOrDefault("fp.price.basis", "SW사업 대가산정 가이드 기능점수 단가");
  }

  public double adjust() {
    return number("fp.adjust", 1.0);
  }

  public boolean nodataAsEq() {
    return "eq".equalsIgnoreCase(values.getOrDefault("fp.nodata", "skip").trim());
  }

  public Pattern eoWords() {
    String w =
        values.getOrDefault(
            "fp.eo.words",
            "(?i)excel|xls|csv|download|export|print|report|pdf|stat|summary|통계|출력|엑셀|다운로드|보고서|집계");
    return Pattern.compile(w);
  }

  /** 기준 파일의 {@code size.} 뒤 키 검사. 틀리면 IllegalArgumentException. */
  public static void checkKey(String rest, String value) {
    String v = value == null ? "" : value.trim();
    switch (rest) {
      case "fp.weight.ilf",
          "fp.weight.eif",
          "fp.weight.ei",
          "fp.weight.eo",
          "fp.weight.eq",
          "fp.price",
          "fp.adjust" -> {
        try {
          if (Double.parseDouble(v.replace(",", "")) < 0) {
            throw new NumberFormatException();
          }
        } catch (NumberFormatException e) {
          throw new IllegalArgumentException("규모 기준 size." + rest + " 는 0 이상 수: " + value);
        }
      }
      case "fp.price.basis" -> {}
      case "fp.nodata" -> {
        if (!v.equals("skip") && !v.equals("eq")) {
          throw new IllegalArgumentException("규모 기준 size.fp.nodata 는 skip·eq: " + value);
        }
      }
      case "fp.eo.words" -> {
        try {
          Pattern.compile(v);
        } catch (java.util.regex.PatternSyntaxException e) {
          throw new IllegalArgumentException("규모 기준 size.fp.eo.words 정규식이 틀렸다: " + value);
        }
      }
      default -> throw new IllegalArgumentException("모르는 규모 기준 키: size." + rest);
    }
  }
}
