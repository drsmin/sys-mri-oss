package io.github.drsmin.sysmri.app.cli;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * 묶어 둔 SpotBugs + FindSecBugs(LGPL, D-144)를 따로 띄워 SARIF 를 받는다. 엔진은 앱 클래스패스에 섞지 않고 {@code
 * lib/spotbugs/}(플러그인은 {@code lib/spotbugs/plugin/})에 두어 따로 바꿀 수 있게 한다 — 바이트코드를 보므로 컴파일된 클래스가 있어야
 * 한다({@code auto} = 원문 아래 {@code target/classes}·{@code build/classes/java/main}·{@code
 * WEB-INF/classes}). 보는 것은 SECURITY 분류만.
 */
final class SpotBugsRunner {

  /** 엔진 폴더를 바꿀 때(개발·다른 판 시험). */
  static final String ENV = "SYSMRI_SPOTBUGS";

  /** 엔진이 이보다 오래 돌면 끊는다. */
  private static final long TIMEOUT_MIN = 60;

  private final PrintStream err;

  SpotBugsRunner(PrintStream err) {
    this.err = err;
  }

  /** 돌려 얻은 SARIF 파일. */
  Path run(Args a, Path root) throws IOException {
    Path engine = engine();
    Path plugin = plugin(engine);
    List<Path> classes = classes(a.get("spotbugs"), root);
    if (classes.isEmpty()) {
      throw new CliException(
          "--spotbugs: 컴파일된 클래스가 없다"
              + (root == null
                  ? ""
                  : "(" + root + " 아래 target/classes·build/classes/java/main·WEB-INF/classes)")
              + " — mvn compile·gradle classes 뒤 다시 하거나 --spotbugs <클래스 폴더·jar> 로 준다");
    }
    Set<Path> aux = new LinkedHashSet<>(aux(classes));
    if (a.get("spotbugs-aux") != null) {
      for (String s : a.get("spotbugs-aux").split(",")) {
        if (!s.isBlank()) {
          aux.addAll(jars(Path.of(s.trim())));
        }
      }
    }
    Path work = Files.createTempDirectory("sysmri-spotbugs-");
    Path filter = work.resolve("include.xml");
    Files.writeString(
        filter,
        "<FindBugsFilter><Match><Bug category=\"SECURITY\"/></Match></FindBugsFilter>\n",
        StandardCharsets.UTF_8);
    Path auxFile = work.resolve("aux.txt");
    Files.write(auxFile, aux.stream().map(Path::toString).toList(), StandardCharsets.UTF_8);
    Path analyzeFile = work.resolve("analyze.txt");
    Files.write(analyzeFile, classes.stream().map(Path::toString).toList(), StandardCharsets.UTF_8);
    Path out =
        a.get("spotbugs-out") == null
            ? work.resolve("spotbugs.sarif")
            : Path.of(a.get("spotbugs-out")).toAbsolutePath();
    Path log = work.resolve("spotbugs.log");
    List<String> cmd = new ArrayList<>();
    cmd.add(java());
    cmd.add("-Xmx" + System.getenv().getOrDefault("SYSMRI_SPOTBUGS_HEAP", "2g"));
    cmd.add("-cp");
    cmd.add(engine.toAbsolutePath() + File.separator + "*");
    cmd.add("edu.umd.cs.findbugs.FindBugs2");
    cmd.addAll(
        List.of(
            "-quiet",
            "-effort:" + a.get("spotbugs-effort", "max"),
            "-low",
            "-pluginList",
            plugin.toString(),
            "-include",
            filter.toString(),
            "-sarif=" + out,
            "-auxclasspathFromFile",
            auxFile.toString(),
            "-analyzeFromFile",
            analyzeFile.toString()));
    err.println(
        "SpotBugs + FindSecBugs: 클래스 "
            + classes.size()
            + "곳 · 보조 클래스패스 "
            + aux.size()
            + "개 — 큰 시스템은 몇 분 걸린다");
    int code = exec(cmd, log);
    if (!Files.isRegularFile(out) || Files.size(out) == 0) {
      throw new CliException(
          "SpotBugs 가 SARIF 를 내지 못했다(종료 " + code + "): " + tail(log) + " — 로그 " + log);
    }
    if (a.get("spotbugs-out") != null) {
      err.println("SpotBugs SARIF 저장: " + out);
    }
    return out;
  }

  /** 따로 띄워 끝날 때까지 기다린다. 종료 코드. */
  private static int exec(List<String> cmd, Path log) throws IOException {
    Process p =
        new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    try {
      if (!p.waitFor(TIMEOUT_MIN, TimeUnit.MINUTES)) {
        p.destroyForcibly();
        throw new CliException("SpotBugs 가 " + TIMEOUT_MIN + "분 안에 끝나지 않았다 — 로그 " + log);
      }
      return p.exitValue();
    } catch (InterruptedException e) {
      p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new IOException("SpotBugs 기다리다 끊겼다", e);
    }
  }

