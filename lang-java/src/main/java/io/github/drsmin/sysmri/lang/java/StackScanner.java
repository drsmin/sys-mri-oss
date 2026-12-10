package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 파일 하나에서 기술 스택 근거를 찾는다(FR-90~93, D-022). 빌드 파일·jar·web.xml 은 {@link BuildStack}·{@link JarStack} 이
 * 구조를 읽고, 나머지는 {@link StackCatalog} 의 줄·스크립트·파일 규칙을 적용한다. 다른 파일을 보지 않으므로 parse 단계에서 병렬로 돈다.
 */
final class StackScanner {

  /** {@code jquery-1.8.3.min.js} → (jquery, 1.8.3). 버전 없는 이름은 버전을 알 수 없으니 잡지 않는다. */
  static final Pattern VERSIONED_JS =
      Pattern.compile(
          "([A-Za-z][\\w]*(?:[.-][A-Za-z][\\w]*)*)[-.@]v?(\\d+(?:\\.\\d+)+)(?:[.-]min)?\\.js\\b");

  /** 머리 몇 줄만 보는 파일(압축된 JS 는 한 줄이 길다). */
  private static final int JS_HEAD_LINES = 20;

  private StackScanner() {}

  static List<StackFact> scan(SourceFile file) {
    String name = fileName(file.path());
    String lower = name.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".jar")) {
      return JarStack.scan(file);
    }
    StackCatalog catalog = StackCatalog.bundled();
    List<StackFact> out = new ArrayList<>(BuildStack.scan(file, name, catalog));
    String[] lines = file.content().split("\r?\n", -1);
    int limit = lower.endsWith(".js") ? Math.min(lines.length, JS_HEAD_LINES) : lines.length;
    lineRules(file, name, lines, limit, catalog, out);
    if (lower.endsWith(".jsp")
        || lower.endsWith(".html")
        || lower.endsWith(".htm")
        || lower.endsWith(".xml")) {
      scripts(file, lines, catalog, out);
    }
    if (lower.endsWith(".js")) {
      jsFileName(file, name, lines, catalog, out);
    }
    catalog
        .file(name)
        .ifPresent(
            l ->
                out.add(
                    new StackFact(
                        l.category(), l.name(), "-", file.path(), 1, name, "file", "", "", "")));
    return dedupe(out);
  }

  private static void lineRules(
      SourceFile file,
      String name,
      String[] lines,
      int limit,
      StackCatalog catalog,
      List<StackFact> out) {
    for (StackCatalog.LineRule rule : catalog.lineRules()) {
      if (!rule.appliesTo(name)) {
        continue;
      }
      for (int i = 0; i < limit; i++) {
        Matcher m = rule.regex().matcher(lines[i]);
        if (m.find()) {
          out.add(
              new StackFact(
                  rule.category(),
                  rule.name(),
                  version(rule.version(), m),
                  file.path(),
                  i + 1,
                  lines[i],
                  "line",
                  "",
                  "",
                  ""));
          break;
        }
      }
    }
  }

  private static String version(String spec, Matcher m) {
    if (!spec.equals("$1")) {
      return spec;
    }
    return m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : "-";
  }

  /** {@code <script src=".../jquery-1.8.3.min.js">} 같은 참조. 파일마다 라이브러리·버전당 첫 줄. */
  private static void scripts(
      SourceFile file, String[] lines, StackCatalog catalog, List<StackFact> out) {
    for (int i = 0; i < lines.length; i++) {
      if (!lines[i].contains(".js")) {
        continue;
      }
      Matcher m = VERSIONED_JS.matcher(lines[i]);
      while (m.find()) {
        Optional<StackCatalog.Label> l = catalog.script(m.group(1));
        if (l.isPresent()) {
          out.add(
              new StackFact(
                  l.get().category(),
                  l.get().name(),
                  m.group(2),
                  file.path(),
                  i + 1,
                  lines[i],
                  "script",
                  "npm:" + m.group(1).toLowerCase(Locale.ROOT),
                  "",
                  ""));
        }
      }
    }
  }

  /** 소스 트리에 든 라이브러리 파일 자체({@code js/jquery-1.8.3.min.js}). */
  private static void jsFileName(
      SourceFile file, String name, String[] lines, StackCatalog catalog, List<StackFact> out) {
    Matcher m = VERSIONED_JS.matcher(name);
    if (m.matches()) {
      catalog
          .script(m.group(1))
          .ifPresent(
              l ->
                  out.add(
                      new StackFact(
                          l.category(),
                          l.name(),
                          m.group(2),
                          file.path(),
                          1,
                          lines.length > 0 ? lines[0] : name,
                          "file",
                          "npm:" + m.group(1).toLowerCase(Locale.ROOT),
                          "",
                          "")));
    }
  }

  /**
   * 같은 위치의 같은 항목은 하나만(목록 순서 유지). 파일 안에서 같은 항목·버전은 첫 근거만. 합쳐진 근거의 패키지 좌표는 쉼표로 모은다 ({@code
   * ${spring.version}} 을 쓰는 spring-webmvc·spring-jdbc 는 한 근거, 좌표 둘). 범위(test 등)가 다르면 따로 둔다(D-094 —
   * BOM 끌어옴에서 test 범위를 빼려고).
   */
  static List<StackFact> dedupe(List<StackFact> facts) {
    Map<String, StackFact> seen = new LinkedHashMap<>();
    for (StackFact f : facts) {
      seen.merge(
          f.category() + "\t" + f.name() + "\t" + f.version() + "\t" + f.path() + "\t" + f.scope(),
          f,
          (a, b) -> a.withCoord(joinCoords(a.coord(), b.coord())));
    }
    return List.copyOf(seen.values());
  }

  private static String joinCoords(String a, String b) {
    LinkedHashSet<String> all = new LinkedHashSet<>();
    for (String c : (a + "," + b).split(",")) {
      if (!c.isBlank()) {
        all.add(c);
      }
    }
    return String.join(",", all);
  }

  static String fileName(String path) {
    return path.substring(path.lastIndexOf('/') + 1);
  }
}
