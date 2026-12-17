package io.github.drsmin.sysmri.app.cli;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 명령줄: {@code <명령> [위치 인자…] [--이름 값 | --플래그]}. 모르는 옵션은 오류. */
final class Args {

  private static final Set<String> FLAGS =
      Set.of(
          "json",
          "run",
          "help",
          "web",
          "build-check",
          "replace",
          "all",
          "central",
          "no-digest",
          "vuln-exceptions-writable",
          "branch-analysis",
          "fail-on-expiring",
          "fail-on-regress",
          "http",
          "auth-secure-cookie",
          "sso",
          "api",
          "sql-tuning",
          "no-sql-tuning",
          "fail-on-high",
          "fail-on-new",
          "no-json",
          "no-verify",
          "anonymize",
          "no-git",
          "include-build-dirs",
          "open");

  final String command;
  final List<String> positional = new ArrayList<>();
  private final Map<String, String> options = new HashMap<>();

  private Args(String command) {
    this.command = command;
  }

  static Args parse(String[] argv, Set<String> known) {
    Args a = new Args(argv.length == 0 ? "help" : argv[0]);
    for (int i = 1; i < argv.length; i++) {
      String s = argv[i];
      if (!s.startsWith("--")) {
        a.positional.add(s);
        continue;
      }
      String name = s.substring(2);
      if (!known.contains(name) && !FLAGS.contains(name)) {
        throw new CliException("모르는 옵션: " + s);
      }
      if (FLAGS.contains(name)) {
        a.options.put(name, "true");
      } else if (i + 1 < argv.length) {
        a.options.put(name, argv[++i]);
      } else {
        throw new CliException(s + " 에 값이 없다");
      }
    }
    a.options.computeIfPresent(
        "level", (k, v) -> LEVEL.getOrDefault(v.toLowerCase(Locale.ROOT), v));
    a.options.computeIfPresent("kind", (k, v) -> KIND.getOrDefault(v.toLowerCase(Locale.ROOT), v));
    return a;
  }

  /** 영어 판 거르기 값(D-151): 안에서는 한국어 값으로 거른다. */
  private static final java.util.Map<String, String> LEVEL =
      java.util.Map.of("high", "높음", "medium", "중간", "info", "참고", "low", "참고");

  private static final java.util.Map<String, String> KIND =
      java.util.Map.of("screen", "화면", "api", "API", "transaction", "거래코드", "batch", "배치");

  boolean flag(String name) {
    return options.containsKey(name);
  }

  String get(String name) {
    return options.get(name);
  }

  String get(String name, String fallback) {
    return options.getOrDefault(name, fallback);
  }

  int intValue(String name, int fallback) {
    String v = options.get(name);
    try {
      return v == null ? fallback : Integer.parseInt(v);
    } catch (NumberFormatException e) {
      throw new CliException("--" + name + " 는 정수: " + v, e);
    }
  }
}
