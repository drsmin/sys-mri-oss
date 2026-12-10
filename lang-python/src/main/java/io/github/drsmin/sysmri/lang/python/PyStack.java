package io.github.drsmin.sysmri.lang.python;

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
 * Python 의존성·버전 파일 → 기술 스택 근거(D-107). requirements·pyproject(PEP
 * 621·Poetry)·setup.py·setup.cfg·Pipfile·잠금 파일(poetry.lock·uv.lock)·{@code .python-version}·{@code
 * runtime.txt}. 패키지 좌표는 {@code PyPI:<PEP 503 이름>} 이라 OSV PyPI 공지와 맞는다. 버전은 정확히 고정한 것({@code
 * ==1.2.3}·잠금 파일)만 적고, 범위({@code >=1.2})면 모름({@code -})으로 둔다 — 추정 버전으로 CVE 를 맞추지 않는다.
 */
final class PyStack {

  /**
   * 근거 하나.
   *
   * @param category 분류
   * @param name 이름
   * @param version 버전({@code -} = 모름)
   * @param location 경로:줄
   * @param snippet 그 줄
   * @param basis 근거 종류(requirements·pyproject·setup·pipfile·lock·python-version·syntax)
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
      return PyLinker.LANGUAGE + ":stack:" + category + ":" + name + "@" + version + "@" + location;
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
      return new CodeNode(nodeId(), NodeKind.CONTAINER, PyLinker.LANGUAGE, label, location, a);
    }
  }

  private static final Pattern REQ =
      Pattern.compile(
          "^\\s*([A-Za-z0-9][A-Za-z0-9._-]*)\\s*(\\[[^\\]]*\\])?\\s*(===?|~=|>=|<=|!=|>|<)?\\s*([^;,\\s#]*)");
  private static final Pattern QUOTED = Pattern.compile("[\"']([^\"']+)[\"']");
  private static final Pattern TOML_KV =
      Pattern.compile("^\\s*([A-Za-z0-9][A-Za-z0-9._-]*)\\s*=\\s*(.+)$");
  private static final Pattern VERSION_IN = Pattern.compile("version\\s*=\\s*[\"']([^\"']+)[\"']");
  private static final Pattern MINOR = Pattern.compile("(\\d+)\\.(\\d+)");
  private static final List<String[]> CATALOG = catalog();

  private PyStack() {}

  /** 파이썬 쪽 스택 파일인가(이름만 본다). */
  static boolean isStackFile(String name) {
    String n = name.toLowerCase(Locale.ROOT);
    return (n.startsWith("requirements") && (n.endsWith(".txt") || n.endsWith(".in")))
        || List.of(
                "pyproject.toml",
                "setup.cfg",
                "pipfile",
                "poetry.lock",
                "uv.lock",
                ".python-version",
                "runtime.txt")
            .contains(n);
  }

