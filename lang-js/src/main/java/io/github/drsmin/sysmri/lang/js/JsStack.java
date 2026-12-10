package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * npm 의존성·버전 파일 → 기술 스택 근거(D-111). package.json(dependencies·devDependencies·engines.node)·잠금 파일
 * (package-lock.json v1~v3·npm-shrinkwrap.json·yarn.lock v1·berry·pnpm-lock.yaml v5~v9)·{@code
 * .nvmrc}·{@code .node-version}. 좌표는 {@code npm:<이름>} 이라 OSV npm 공지와 맞는다. 버전은 정확히 고정한 것({@code
 * 1.2.3}·잠금 파일)만 적고 범위({@code ^1.2})는 모름({@code -}) — 추정 버전으로 CVE 를 맞추지 않는다(D-107 과 같은 원칙).
 */
final class JsStack {

  /**
   * 근거 하나.
   *
   * @param category 분류
   * @param name 이름
   * @param version 버전({@code -} = 모름)
   * @param location 경로:줄
   * @param snippet 그 줄
   * @param basis 근거 종류(package.json·lock·node-version·code)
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
      return JsLinker.LANGUAGE + ":stack:" + category + ":" + name + "@" + version + "@" + location;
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
      return new CodeNode(nodeId(), NodeKind.CONTAINER, JsLinker.LANGUAGE, label, location, a);
    }
  }

  /**
   * package.json 요지(연결 단계가 쓴다).
   *
   * @param dir 폴더(루트면 빈 값)
   * @param name 패키지 이름(없으면 빈 값)
   * @param deps 의존성 이름 전부
   */
  record Pkg(String dir, String name, Set<String> deps) {}

  private static final Pattern EXACT = Pattern.compile("^v?(\\d+\\.\\d+\\.\\d+[\\w.+-]*)$");
  private static final Pattern MAJOR_MINOR = Pattern.compile("(\\d+)(?:\\.(\\d+))?");
  private static final List<String[]> CATALOG = catalog();

  private JsStack() {}

  /** 스택 파일인가(이름만 본다). */
  static boolean isStackFile(String name) {
    String n = name.toLowerCase(Locale.ROOT);
    return Set.of(
            "package.json",
            "package-lock.json",
            "npm-shrinkwrap.json",
            "yarn.lock",
            "pnpm-lock.yaml",
            ".nvmrc",
            ".node-version")
        .contains(n);
  }

