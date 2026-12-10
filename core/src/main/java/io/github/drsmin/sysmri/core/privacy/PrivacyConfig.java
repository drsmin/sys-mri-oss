package io.github.drsmin.sysmri.core.privacy;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 개인정보 흐름 점검 기준(D-120). 결과서 기준 파일의 {@code privacy.*} 키에서 만든다(기본값은 core 자원 {@code
 * default.criteria}).
 *
 * <ul>
 *   <li>{@code <규칙>.level}·{@code .level.<갈래>}·{@code .level.<종류>}·{@code
 *       .level.<분류>}(unique·finance·general)·{@code .off}
 *   <li>{@code name.<종류>} 이름 정규식 더하기 · {@code column.<테이블>.<컬럼>} = 종류 또는 {@code none}(사전 판정 덮어쓰기)
 *   <li>{@code mask}·{@code crypto} 사내 마스킹·암호화 함수 이름 정규식 더하기 · {@code cipher.len} 암호문으로 보는 최소 컬럼 길이
 * </ul>
 *
 * @param values {@code privacy.} 뒤 키 → 값
 */
public record PrivacyConfig(Map<String, String> values) {

  /** 이름 정규식 없이 숫자·낱말로 받는 키. */
  public static final List<String> NUMBERS = List.of("cipher.len");

  public static final List<String> WORDS = List.of("mask", "crypto");

  /** 기준 파일에 기본값 없이 쓸 수 있는 키 머리. */
  public static final String COLUMN = "column.";

  public PrivacyConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  /** 기본 기준(시험·기준 없는 호출용). */
  public static PrivacyConfig defaults() {
    return io.github.drsmin.sysmri.core.mri.MriCriteria.defaults().privacy();
  }

  /** 중요도: 갈래 → 종류 → 분류 → 규칙 순으로 처음 있는 값. */
  public String level(PrivacyRule rule, PiiKind kind, String variant) {
    String p = rule.id() + ".level";
    if (variant != null && !variant.isEmpty() && values.containsKey(p + "." + variant)) {
      return values.get(p + "." + variant);
    }
    if (kind != null) {
      if (values.containsKey(p + "." + kind.id())) {
        return values.get(p + "." + kind.id());
      }
      String c = p + "." + category(kind.category());
      if (values.containsKey(c)) {
        return values.get(c);
      }
    }
    String v = values.get(p);
    if (v == null) {
      throw new IllegalArgumentException("기준에 개인정보 규칙 중요도가 없다: privacy." + p);
    }
    return v;
  }

  static String category(PiiKind.Category c) {
    return switch (c) {
      case UNIQUE -> "unique";
      case FINANCE -> "finance";
      case GENERAL -> "general";
    };
  }

  public boolean off(PrivacyRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }

  /** 기준 파일의 이름 정규식을 더한 사전. */
  public PiiDict dict() {
    Map<PiiKind, String> m = new EnumMap<>(PiiKind.class);
    for (PiiKind k : PiiKind.values()) {
      String v = values.get("name." + k.id());
      if (v != null && !v.isBlank()) {
        m.put(k, v);
      }
    }
    return m.isEmpty() ? PiiDict.DEFAULT : new PiiDict(m);
  }

  /** {@code 테이블.컬럼}(대문자) → 종류 id 또는 none. */
  public Map<String, String> columns() {
    Map<String, String> m = new TreeMap<>();
    values.forEach(
        (k, v) -> {
          if (k.startsWith(COLUMN)) {
            m.put(k.substring(COLUMN.length()).toUpperCase(Locale.ROOT), v.trim());
          }
        });
    return m;
  }

  /** 사내 마스킹 함수 이름(비면 null). */
  public Pattern mask() {
    return regex("mask");
  }

  /** 사내 암호화 함수 이름(비면 null). */
  public Pattern crypto() {
    return regex("crypto");
  }

  private Pattern regex(String key) {
    String v = values.get(key);
    return v == null || v.isBlank() ? null : Pattern.compile(v.trim());
  }

  /** 암호문으로 보는 최소 컬럼 길이. */
  public int cipherLen() {
    return (int) Double.parseDouble(values.getOrDefault("cipher.len", "24"));
  }

  /** 기준 파일 한 줄 검사({@code name.*}·{@code column.*}). 그 밖 키는 null 을 돌려 규칙 키 검사로 넘긴다. */
  public static Boolean checkKey(String rest, String value) {
    if (rest.startsWith("name.")) {
      PiiKind.of(rest.substring("name.".length()));
      if (!value.isBlank()) {
        Pattern.compile(value.trim());
      }
      return true;
    }
    if (rest.startsWith(COLUMN)) {
      String col = rest.substring(COLUMN.length());
      if (col.indexOf('.') <= 0 || col.endsWith(".")) {
        throw new IllegalArgumentException("privacy.column.<테이블>.<컬럼> 꼴이어야 한다: privacy." + rest);
      }
      if (!value.trim().equals("none")) {
        PiiKind.of(value.trim());
      }
      return true;
    }
    if (WORDS.contains(rest)) {
      if (!value.isBlank()) {
        Pattern.compile(value.trim());
      }
      return true;
    }
    return null;
  }
}
