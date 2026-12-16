package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.stack.StackEvidence;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.vuln.JarHashes;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.URLEncoder;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * jar 해시 대응표(D-069). {@code jar-hashes}: 폐쇄망에서 groupId 를 모르는 jar 의 SHA-1 목록을 뽑는다(반출용, 해시와 파일 이름만).
 * {@code jarhash-bundle}: 사내 Maven 저장소 폴더 또는 인터넷 PC 의 Maven Central 검색으로 SHA-1 → 좌표 표를 만든다.
 */
final class JarHashCommands {

  /** Maven Central 검색 API(SHA-1 질의 {@code q=1:"…"}). */
  static final String CENTRAL = "https://search.maven.org/solrsearch/select";

  private final PrintStream out;
  private final PatternCommands.GraphLoader loader;

  JarHashCommands(PrintStream out, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    return a.command.equals("jar-hashes") ? list(a) : bundle(a);
  }

  /** 해시 목록: {@code sha1 파일이름 지금 추정(좌표 버전)}. 같은 해시는 한 줄. */
  private int list(Args a) throws IOException {
    TechStack s = TechStack.of(loader.load(a), StackCommands.eol(a));
    Map<String, String> rows = new LinkedHashMap<>();
    int guessed = 0;
    for (StackItem i : s.items()) {
      for (StackEvidence e : i.evidence()) {
        if (e.sha1().isEmpty() || !(a.flag("all") || e.guessed())) {
          continue;
        }
        guessed += e.guessed() ? 1 : 0;
        String file = e.location().replaceAll(":\\d+$", "");
        file = file.substring(file.lastIndexOf('/') + 1);
        rows.putIfAbsent(
            e.sha1(),
            e.sha1() + "\t" + file + "\t" + String.join(",", e.coords()) + " " + e.version());
      }
    }
    StringBuilder b = new StringBuilder();
    boolean en = CliLang.english(a);
    b.append("# ")
        .append(
            CliLang.text(
                en,
                "sysmri jar 해시 목록(D-069) — 인터넷 PC 에서 sysmri jarhash-bundle --central --hashes <이 파일>"))
        .append('\n');
    b.append("# ").append(CliLang.text(en, "칸: sha1 파일이름 지금추정. 소스·경로는 담지 않는다")).append('\n');
    rows.values().forEach(r -> b.append(r).append('\n'));
    if (a.get("out") != null) {
      Path file = Path.of(a.get("out"));
      if (file.getParent() != null) {
        Files.createDirectories(file.getParent());
      }
      Files.writeString(file, b, StandardCharsets.UTF_8);
      out.println(
          "jar 해시 "
              + rows.size()
              + "개 → "
              + file
              + (a.flag("all") ? "" : " (groupId 추정 jar 근거 " + guessed + "곳)"));
    } else {
      out.print(b);
    }
    return 0;
  }

  private int bundle(Args a) throws IOException {
    String target = a.get("out");
    boolean central = a.flag("central") || a.get("central-url") != null;
    Set<String> only = inputs(a, target, central);
    String built = a.get("built") != null ? a.get("built") : LocalDate.now().toString();
    List<JarHashes.Entry> all = new ArrayList<>();
    List<String> sources = new ArrayList<>();
    if (a.get("repo") != null) {
      JarHashes repo = JarHashes.fromRepository(roots(a.get("repo")), only, built);
      all.addAll(repo.entries());
      sources.add(repo.meta().get("source"));
    }
    if (central) {
      String url = a.get("central-url") != null ? a.get("central-url") : CENTRAL;
      List<JarHashes.Entry> got = central(url, only);
      all.addAll(got);
      sources.add("Maven Central 검색 " + only.size() + "개 질의");
    }
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("built", built);
    meta.put("source", String.join(" + ", sources));
    JarHashes table = JarHashes.of(all, meta);
    Path file = Path.of(target);
    if (file.getParent() != null) {
      Files.createDirectories(file.getParent());
    }
    table.writeTo(file);
    out.println(
        "jar 해시 표 "
            + file
            + " — 해시 "
            + table.hashes()
            + "개, 줄 "
            + table.entries().size()
            + " · "
            + meta.get("source")
            + (only.isEmpty() ? "" : " · 목록 " + only.size() + "개 중 못 찾음 " + missing(table, only)));
    return 0;
  }

  /** 입력 검사 후 해시 목록(없으면 빈 집합 = 저장소 전부). */
  private static Set<String> inputs(Args a, String target, boolean central) throws IOException {
    if (target == null || (a.get("repo") == null && !central)) {
      throw new CliException(
          "jarhash-bundle 에는 --out <표> 와 --repo <Maven 저장소 폴더> 또는 --central(인터넷 PC) 이 필요하다");
    }
    Set<String> only = a.get("hashes") == null ? Set.of() : hashes(Path.of(a.get("hashes")));
    if (central && only.isEmpty()) {
      throw new CliException("--central 에는 --hashes <해시 목록>(sysmri jar-hashes 로 뽑은 것)이 필요하다");
    }
    return only;
  }

  private static long missing(JarHashes table, Set<String> only) {
    return only.stream().filter(h -> table.lookup(h).isEmpty()).count();
  }

  private static List<Path> roots(String option) {
    List<Path> roots = new ArrayList<>();
    for (String r : split(option)) {
      Path p = Path.of(r);
      if (!Files.isDirectory(p)) {
        throw new CliException("Maven 저장소 폴더가 없다: " + p);
      }
      roots.add(p);
    }
    return roots;
  }

  /** 목록 파일의 첫 칸(40자 16진)만. {@code #} 줄은 건너뛴다. */
  static Set<String> hashes(Path file) throws IOException {
    if (!Files.isRegularFile(file)) {
      throw new CliException("해시 목록이 없다: " + file);
    }
    Set<String> out = new LinkedHashSet<>();
    for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
      String t = line.strip();
      if (t.isEmpty() || t.startsWith("#")) {
        continue;
      }
      String first = t.split("\\s+")[0].toLowerCase(Locale.ROOT);
      if (JarHashes.isSha1(first)) {
        out.add(first);
      }
    }
    return out;
  }

  /** 해시마다 검색 한 번(순서대로, 실패하면 그 해시만 건너뛰고 알린다). */
  private List<JarHashes.Entry> central(String url, Set<String> only) throws IOException {
    HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    List<JarHashes.Entry> out = new ArrayList<>();
    for (String sha : only) {
      String q = URLEncoder.encode("1:\"" + sha + "\"", StandardCharsets.UTF_8);
      URI uri = URI.create(url + "?q=" + q + "&rows=20&wt=json");
      try {
        HttpResponse<String> r =
            http.send(
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r.statusCode() != 200) {
          this.out.println("  건너뜀 " + sha + " — HTTP " + r.statusCode());
          continue;
        }
        out.addAll(JarHashes.fromCentralJson(sha, r.body()));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("Maven Central 질의가 끊겼다", e);
      } catch (IllegalArgumentException e) {
        this.out.println("  건너뜀 " + sha + " — 응답을 읽지 못함: " + e.getMessage());
      }
    }
    return out;
  }

  private static List<String> split(String s) {
    return Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
  }
}
