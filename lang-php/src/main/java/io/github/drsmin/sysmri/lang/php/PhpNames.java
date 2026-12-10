package io.github.drsmin.sysmri.lang.php;

import java.util.Locale;

/** 이름 규칙(D-142): Eloquent 기본 테이블 이름(클래스 snake_case 복수형)·Doctrine 기본(snake_case). */
final class PhpNames {

  private PhpNames() {}

  /** {@code BlogPost} → {@code blog_post}. */
  static String snake(String s) {
    return s.replaceAll("([a-z0-9])([A-Z])", "$1_$2")
        .replaceAll("([A-Z]+)([A-Z][a-z])", "$1_$2")
        .toLowerCase(Locale.ROOT);
  }

  /** 영어 복수형 간이 규칙(Laravel Str::plural 의 흔한 경우). */
  static String plural(String s) {
    String l = s.toLowerCase(Locale.ROOT);
    if (l.endsWith("person")) {
      return s.substring(0, s.length() - 6) + "people";
    }
    if (l.endsWith("child")) {
      return s + "ren";
    }
    if (l.matches(".*[^aeiou]y$")) {
      return s.substring(0, s.length() - 1) + "ies";
    }
    if (l.matches(".*(s|x|z|ch|sh)$")) {
      return s + "es";
    }
    return s + "s";
  }
}
