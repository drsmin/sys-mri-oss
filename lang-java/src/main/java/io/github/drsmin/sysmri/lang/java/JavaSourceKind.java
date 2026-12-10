package io.github.drsmin.sysmri.lang.java;

import java.util.Locale;

/**
 * Java 플러그인이 맡는 파일 종류. 확장자로 판정하고, XML 은 뿌리 요소를 보고 {@link XmlFileParser} 가 다시 가른다. {@code STACK} 은
 * 그래프 구조 없이 기술 스택 근거만 찾는 파일(설정·빌드·jar·JS, D-022)이다.
 */
enum JavaSourceKind {
  JAVA,
  JSP,
  XML,
  SQL,
  STACK,
  /** crontab·배치 셸(D-121): 스케줄 사실만. */
  SCHED,
  OTHER;

  private static final java.util.List<String> STACK_SUFFIXES =
      java.util.List.of(
          ".properties",
          ".jar",
          ".gradle",
          ".gradle.kts",
          ".js",
          ".yml",
          ".yaml",
          ".html",
          ".htm",
          ".xfdl");

  /** 스케줄 파일(crontab·셸, D-121). */
  private static final java.util.List<String> SCHED_SUFFIXES =
      java.util.List.of(".cron", ".crontab", ".sh", ".ksh");

  static JavaSourceKind of(String fileName) {
    String name = fileName.toLowerCase(Locale.ROOT);
    if (name.endsWith(".java")) {
      return JAVA;
    }
    if (name.endsWith(".jsp") || name.endsWith(".jspf")) {
      return JSP;
    }
    if (name.endsWith(".xml")) {
      return XML;
    }
    if (name.endsWith(".sql")) {
      return SQL;
    }
    if (name.equals("crontab") || SCHED_SUFFIXES.stream().anyMatch(name::endsWith)) {
      return SCHED;
    }
    if (name.equals("package.json")
        || name.endsWith(".versions.toml")
        || STACK_SUFFIXES.stream().anyMatch(name::endsWith)) {
      return STACK;
    }
    return OTHER;
  }
}
