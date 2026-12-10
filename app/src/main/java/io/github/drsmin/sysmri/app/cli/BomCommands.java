package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.StackEvidence;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.vuln.BomTable;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * {@code bom-bundle}(D-094): BOM 관리 버전 표를 만든다. 폐쇄망에서는 사내 Maven 저장소 폴더({@code --repo}), 인터넷 PC 에서는
 * Maven Central(또는 미러 {@code --central-url})에서 pom 을 받아 {@link BomResolver} 로 푼다. BOM 은 {@code
 * --bom g:a:v,…} 로 주거나 {@code --src}/{@code --db} 시스템이 쓰는 것을 찾는다(Boot 부모·{@code
 * *-dependencies}·{@code *-bom}·Gradle Boot 플러그인).
 */
final class BomCommands {

  /** Maven Central 저장소 기본 주소. */
  static final String CENTRAL = "https://repo.maven.apache.org/maven2";

  /** {@code --bom} 과 시스템이 쓰는 BOM. 하나도 없으면 입력 오류. */
  private void inputs(Args a, Set<String> boms, Set<String> from) throws IOException {
    if (a.get("bom") != null) {
      Arrays.stream(a.get("bom").split(","))
          .map(String::strip)
          .filter(s -> !s.isEmpty())
          .forEach(boms::add);
    }
    if (a.get("src") != null || a.get("db") != null) {
      system(TechStack.of(loader.load(a), EolTable.empty()), boms, from);
    }
    if (boms.isEmpty()) {
      throw new CliException(
          "BOM 을 못 찾았다 — --bom group:artifact:version 으로 주거나 Boot 부모·BOM 을 쓰는 --src 를 준다");
    }
  }

  /** 시스템 근거에서 BOM 으로 볼 artifactId. */
  private static final Pattern BOM_ARTIFACT =
      Pattern.compile(
          "spring-boot-starter-parent|spring-boot-gradle-plugin|.+-dependencies|.+-bom");

  private static final int TRIES = 4;

  private final PrintStream out;
  private final PatternCommands.GraphLoader loader;

  BomCommands(PrintStream out, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    String target = a.get("out");
    boolean central = a.flag("central") || a.get("central-url") != null;
    if (target == null || (a.get("repo") == null && !central)) {
      throw new CliException(
          "bom-bundle 에는 --out <표> 와 --repo <Maven 저장소 폴더> 또는 --central(인터넷 PC) 이 필요하다");
    }
    Set<String> boms = new LinkedHashSet<>();
    Set<String> from = new LinkedHashSet<>();
    inputs(a, boms, from);
    BomResolver.PomSource source = source(a, central);
    BomResolver r = new BomResolver(source);
    String built = a.get("built") != null ? a.get("built") : LocalDate.now().toString();
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("built", built);
    meta.put(
        "source",
        (a.get("repo") != null ? "Maven 저장소 " + a.get("repo") : "Maven Central")
            + " · BOM "
            + String.join(", ", boms));
    List<BomTable.Managed> managed = new ArrayList<>();
    List<BomTable.Pull> pulls = new ArrayList<>();
    for (String bom : boms) {
      BomTable t = r.resolve(bom, from, meta);
      managed.addAll(t.managedEntries());
      pulls.addAll(t.pullEntries());
      out.println(
          "  " + bom + " — 관리 " + t.managedEntries().size() + " · 끌어옴 " + t.pullEntries().size());
    }
    BomTable table = BomTable.of(managed, pulls, meta);
    Path file = Path.of(target);
    if (file.getParent() != null) {
      Files.createDirectories(file.getParent());
    }
    table.writeTo(file);
    out.println(
        "BOM 표 "
            + file
            + " — BOM "
            + boms.size()
            + "개, 관리 "
            + table.managedEntries().size()
            + "줄, 끌어옴 "
            + table.pullEntries().size()
            + "줄"
            + (r.missing().isEmpty()
                ? ""
                : " · 못 받은 pom " + r.missing().size() + "개: " + r.missing()));
    return 0;
  }

  /** 시스템 근거에서 BOM(버전 있는 것)과 끌어옴을 풀 좌표(적힌 Maven 좌표, BOM 의 스타터 전부는 resolver 가 더한다)를 모은다. */
  private static void system(TechStack s, Set<String> boms, Set<String> from) {
    for (StackItem i : s.items()) {
      for (StackEvidence e : i.evidence()) {
        for (String c : e.coords()) {
          if (!c.startsWith("Maven:") || c.startsWith("Maven::")) {
            continue;
          }
          String artifact = c.substring(c.lastIndexOf(':') + 1);
          if (BOM_ARTIFACT.matcher(artifact).matches() && !e.version().equals("-")) {
            boms.add(c.substring("Maven:".length()) + ":" + e.version());
          } else {
            from.add(c);
          }
        }
      }
    }
  }

  private static BomResolver.PomSource source(Args a, boolean central) {
    if (a.get("repo") != null) {
      List<Path> roots = new ArrayList<>();
      for (String r : a.get("repo").split(",")) {
        Path p = Path.of(r.strip());
        if (!Files.isDirectory(p)) {
          throw new CliException("Maven 저장소 폴더가 없다: " + p);
        }
        roots.add(p);
      }
      return (g, art, v) -> {
        for (Path root : roots) {
          Path f =
              root.resolve(g.replace('.', '/'))
                  .resolve(art)
                  .resolve(v)
                  .resolve(art + "-" + v + ".pom");
          if (Files.isRegularFile(f)) {
            return Optional.of(Files.readString(f, StandardCharsets.UTF_8));
          }
        }
        return Optional.empty();
      };
    }
    String base = a.get("central-url") != null ? a.get("central-url") : CENTRAL;
    HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    return (g, art, v) -> fetch(http, base, g, art, v);
  }

  /** 저장소 배치 그대로 pom 하나. 404 면 빈 값, 429·5xx 는 잠깐 쉬고 다시. */
  private static Optional<String> fetch(
      HttpClient http, String base, String g, String art, String v) throws IOException {
    URI uri =
        URI.create(
            base.replaceAll("/+$", "")
                + "/"
                + g.replace('.', '/')
                + "/"
                + art
                + "/"
                + v
                + "/"
                + art
                + "-"
                + v
                + ".pom");
    for (int i = 0; i < TRIES; i++) {
      try {
        HttpResponse<String> r =
            http.send(
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r.statusCode() == 200) {
          return Optional.of(r.body());
        }
        if (r.statusCode() == 404) {
          return Optional.empty();
        }
        Thread.sleep(1000L << i);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("pom 받기가 끊겼다: " + uri, e);
      }
    }
    return Optional.empty();
  }
}