  /** 엔진 폴더: {@code SYSMRI_SPOTBUGS} → 앱 jar 옆 {@code spotbugs/}. */
  static Path engine() {
    String env = System.getenv(ENV);
    if (env != null && !env.isBlank()) {
      return need(Path.of(env));
    }
    try {
      Path self =
          Path.of(SpotBugsRunner.class.getProtectionDomain().getCodeSource().getLocation().toURI());
      return need(self.getParent().resolve("spotbugs"));
    } catch (URISyntaxException | SecurityException | NullPointerException e) {
      throw new CliException("SpotBugs 엔진 위치를 모른다 — " + ENV + " 로 lib/spotbugs 폴더를 준다");
    }
  }

  private static Path need(Path dir) {
    if (!Files.isDirectory(dir)
        || jars(dir).stream().noneMatch(j -> name(j).startsWith("spotbugs-"))) {
      throw new CliException(
          "SpotBugs 엔진이 없다: "
              + dir
              + " (spotbugs-*.jar). 반입본·installDist 의 lib/spotbugs 를 쓰거나 "
              + ENV
              + " 로 폴더를 준다");
    }
    return dir;
  }

  private static Path plugin(Path engine) {
    for (Path dir : List.of(engine.resolve("plugin"), engine)) {
      for (Path j : jars(dir)) {
        if (name(j).startsWith("findsecbugs-plugin")) {
          return j;
        }
      }
    }
    throw new CliException(
        "FindSecBugs 플러그인이 없다: " + engine.resolve("plugin") + "/findsecbugs-plugin-*.jar");
  }

  /** 볼 클래스: auto 면 원문 아래에서 찾고, 아니면 쉼표 목록. */
  static List<Path> classes(String spec, Path root) throws IOException {
    if (spec == null || spec.isBlank() || spec.equals("auto") || spec.equals("true")) {
      return root == null ? List.of() : find(root);
    }
    List<Path> out = new ArrayList<>();
    for (String s : spec.split(",")) {
      if (s.isBlank()) {
        continue;
      }
      Path p = Path.of(s.trim()).toAbsolutePath();
      if (!Files.exists(p)) {
        throw new CliException("--spotbugs 클래스 경로가 없다: " + p);
      }
      out.add(p);
    }
    return out;
  }

  private static List<Path> find(Path root) throws IOException {
    if (!Files.isDirectory(root)) {
      return List.of();
    }
    List<Path> out = new ArrayList<>();
    try (Stream<Path> s = Files.walk(root, 12)) {
      s.filter(Files::isDirectory)
          .filter(SpotBugsRunner::classDir)
          .filter(d -> !d.toString().contains("node_modules"))
          .sorted()
          .forEach(out::add);
    }
    return out.stream().map(Path::toAbsolutePath).toList();
  }

  private static boolean classDir(Path d) {
    String p = d.toString().replace('\\', '/');
    return p.endsWith("/target/classes")
        || p.endsWith("/build/classes/java/main")
        || p.endsWith("/WEB-INF/classes");
  }

  /** 보조 클래스패스: 클래스 폴더 옆 의존 jar(target/dependency·WEB-INF/lib·target/*\/WEB-INF/lib). */
  private static List<Path> aux(List<Path> classes) {
    Set<Path> out = new LinkedHashSet<>();
    for (Path c : classes) {
      Path parent = c.getParent();
      if (parent == null) {
        continue;
      }
      out.addAll(jars(parent.resolve("lib"))); // WEB-INF/lib
      out.addAll(jars(parent.resolve("dependency"))); // target/dependency
      try (Stream<Path> s = Files.list(parent)) {
        s.filter(Files::isDirectory)
            .map(d -> d.resolve("WEB-INF/lib"))
            .forEach(d -> out.addAll(jars(d)));
      } catch (IOException e) {
        // 없으면 그만
      }
    }
    return new ArrayList<>(out);
  }

  private static List<Path> jars(Path dir) {
    if (Files.isRegularFile(dir) && name(dir).endsWith(".jar")) {
      return List.of(dir.toAbsolutePath());
    }
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> s = Files.list(dir)) {
      return s.filter(f -> name(f).endsWith(".jar")).sorted().map(Path::toAbsolutePath).toList();
    } catch (IOException e) {
      return List.of();
    }
  }

  private static String name(Path p) {
    return p.getFileName().toString().toLowerCase(Locale.ROOT);
  }

  /** 지금 도는 java(반입본 JRE) — 없으면 PATH 의 java. */
  private static String java() {
    return ProcessHandle.current().info().command().orElse("java");
  }

  private static String tail(Path log) {
    try {
      List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
      for (String l : lines) {
        if (l.contains("Exception") || l.startsWith("Error")) {
          return l.trim();
        }
      }
      return String.join(" / ", lines.subList(Math.max(0, lines.size() - 3), lines.size()));
    } catch (IOException e) {
      return "";
    }
  }
}
