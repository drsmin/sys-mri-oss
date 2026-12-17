package io.github.drsmin.sysmri.core.guide;

import io.github.drsmin.sysmri.core.stack.StackEvidence;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.text.Tr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 빌드·시험 명령과 손대지 않을 산출물 폴더(D-152). 원문 폴더가 있으면 빌드 파일(gradlew·pom.xml·package.json …)을 보고, 없으면(스냅샷만)
 * 기술 스택 근거 위치로 짐작한다 — 그때는 {@code measured=false} 로 "추정" 을 밝힌다.
 *
 * @param commands 명령(빌드·시험·검사 순)
 * @param testDirs 시험 폴더(원문에서 본 것)
 * @param generated 산출물·반입 라이브러리 폴더(고치지 않는 곳)
 * @param measured 원문 폴더에서 직접 봤나
 */
public record GuideBuild(
    List<Cmd> commands, List<String> testDirs, List<String> generated, boolean measured) {

  /**
   * 명령 하나.
   *
   * @param kind build·test·lint
   * @param command 그대로 칠 명령
   * @param where 돌릴 폴더(루트 {@code .})
   * @param basis 근거 파일
   */
  public record Cmd(String kind, String command, String where, String basis) {}

  public GuideBuild {
    commands = List.copyOf(commands);
    testDirs = List.copyOf(testDirs);
    generated = List.copyOf(generated);
  }

  private static final int DEPTH = 3;

  private static final Set<String> SKIP =
      Set.of(".git", "node_modules", "target", "build", "dist", ".gradle", "out", ".venv", "venv");

  private static final List<String> OUTPUT_DIRS =
      List.of("target", "build", "dist", "out", "node_modules", ".gradle", ".next", "vendor");

  private static final List<String> TEST_DIRS =
      List.of("src/test/java", "src/test", "test", "tests", "__tests__", "spec");

  private static final Pattern SCRIPT = Pattern.compile("\"(test|build|lint|typecheck)\"\\s*:");

  /** 원문 폴더에서. 폴더가 없으면 스택 근거로. */
  public static GuideBuild scan(Path root, TechStack stack) {
    if (root == null || !Files.isDirectory(root)) {
      return guess(stack);
    }
    List<Cmd> cmds = new ArrayList<>();
    Set<String> tests = new TreeSet<>();
    Set<String> gen = new TreeSet<>();
    for (Path dir : dirs(root)) {
      String rel = rel(root, dir);
      buildFiles(dir, rel, cmds);
      for (String t : TEST_DIRS) {
        if (Files.isDirectory(dir.resolve(t))) {
          tests.add(join(rel, t));
          break;
        }
      }
      for (String o : OUTPUT_DIRS) {
        if (Files.isDirectory(dir.resolve(o))) {
          gen.add(join(rel, o) + "/");
        }
      }
      for (String lib : List.of("WEB-INF/lib", "src/main/webapp/WEB-INF/lib", "lib")) {
        if (hasJar(dir.resolve(lib))) {
          gen.add(join(rel, lib) + "/*.jar");
        }
      }
      for (String g : List.of("src/main/generated", "target/generated-sources", "generated")) {
        if (Files.isDirectory(dir.resolve(g))) {
          gen.add(join(rel, g) + "/");
        }
      }
    }
    return new GuideBuild(dedupe(cmds), new ArrayList<>(tests), new ArrayList<>(gen), true);
  }

  /** 빌드 파일을 본다. 루트의 래퍼(gradlew·mvnw)가 있으면 하위 모듈 명령은 루트 하나로. */
  private static void buildFiles(Path dir, String rel, List<Cmd> cmds) {
    boolean rootHasWrapper =
        cmds.stream().anyMatch(c -> c.where().equals(".") && !c.kind().equals("lint"));
    boolean jvmModule = gradle(dir) || Files.isRegularFile(dir.resolve("pom.xml"));
    if (rel.equals(".") || !rootHasWrapper || !jvmModule) {
      jvm(dir, rel, cmds);
    }
    node(dir, rel, cmds);
    python(dir, rel, cmds);
    php(dir, rel, cmds);
  }

  private static void jvm(Path dir, String rel, List<Cmd> cmds) {
    if (gradle(dir)) {
      String g = Files.isRegularFile(dir.resolve("gradlew")) ? "./gradlew" : "gradle";
      String basis =
          join(
              rel,
              Files.isRegularFile(dir.resolve("build.gradle.kts"))
                  ? "build.gradle.kts"
                  : "build.gradle");
      cmds.add(new Cmd("build", g + " build -x test", rel, basis));
      cmds.add(new Cmd("test", g + " test", rel, basis));
    } else if (Files.isRegularFile(dir.resolve("pom.xml"))) {
      String m = Files.isRegularFile(dir.resolve("mvnw")) ? "./mvnw" : "mvn";
      cmds.add(new Cmd("build", m + " -q -DskipTests package", rel, join(rel, "pom.xml")));
      cmds.add(new Cmd("test", m + " -q test", rel, join(rel, "pom.xml")));
    } else if (Files.isRegularFile(dir.resolve("build.xml"))) {
      cmds.add(new Cmd("build", "ant", rel, join(rel, "build.xml")));
    }
  }

  private static void node(Path dir, String rel, List<Cmd> cmds) {
    Path pkg = dir.resolve("package.json");
    if (!Files.isRegularFile(pkg)) {
      return;
    }
    String runner = runner(dir);
    Set<String> scripts = scripts(pkg);
    for (String s : List.of("build", "typecheck", "lint", "test")) {
      if (scripts.contains(s)) {
        String kind = s.equals("test") ? "test" : s.equals("build") ? "build" : "lint";
        String cmd = runner.equals("npm") && !s.equals("test") ? "npm run " + s : runner + " " + s;
        cmds.add(new Cmd(kind, cmd, rel, join(rel, "package.json")));
      }
    }
  }

  private static String runner(Path dir) {
    if (Files.isRegularFile(dir.resolve("pnpm-lock.yaml"))) {
      return "pnpm";
    }
    return Files.isRegularFile(dir.resolve("yarn.lock")) ? "yarn" : "npm";
  }

  private static void python(Path dir, String rel, List<Cmd> cmds) {
    String basis = pyBasis(dir);
    boolean tests =
        Files.isDirectory(dir.resolve("tests")) || Files.isRegularFile(dir.resolve("pytest.ini"));
    if (!basis.isEmpty() && tests) {
      cmds.add(new Cmd("test", "python -m pytest -q", rel, join(rel, basis)));
    }
  }

  private static void php(Path dir, String rel, List<Cmd> cmds) {
    boolean unit =
        Files.isRegularFile(dir.resolve("phpunit.xml"))
            || Files.isRegularFile(dir.resolve("phpunit.xml.dist"));
    if (Files.isRegularFile(dir.resolve("composer.json")) && unit) {
      cmds.add(new Cmd("test", "vendor/bin/phpunit", rel, join(rel, "composer.json")));
    }
  }

  private static String pyBasis(Path dir) {
    for (String f : List.of("pyproject.toml", "pytest.ini", "requirements.txt")) {
      if (Files.isRegularFile(dir.resolve(f))) {
        return f;
      }
    }
    return "";
  }

  private static boolean gradle(Path dir) {
    return Files.isRegularFile(dir.resolve("build.gradle"))
        || Files.isRegularFile(dir.resolve("build.gradle.kts"));
  }

  private static Set<String> scripts(Path pkg) {
    Set<String> out = new LinkedHashSet<>();
    try {
      String s = Files.readString(pkg, StandardCharsets.UTF_8);
      int at = s.indexOf("\"scripts\"");
      if (at < 0) {
        return out;
      }
      int end = s.indexOf('}', at);
      Matcher m = SCRIPT.matcher(s.substring(at, end < 0 ? s.length() : end));
      while (m.find()) {
        out.add(m.group(1));
      }
    } catch (IOException | RuntimeException e) {
      // 읽지 못하면 명령 없음
    }
    return out;
  }

  private static boolean hasJar(Path dir) {
    if (!Files.isDirectory(dir)) {
      return false;
    }
    try (Stream<Path> s = Files.list(dir)) {
      return s.anyMatch(p -> p.getFileName().toString().endsWith(".jar"));
    } catch (IOException e) {
      return false;
    }
  }

  /** 루트와 그 아래 {@link #DEPTH} 단계 폴더(산출물·숨김 폴더 빼고), 얕은 것부터. */
  private static List<Path> dirs(Path root) {
    List<Path> out = new ArrayList<>();
    try (Stream<Path> s = Files.walk(root, DEPTH)) {
      s.filter(Files::isDirectory)
          .filter(p -> root.relativize(p).toString().isEmpty() || !skipped(root.relativize(p)))
          .filter(p -> isProject(p) || p.equals(root))
          .sorted(
              (a, b) ->
                  a.getNameCount() != b.getNameCount()
                      ? a.getNameCount() - b.getNameCount()
                      : a.compareTo(b))
          .forEach(out::add);
    } catch (IOException e) {
      out.add(root);
    }
    return out;
  }

  private static boolean skipped(Path rel) {
    for (Path p : rel) {
      String n = p.toString();
      if (SKIP.contains(n) || n.startsWith(".") || n.equals("src")) {
        return true;
      }
    }
    return false;
  }

  private static boolean isProject(Path p) {
    for (String f :
        List.of(
            "build.gradle",
            "build.gradle.kts",
            "pom.xml",
            "package.json",
            "pyproject.toml",
            "requirements.txt",
            "composer.json",
            "build.xml")) {
      if (Files.isRegularFile(p.resolve(f))) {
        return true;
      }
    }
    return false;
  }

  /** 원문이 없을 때: 스택 근거 위치의 빌드 파일 이름으로 짐작. */
  static GuideBuild guess(TechStack stack) {
    Set<String> files = new TreeSet<>();
    Set<String> gen = new TreeSet<>();
    if (stack != null) {
      for (StackItem i : stack.items()) {
        for (StackEvidence e : i.evidence()) {
          String loc = e.location() == null ? "" : e.location().replaceFirst(":\\d+$", "");
          files.add(loc);
          int lib = loc.indexOf("WEB-INF/lib/");
          if (lib >= 0) {
            gen.add(loc.substring(0, lib) + "WEB-INF/lib/*.jar");
          }
        }
      }
    }
    List<Cmd> cmds = new ArrayList<>();
    files.forEach(f -> guessed(f, cmds));
    return new GuideBuild(dedupe(cmds), List.of(), new ArrayList<>(gen), false);
  }

  /** 빌드 파일 이름 하나 → 짐작한 명령. */
  private static void guessed(String f, List<Cmd> cmds) {
    String name = f.substring(f.lastIndexOf('/') + 1);
    String dir = f.contains("/") ? f.substring(0, f.lastIndexOf('/')) : ".";
    String basis = f + Tr.t(" (원문 없이 짐작)");
    switch (name) {
      case "build.gradle", "build.gradle.kts" -> {
        cmds.add(new Cmd("build", "./gradlew build -x test", dir, basis));
        cmds.add(new Cmd("test", "./gradlew test", dir, basis));
      }
      case "pom.xml" -> {
        cmds.add(new Cmd("build", "mvn -q -DskipTests package", dir, basis));
        cmds.add(new Cmd("test", "mvn -q test", dir, basis));
      }
      case "package.json" -> cmds.add(new Cmd("test", "npm test", dir, basis));
      case "pyproject.toml", "requirements.txt" ->
          cmds.add(new Cmd("test", "python -m pytest -q", dir, basis));
      case "composer.json" -> cmds.add(new Cmd("test", "vendor/bin/phpunit", dir, basis));
      default -> {
        // 빌드 파일이 아닌 근거
      }
    }
  }

  /** 같은 폴더 같은 명령은 하나로, 하위 폴더 모듈이 많으면 앞 8개만. */
  private static List<Cmd> dedupe(List<Cmd> cmds) {
    Set<String> seen = new LinkedHashSet<>();
    List<Cmd> out = new ArrayList<>();
    for (Cmd c : cmds) {
      if (seen.add(c.where() + "\t" + c.command()) && out.size() < 16) {
        out.add(c);
      }
    }
    return out;
  }

  private static String rel(Path root, Path p) {
    String r = root.relativize(p).toString().replace('\\', '/');
    return r.isEmpty() ? "." : r;
  }

  private static String join(String rel, String name) {
    return rel.equals(".") ? name : rel + "/" + name;
  }
}