  /** 파일 하나의 근거. */
  static List<Fact> scan(SourceFile f) {
    String name = f.path().substring(f.path().lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    List<Fact> out = new ArrayList<>();
    switch (name) {
      case "package.json" -> packageJson(f, out);
      case "package-lock.json", "npm-shrinkwrap.json" -> npmLock(f, out);
      case "yarn.lock" -> yarnLock(f, out);
      case "pnpm-lock.yaml" -> pnpmLock(f, out);
      case ".nvmrc", ".node-version" -> node(f, 1, f.content().strip(), "node-version", out);
      default -> {}
    }
    return out;
  }

  /** package.json 요지. 아니면 null. */
  static Pkg pkg(SourceFile f) {
    if (!f.path().endsWith("package.json")) {
      return null;
    }
    Map<String, Object> root = JsJson.obj(JsJson.parse(f.content()));
    Set<String> deps = new HashSet<>();
    for (String k : List.of("dependencies", "devDependencies", "peerDependencies")) {
      deps.addAll(JsJson.obj(root.get(k)).keySet());
    }
    String dir = f.path().contains("/") ? f.path().substring(0, f.path().lastIndexOf('/')) : "";
    String n = JsJson.str(root.get("name"));
    return new Pkg(dir, n == null ? "" : n, Set.copyOf(deps));
  }

  private static void packageJson(SourceFile f, List<Fact> out) {
    JsJson j = JsJson.withLines(f.content());
    Map<String, Object> root = JsJson.obj(j.root);
    for (String sect : List.of("dependencies", "devDependencies")) {
      JsJson.obj(root.get(sect))
          .forEach(
              (k, v) -> {
                String spec = JsJson.str(v);
                if (spec == null
                    || spec.startsWith("workspace:")
                    || spec.startsWith("file:")
                    || spec.startsWith("link:")) {
                  return;
                }
                Matcher m = EXACT.matcher(spec.strip());
                String ver = m.matches() ? m.group(1) : "-";
                int line = j.lines.getOrDefault(sect + "/" + k, 1);
                out.add(
                    pkgFact(f, line, k, ver, "\"" + k + "\": \"" + spec + "\"", "package.json"));
              });
    }
    String engine = JsJson.str(JsJson.obj(root.get("engines")).get("node"));
    if (engine != null) {
      node(f, j.lines.getOrDefault("engines/node", 1), engine, "package.json", out);
    }
  }

  private static Fact pkgFact(
      SourceFile f, int line, String name, String version, String snippet, String basis) {
    String[] hit = classify(name);
    return new Fact(hit[0], hit[1], version, f.location(line), snippet, basis, "npm:" + name);
  }

  private static void npmLock(SourceFile f, List<Fact> out) {
    JsJson j = JsJson.withLines(f.content());
    Map<String, Object> root = JsJson.obj(j.root);
    Set<String> seen = new HashSet<>();
    Map<String, Object> packages = JsJson.obj(root.get("packages"));
    if (!packages.isEmpty()) {
      packages.forEach(
          (k, v) -> {
            int at = k.lastIndexOf("node_modules/");
            if (at < 0) {
              return;
            }
            String name = k.substring(at + "node_modules/".length());
            String ver = JsJson.str(JsJson.obj(v).get("version"));
            if (ver != null && seen.add(name + "@" + ver)) {
              int line = j.lines.getOrDefault("packages/" + k, 1);
              out.add(pkgFact(f, line, name, ver, name + "@" + ver, "lock"));
            }
          });
      return;
    }
    v1(f, j, JsJson.obj(root.get("dependencies")), "dependencies", seen, out);
  }

  private static void v1(
      SourceFile f,
      JsJson j,
      Map<String, Object> deps,
      String at,
      Set<String> seen,
      List<Fact> out) {
    deps.forEach(
        (k, v) -> {
          Map<String, Object> o = JsJson.obj(v);
          String ver = JsJson.str(o.get("version"));
          String path = at + "/" + k;
          if (ver != null && EXACT.matcher(ver).matches() && seen.add(k + "@" + ver)) {
            out.add(pkgFact(f, j.lines.getOrDefault(path, 1), k, ver, k + "@" + ver, "lock"));
          }
          v1(f, j, JsJson.obj(o.get("dependencies")), path + "/dependencies", seen, out);
        });
  }

  /** yarn.lock v1({@code version "1.2.3"})·berry({@code version: 1.2.3}). */
  private static void yarnLock(SourceFile f, List<Fact> out) {
    String[] lines = f.content().split("\n", -1);
    Set<String> seen = new HashSet<>();
    String name = null;
    int at = 0;
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i];
      if (!l.isEmpty()
          && !Character.isWhitespace(l.charAt(0))
          && l.strip().endsWith(":")
          && !l.startsWith("#")
          && !l.startsWith("__metadata")) {
        String first = l.substring(0, l.length() - 1).split(",")[0].strip().replace("\"", "");
        int cut = first.indexOf('@', 1);
        name = cut > 0 ? first.substring(0, cut) : null;
        at = i;
      } else if (name != null && l.strip().startsWith("version")) {
        String v =
            l.strip().substring("version".length()).replace(":", "").replace("\"", "").strip();
        if (EXACT.matcher(v).matches() && seen.add(name + "@" + v)) {
          out.add(pkgFact(f, at + 1, name, v, name + "@" + v, "lock"));
        }
        name = null;
      }
    }
  }

  /**
   * pnpm-lock.yaml {@code packages:} 아래 열쇠({@code /a@1.2.3:}·{@code a@1.2.3(peer):}·v5 {@code
   * /a/1.2.3:}).
   */
  private static void pnpmLock(SourceFile f, List<Fact> out) {
    String[] lines = f.content().split("\n", -1);
    Set<String> seen = new HashSet<>();
    boolean in = false;
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i];
      if (!l.isEmpty() && !Character.isWhitespace(l.charAt(0))) {
        in = l.startsWith("packages:");
        continue;
      }
      if (!in || !l.startsWith("  ") || l.startsWith("   ") || !l.strip().endsWith(":")) {
        continue;
      }
      String[] nv = pnpmKey(l.strip());
      if (nv == null) {
        continue;
      }
      String name = nv[0];
      String ver = nv[1];
      if (EXACT.matcher(ver).matches() && seen.add(name + "@" + ver)) {
        out.add(pkgFact(f, i + 1, name, ver, name + "@" + ver, "lock"));
      }
    }
  }

  /** pnpm 열쇠 → {이름, 버전}. 못 읽으면 null. */
  private static String[] pnpmKey(String raw) {
    String key = raw.substring(0, raw.length() - 1).replace("'", "").replace("\"", "");
    key = key.startsWith("/") ? key.substring(1) : key;
    int paren = key.indexOf('(');
    key = paren > 0 ? key.substring(0, paren) : key;
    int cut = key.lastIndexOf('@');
    if (cut <= 0) {
      cut = key.lastIndexOf('/'); // v5 /a/1.2.3
    }
    if (cut <= 0) {
      return null;
    }
    String ver = key.substring(cut + 1);
    int us = ver.indexOf('_');
    return new String[] {key.substring(0, cut), us > 0 ? ver.substring(0, us) : ver};
  }

  /** Node 버전 범위·표기 → 주.부 버전. */
  private static void node(SourceFile f, int line, String spec, String basis, List<Fact> out) {
    Matcher m = MAJOR_MINOR.matcher(spec);
    if (m.find()) {
      String v = m.group(2) == null ? m.group(1) : m.group(1) + "." + m.group(2);
      out.add(new Fact("LANGUAGE", "Node.js", v, f.location(line), spec.strip(), basis, ""));
    }
  }

  static String[] classify(String name) {
    String n = name.toLowerCase(Locale.ROOT);
    for (String[] c : CATALOG) {
      if (c[0].endsWith("*")
          ? n.startsWith(c[0].substring(0, c[0].length() - 1))
          : c[0].equals(n)) {
        return new String[] {c[1], c[2].replace("{pkg}", n)};
      }
    }
    return new String[] {"LIBRARY", n};
  }

  private static List<String[]> catalog() {
    List<String[]> out = new ArrayList<>();
    try (InputStream in = JsStack.class.getResourceAsStream("/META-INF/sysmri/js-stack.tsv")) {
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
