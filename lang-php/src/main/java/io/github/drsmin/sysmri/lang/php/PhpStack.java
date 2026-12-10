package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Composer 의존성 → 기술 스택 근거(D-142). {@code composer.json} 의 {@code require}(범위라 버전은 모름 {@code -}, 단
 * 정확히 고정한 것만)와 {@code composer.lock} 의 {@code packages}(정확한 판). 개발용({@code require-dev}·{@code
 * packages-dev})은 운영에 안 실리니 뺀다. 패키지 좌표는 {@code Packagist:<vendor/package>} 라 OSV Packagist 공지와 맞는다.
 * {@code "php": "^8.1"} 은 PHP 판 근거.
 */
final class PhpStack {

  /**
   * 근거 하나.
   *
   * @param category 분류
   * @param name 이름
   * @param version 버전({@code -} = 모름)
   * @param location 경로:줄
   * @param snippet 그 줄
   * @param basis composer·composer-lock·syntax
   * @param coord 패키지 좌표(없으면 빈 값)
   */
  record Fact(
      String category,
      String name,
      String version,
      String location,
      String snippet,
      String basis,
      String coord) {

    String nodeId() {
      return PhpLinker.LANGUAGE
          + ":stack:"
          + category
          + ":"
          + name
          + "@"
          + version
          + "@"
          + location;
    }

    CodeNode toNode() {
      Map<String, String> a = new LinkedHashMap<>();
      a.put(TechStack.CATEGORY, category);
      a.put(TechStack.NAME, name);
      a.put(TechStack.VERSION, version);
      a.put(TechStack.SNIPPET, snippet.length() > 160 ? snippet.substring(0, 160) + "…" : snippet);
      a.put(TechStack.BASIS, basis);
      if (!coord.isEmpty()) {
        a.put(TechStack.COORD, coord);
      }
      String label = version.equals("-") ? name : name + " " + version;
      return new CodeNode(nodeId(), NodeKind.CONTAINER, PhpLinker.LANGUAGE, label, location, a);
    }
  }

  private static final Pattern EXACT = Pattern.compile("^v?(\\d+\\.\\d+\\.\\d+[\\w.+-]*)$");
  private static final Pattern MAJOR_MINOR = Pattern.compile("(\\d+)(?:\\.(\\d+))?");
  private static final List<String[]> CATALOG = catalog();

  private PhpStack() {}

  static boolean isStackFile(String lowerName) {
    return lowerName.equals("composer.json") || lowerName.equals("composer.lock");
  }

  static List<Fact> scan(SourceFile f) {
    List<Fact> out = new ArrayList<>();
    PhpJson j = PhpJson.withLines(f.content());
    Map<String, Object> root = PhpJson.obj(j.root);
    if (root == null) {
      return out;
    }
    if (f.path().toLowerCase(Locale.ROOT).endsWith("composer.lock")) {
      lock(f, j, root, out);
    } else {
      json(f, j, root, out);
    }
    return out;
  }

  private static void json(SourceFile f, PhpJson j, Map<String, Object> root, List<Fact> out) {
    Map<String, Object> req = PhpJson.obj(root.get("require"));
    if (req == null) {
      return;
    }
    for (Map.Entry<String, Object> e : req.entrySet()) {
      String name = e.getKey().toLowerCase(Locale.ROOT);
      String spec = PhpJson.str(e.getValue());
      int line = j.lines.getOrDefault("require/" + e.getKey(), 1);
      String snippet = "\"" + e.getKey() + "\": \"" + spec + "\"";
      if (name.equals("php")) {
        php(f, line, spec == null ? "" : spec, out);
      } else if (name.contains("/")) {
        Matcher m = EXACT.matcher(spec == null ? "" : spec.strip());
        out.add(pkg(f, line, name, m.matches() ? m.group(1) : "-", snippet, "composer"));
      }
    }
  }

  private static void lock(SourceFile f, PhpJson j, Map<String, Object> root, List<Fact> out) {
    Object pkgs = root.get("packages");
    if (!(pkgs instanceof List<?> list)) {
      return;
    }
    for (int i = 0; i < list.size(); i++) {
      Map<String, Object> p = PhpJson.obj(list.get(i));
      String name = p == null ? null : PhpJson.str(p.get("name"));
      String version = p == null ? null : PhpJson.str(p.get("version"));
      if (name == null || version == null) {
        continue;
      }
      Matcher m = EXACT.matcher(version.strip());
      int line = j.lines.getOrDefault("packages/" + i + "/name", 1);
      out.add(
          pkg(
              f,
              line,
              name.toLowerCase(Locale.ROOT),
              m.matches() ? m.group(1) : "-",
              name + " " + version,
              "composer-lock"));
    }
  }

  private static Fact pkg(
      SourceFile f, int line, String name, String version, String snippet, String basis) {
    String[] hit = classify(name);
    return new Fact(hit[0], hit[1], version, f.location(line), snippet, basis, "Packagist:" + name);
  }

  /** {@code ^8.1}·{@code >=7.4}·{@code ~8.2.0} → 가장 낮은 판의 주.부. */
  private static void php(SourceFile f, int line, String spec, List<Fact> out) {
    Matcher m = MAJOR_MINOR.matcher(spec);
    if (m.find()) {
      String v = m.group(2) == null ? m.group(1) : m.group(1) + "." + m.group(2);
      out.add(
          new Fact(
              "LANGUAGE", "PHP", v, f.location(line), "\"php\": \"" + spec + "\"", "composer", ""));
    }
  }

  static String[] classify(String name) {
    for (String[] c : CATALOG) {
      if (c[0].endsWith("*")
          ? name.startsWith(c[0].substring(0, c[0].length() - 1))
          : c[0].equals(name)) {
        return new String[] {c[1], c[2].replace("{pkg}", name)};
      }
    }
    return new String[] {"LIBRARY", name};
  }

  private static List<String[]> catalog() {
    List<String[]> out = new ArrayList<>();
    try (InputStream in = PhpStack.class.getResourceAsStream("/META-INF/sysmri/php-stack.tsv")) {
      if (in == null) {
        return out;
      }
      for (String l : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
        String[] c = l.split("\t");
        if (!l.startsWith("#") && c.length >= 3) {
          out.add(new String[] {c[0].strip(), c[1].strip(), c[2].strip()});
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return List.copyOf(out);
  }
}
