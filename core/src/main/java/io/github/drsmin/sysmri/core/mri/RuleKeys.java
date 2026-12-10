package io.github.drsmin.sysmri.core.mri;

import java.util.List;

/**
 * 튜닝 규칙 기준 키 검사(SQL D-102·에이전트 D-108 공용): {@code <접두>.<규칙>.level[.<갈래>]}·{@code .off}·경계 숫자·낱말 목록.
 *
 * @param prefix 키 접두({@code sql}·{@code agent})
 * @param label 오류 문구에 쓸 규칙 종류 이름
 * @param numbers 0 이상 숫자여야 하는 키(접두 뒤)
 * @param words 아무 문자열이나 되는 키(접두 뒤)
 * @param rules 규칙 id
 */
record RuleKeys(
    String prefix, String label, List<String> numbers, List<String> words, List<String> rules) {

  void check(String key, String value) {
    String rest = key.substring(prefix.length() + 1);
    if (numbers.contains(rest)) {
      number(key, value);
      return;
    }
    if (words.contains(rest)) {
      return;
    }
    String rule = null;
    for (String r : rules) {
      if (rest.startsWith(r + ".") && (rule == null || r.length() > rule.length())) {
        rule = r;
      }
    }
    if (rule == null) {
      throw new IllegalArgumentException(
          "모르는 " + label + " 규칙: " + key + " (있는 것: " + String.join(", ", rules) + ")");
    }
    field(key, rest.substring(rule.length() + 1), value);
  }

  private void field(String key, String field, String value) {
    if (field.equals("level") || field.startsWith("level.")) {
      if (!MriCriteria.LEVELS.contains(value)) {
        throw new IllegalArgumentException(
            key + " 는 " + String.join("·", MriCriteria.LEVELS) + " 중 하나여야 한다: " + value);
      }
    } else if (field.equals("off")) {
      if (!value.equals("true") && !value.equals("false")) {
        throw new IllegalArgumentException(key + " 는 true 또는 false: " + value);
      }
    } else {
      throw new IllegalArgumentException(
          "모르는 키: " + key + " (" + prefix + ".<규칙>.level·.level.<갈래>·.off)");
    }
  }

  private static void number(String key, String value) {
    double v;
    try {
      v = Double.parseDouble(value);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(key + " 는 숫자여야 한다: " + value, e);
    }
    if (v < 0) {
      throw new IllegalArgumentException(key + " 는 0 이상이어야 한다: " + value);
    }
  }
}