  /** 파일 하나의 근거. */
  static List<Fact> scan(SourceFile f) {
    String name = f.path().substring(f.path().lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    String[] lines = f.content().split("\n", -1);
    List<Fact> out = new ArrayList<>();
    if (name.startsWith("requirements")) {
      requirements(f, lines, out);
    } else if (name.equals("pyproject.toml") || name.equals("pipfile")) {
      toml(f, lines, name.equals("pipfile") ? "pipfile" : "pyproject", out);
    } else if (name.equals("poetry.lock") || name.equals("uv.lock")) {
      lock(f, lines, out);
    } else if (name.equals("setup.py") || name.equals("setup.cfg")) {
      setup(f, lines, out);
    } else if (name.equals(".python-version") || name.equals("runtime.txt")) {
      python(f, 0, lines.length > 0 ? lines[0] : "", "python-version", out);
    }
    return out;
  }

  private static void requirements(SourceFile f, String[] lines, List<Fact> out) {
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i].strip();
      if (l.isEmpty() || l.startsWith("#") || l.startsWith("-") || l.contains("://")) {
        continue;
      }
      spec(f, i, l, l, "requirements", out);
    }
  }

  /** PEP 508 한 줄({@code name[extra]==1.2 ; markers}). */
  private static void spec(
      SourceFile f, int i, String spec, String snippet, String basis, List<Fact> out) {
    Matcher m = REQ.matcher(spec);
    if (!m.find()) {
      return;
    }
    String op = m.group(3);
    String v = m.group(4);
    boolean exact = op != null && (op.equals("==") || op.equals("===")) && !v.contains("*");
    out.add(pkg(f, i, m.group(1), exact ? v : "-", snippet, basis));
  }

  private static Fact pkg(
      SourceFile f, int i, String raw, String version, String snippet, String basis) {
    String norm = normalize(raw);
    String[] hit = classify(norm);
    return new Fact(
        hit[0], hit[1], version, f.location(i + 1), snippet.strip(), basis, "PyPI:" + norm);
  }

  /** PEP 503 이름 정규화. */
  static String normalize(String name) {
    return name.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-");
  }

  private static String[] classify(String norm) {
    for (String[] c : CATALOG) {
      if (glob(c[0], norm)) {
        return new String[] {c[1], c[2].replace("{pkg}", norm)};
      }
    }
    return new String[] {"LIBRARY", norm};
  }

  private static boolean glob(String g, String s) {
    return g.endsWith("*") ? s.startsWith(g.substring(0, g.length() - 1)) : g.equals(s);
  }

  /** pyproject.toml·Pipfile: 의존성 표·배열과 파이썬 버전. */
  private static void toml(SourceFile f, String[] lines, String basis, List<Fact> out) {
    String table = "";
    boolean inArray = false;
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i].strip();
      if (l.startsWith("[") && !inArray) {
        table = l.replaceAll("[\\[\\]\\s\"]", "").toLowerCase(Locale.ROOT);
        continue;
      }
      if (inArray) {
        quoted(f, i, l, basis, out);
        inArray = !l.contains("]");
        continue;
      }
      Matcher kv = TOML_KV.matcher(l);
      if (!kv.matches()) {
        continue;
      }
      String key = kv.group(1).toLowerCase(Locale.ROOT);
      String val = kv.group(2).strip();
      if (pythonKey(key, table)) {
        python(f, i, val, basis, out);
      } else if (val.startsWith("[") && depArray(key, table)) {
        quoted(f, i, val, basis, out);
        inArray = !val.contains("]");
      } else if (depTable(table)) {
        poetry(f, i, kv, basis, out);
      }
    }
  }

  private static boolean pythonKey(String key, String table) {
    return key.equals("requires-python")
        || key.equals("python_version")
        || (key.equals("python") && depTable(table));
  }

  private static boolean depArray(String key, String table) {
    return key.equals("dependencies")
        || table.contains("optional-dependencies")
        || table.equals("dependency-groups");
  }

  private static boolean depTable(String table) {
    return table.endsWith("dependencies") && table.startsWith("tool.poetry")
        || table.equals("packages")
        || table.equals("dev-packages");
  }

  private static void quoted(SourceFile f, int i, String l, String basis, List<Fact> out) {
    Matcher q = QUOTED.matcher(l);
    while (q.find()) {
      spec(f, i, q.group(1), l, basis, out);
    }
  }

  /** {@code name = "1.2.3"}·{@code "^1.2"}·{@code {version = "==1.2"}}·{@code "*"}. */
  private static void poetry(SourceFile f, int i, Matcher kv, String basis, List<Fact> out) {
    String key = kv.group(1).toLowerCase(Locale.ROOT);
    String val = kv.group(2).strip();
    String l = kv.group();
    Matcher v = VERSION_IN.matcher(val);
    String raw = v.find() ? v.group(1) : val.replaceAll("[\"']", "").strip();
    String ver =
        raw.startsWith("==") ? raw.substring(2).strip() : raw.matches("\\d[\\w.]*") ? raw : "-";
    out.add(pkg(f, i, key, ver, l, basis));
  }

  /** 잠금 파일 {@code [[package]] name = ... version = ...}. */
  private static void lock(SourceFile f, String[] lines, List<Fact> out) {
    String name = null;
    int at = 0;
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i].strip();
      if (l.equals("[[package]]")) {
        name = null;
      } else if (l.startsWith("name = ")) {
        name = l.substring(7).replaceAll("[\"']", "").strip();
        at = i;
      } else if (l.startsWith("version = ") && name != null) {
        String v = l.substring(10).replaceAll("[\"']", "").strip();
        out.add(pkg(f, at, name, v, "name = \"" + name + "\" version = \"" + v + "\"", "lock"));
        name = null;
      }
    }
  }

  /** setup.py·setup.cfg: install_requires 안 문자열과 python_requires. */
  private static void setup(SourceFile f, String[] lines, List<Fact> out) {
    boolean in = false;
    boolean cfg = f.path().endsWith(".cfg");
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i];
      if (l.contains("python_requires")) {
        python(f, i, l.substring(l.indexOf("python_requires")), "setup", out);
      }
      if (l.contains("install_requires")) {
        in = true;
        l = l.substring(l.indexOf("install_requires") + "install_requires".length());
      } else if (in && cfg && !l.isEmpty() && !Character.isWhitespace(l.charAt(0))) {
        in = false;
      }
      if (!in) {
        continue;
      }
      if (cfg) {
        String s = l.replaceFirst("^\\s*=", "").strip();
        if (!s.isEmpty() && !s.startsWith("#")) {
          spec(f, i, s, lines[i], "setup", out);
        }
      } else {
        quoted(f, i, l, "setup", out);
        in = !l.contains("]");
      }
    }
  }

  private static void python(SourceFile f, int i, String spec, String basis, List<Fact> out) {
    Matcher m = MINOR.matcher(spec);
    if (m.find()) {
      String v = m.group(1) + "." + m.group(2);
      out.add(new Fact("LANGUAGE", "Python", v, f.location(i + 1), spec.strip(), basis, ""));
    }
  }

  private static List<String[]> catalog() {
    List<String[]> out = new ArrayList<>();
    try (InputStream in = PyStack.class.getResourceAsStream("/META-INF/sysmri/python-stack.tsv")) {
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
