package io.github.drsmin.sysmri.core.stack;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 소스 문법 수준이 빌드 대상 Java 보다 높은가(D-082). 언어 플러그인이 남긴 {@code LANGUAGE/Java}(빌드 설정의 대상 버전)와 {@code
 * LANGUAGE/Java 문법 수준}(가장 높은 문법을 쓴 파일 하나)을 견준다. 대상은 그 파일을 품은 가장 깊은 빌드 파일 폴더의 것, 없으면 가장 낮은 것. 대상 값이
 * 숫자가 아니면({@code ${java.version}} 를 못 푼 것 등) 견주지 않는다.
 *
 * @param syntax 문법 수준(예 {@code 8})
 * @param syntaxAt 그 문법을 쓴 파일:줄
 * @param target 빌드 대상(예 {@code 1.6})
 * @param targetAt 대상 근거 파일:줄
 */
public record SyntaxCheck(String syntax, String syntaxAt, String target, String targetAt) {

  /** 대상 버전 항목 이름. */
  public static final String TARGET = "Java";

  /** 문법 수준 항목 이름. */
  public static final String SYNTAX = "Java 문법 수준";

  /** 한 줄 경고. */
  public String message() {
    return "소스 문법 Java "
        + syntax
        + "("
        + syntaxAt
        + ")이 빌드 대상 Java "
        + target
        + "("
        + targetAt
        + ")보다 높다 — 그 대상으로는 컴파일되지 않는다(빌드 설정이나 소스를 확인)";
  }

  /** 문법이 대상보다 높으면 그 내용. */
  static Optional<SyntaxCheck> of(List<StackItem> items) {
    StackItem syn = find(items, SYNTAX);
    StackItem tgt = find(items, TARGET);
    if (syn == null || tgt == null || syn.evidence().isEmpty()) {
      return Optional.empty();
    }
    StackEvidence s = syn.evidence().get(0);
    int level = level(s.version());
    String file = s.location().replaceFirst(":\\d+$", "");
    Optional<StackEvidence> t =
        tgt.evidence().stream()
            .filter(e -> level(e.version()) > 0)
            .max(
                Comparator.comparingInt((StackEvidence e) -> depth(dir(e.location()), file))
                    .thenComparing(e -> -level(e.version())));
    if (level <= 0 || t.isEmpty() || level <= level(t.get().version())) {
      return Optional.empty();
    }
    return Optional.of(
        new SyntaxCheck(s.version(), s.location(), t.get().version(), t.get().location()));
  }

  private static StackItem find(List<StackItem> items, String name) {
    return items.stream()
        .filter(i -> i.category().equals("LANGUAGE") && i.name().equals(name))
        .findFirst()
        .orElse(null);
  }

  /** {@code 1.6}→6, {@code 11}→11, 숫자가 아니면 0. */
  static int level(String v) {
    String x = v == null ? "" : v.strip();
    if (x.startsWith("1.")) {
      x = x.substring(2);
    }
    int dot = x.indexOf('.');
    if (dot > 0) {
      x = x.substring(0, dot);
    }
    try {
      return Integer.parseInt(x);
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static String dir(String location) {
    String f = location.replaceFirst(":\\d+$", "");
    int slash = f.lastIndexOf('/');
    return slash < 0 ? "" : f.substring(0, slash + 1);
  }

  /** 빌드 파일 폴더가 소스 파일을 품으면 그 깊이(+1), 아니면 0. */
  private static int depth(String dir, String file) {
    return file.startsWith(dir) ? dir.length() + 1 : 0;
  }
}
