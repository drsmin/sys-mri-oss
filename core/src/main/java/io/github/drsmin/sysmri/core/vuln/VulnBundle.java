package io.github.drsmin.sysmri.core.vuln;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 폐쇄망용 오프라인 취약점 번들(D-066). 인터넷 되는 곳에서 OSV 덤프로 만들고({@link OsvImport}) 반입한 파일을 메모리에 올려 패키지 좌표·버전과
 * 맞춘다. 형식 {@value #FORMAT}: UTF-8 탭 구분 텍스트(파일 이름이 {@code .gz} 면 gzip), {@code #} 줄은 머리말이고 {@code #
 * as-of = 날짜}(데이터 기준일 = 공지 수정일 최댓값)·{@code # built = 날짜}·{@code # source = …} 를 둔다. 본문 칸: 생태계 패키지
 * id 별칭(쉼표) 심각도 범위({@code |}, {@code 시작..고침}·{@code 시작..=마지막}) 낱개 버전(쉼표) 요약. 사람이 열어 반입 심사·diff 를 할
 * 수 있게 텍스트다.
 */
public final class VulnBundle {

  /** 형식 머리말 값. */
  public static final String FORMAT = "sysmri-vuln/1";

  private final List<Advisory> advisories;
  private final Map<String, String> meta;
  private final Map<String, List<Advisory>> byPackage = new HashMap<>();
  private final Map<String, List<Advisory>> byArtifact = new HashMap<>();

  private VulnBundle(List<Advisory> advisories, Map<String, String> meta) {
    this.advisories = List.copyOf(advisories);
    this.meta = Map.copyOf(meta);
    for (Advisory a : this.advisories) {
      byPackage.computeIfAbsent(key(a.ecosystem(), a.pkg()), k -> new ArrayList<>()).add(a);
      if (a.ecosystem().equals("Maven") && a.pkg().contains(":")) {
        String artifact = a.pkg().substring(a.pkg().indexOf(':') + 1);
        byArtifact
            .computeIfAbsent(artifact.toLowerCase(Locale.ROOT), k -> new ArrayList<>())
            .add(a);
      }
    }
  }

  /** 빈 번들(판정 없음). */
  public static VulnBundle empty() {
    return new VulnBundle(List.of(), Map.of());
  }

  /** 공지와 머리말로 만든다(만들기 도구·시험용). */
  public static VulnBundle of(List<Advisory> advisories, Map<String, String> meta) {
    List<Advisory> sorted = new ArrayList<>(advisories);
    sorted.sort(
        Comparator.comparing(Advisory::ecosystem)
            .thenComparing(Advisory::pkg)
            .thenComparing(Advisory::id));
    return new VulnBundle(sorted, meta);
  }

  /** 파일 하나({@code .gz} 면 풀어서). */
  public static VulnBundle load(Path file) throws IOException {
    byte[] bytes = Files.readAllBytes(file);
    if (bytes.length > 2 && (bytes[0] & 0xff) == 0x1f && (bytes[1] & 0xff) == 0x8b) {
      try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
        bytes = in.readAllBytes();
      }
    }
    return parse(new String(bytes, StandardCharsets.UTF_8), file.toString());
  }

  /** 여러 파일을 하나로(머리말 값은 쉼표로 잇는다). */
  public static VulnBundle load(List<Path> files) throws IOException {
    if (files.size() == 1) {
      return load(files.get(0));
    }
    List<Advisory> all = new ArrayList<>();
    Map<String, String> meta = new LinkedHashMap<>();
    for (Path p : files) {
      VulnBundle b = load(p);
      all.addAll(b.advisories);
      b.meta.forEach((k, v) -> meta.merge(k, v, (x, y) -> x + ", " + y));
    }
    return of(all, meta);
  }

  /** 문자열 하나. */
  public static VulnBundle parse(String text, String source) {
    List<Advisory> out = new ArrayList<>();
    Map<String, String> meta = new LinkedHashMap<>();
    int no = 0;
    for (String line : text.split("\r?\n", -1)) {
      no++;
      if (line.isBlank()) {
        continue;
      }
      if (line.startsWith("#")) {
        String c = line.substring(1).strip();
        int eq = c.indexOf('=');
        if (eq > 0) {
          meta.putIfAbsent(c.substring(0, eq).strip(), c.substring(eq + 1).strip());
        }
        continue;
      }
      String[] f = line.split("\t", -1);
      if (f.length < 8) {
        throw new IllegalArgumentException(
            source + ":" + no + " 칸이 모자란다(생태계 패키지 id 별칭 심각도 범위 버전 요약)");
      }
      List<Advisory.Range> ranges = new ArrayList<>();
      for (String r : list(f[5], "\\|")) {
        ranges.add(Advisory.Range.decode(r));
      }
      out.add(new Advisory(f[0], f[1], f[2], list(f[3], ","), f[4], ranges, list(f[6], ","), f[7]));
    }
    String format = meta.get("format");
    if (!out.isEmpty() && format != null && !format.equals(FORMAT)) {
      throw new IllegalArgumentException(source + ": 모르는 형식 " + format + "(" + FORMAT + " 이어야)");
    }
    return new VulnBundle(out, meta);
  }

  private static List<String> list(String s, String sep) {
    return s.isBlank() ? List.of() : Arrays.stream(s.split(sep)).map(String::strip).toList();
  }

  /** 번들 텍스트. */
  public String write() {
    StringBuilder b = new StringBuilder();
    b.append("# format = ").append(FORMAT).append('\n');
    for (String k : List.of("as-of", "built", "source")) {
      if (meta.containsKey(k)) {
        b.append("# ").append(k).append(" = ").append(meta.get(k)).append('\n');
      }
    }
    b.append("# 칸: 생태계 패키지 id 별칭 심각도 범위(시작..고침|시작..=마지막) 낱개버전 요약 — D-066\n");
    for (Advisory a : advisories) {
      List<String> ranges = a.ranges().stream().map(Advisory.Range::encode).toList();
      b.append(a.ecosystem())
          .append('\t')
          .append(a.pkg())
          .append('\t')
          .append(a.id())
          .append('\t')
          .append(String.join(",", a.aliases()))
          .append('\t')
          .append(a.severity())
          .append('\t')
          .append(String.join("|", ranges))
          .append('\t')
          .append(String.join(",", a.versions()))
          .append('\t')
          .append(clean(a.summary()))
          .append('\n');
    }
    return b.toString();
  }

  /** 파일로({@code .gz} 면 gzip). */
  public void writeTo(Path file) throws IOException {
    byte[] text = write().getBytes(StandardCharsets.UTF_8);
    if (file.getFileName().toString().endsWith(".gz")) {
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      try (OutputStream out = new GZIPOutputStream(buf)) {
        out.write(text);
      }
      text = buf.toByteArray();
    }
    Files.write(file, text);
  }

  static String clean(String s) {
    return s == null ? "" : s.replaceAll("[\\t\\r\\n]+", " ").strip();
  }

  private static String key(String ecosystem, String pkg) {
    return packageKey(ecosystem, pkg);
  }

  /**
   * 대조 키 {@code 생태계:패키지}(소문자). PyPI 는 PEP 503 정규화({@code -_.} 를 {@code -} 하나로)까지 한다 — {@code
   * PyYAML}·{@code python_dateutil} 처럼 공지와 의존성 파일이 다르게 적어도 맞게(D-107).
   */
  public static String packageKey(String ecosystem, String pkg) {
    String e = ecosystem.toLowerCase(Locale.ROOT);
    String p = pkg.toLowerCase(Locale.ROOT);
    return e + ":" + (e.equals("pypi") ? p.replaceAll("[-_.]+", "-") : p);
  }

  /** 공지 전부(생태계·패키지·id 순). */
  public List<Advisory> advisories() {
    return advisories;
  }

  /** 비었나. */
  public boolean isEmpty() {
    return advisories.isEmpty();
  }

  /** 데이터 기준일(없으면 빈 값). */
  public String asOf() {
    return meta.getOrDefault("as-of", "");
  }

  /** 머리말 전부. */
  public Map<String, String> meta() {
    return meta;
  }

  /**
   * 좌표 하나·버전 하나에 맞는 공지. 좌표: {@code Maven:group:artifact} 는 정확히, group 이 빈 {@code
   * Maven::artifact}(jar 이름·ant) 는 artifactId 만으로 맞추고 {@link VulnMatch#exact()} 가 거짓이다. {@code
   * npm:이름}. 버전을 모르면 맞추지 않는다.
   */
  public List<VulnMatch> match(String coord, String version) {
    if (version == null || version.isBlank() || version.equals("-") || coord.isBlank()) {
      return List.of();
    }
    int c1 = coord.indexOf(':');
    if (c1 < 0) {
      return List.of();
    }
    String ecosystem = coord.substring(0, c1);
    String pkg = coord.substring(c1 + 1);
    boolean exact = !(ecosystem.equals("Maven") && pkg.startsWith(":"));
    List<VulnMatch> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (String p : withBundled(ecosystem, pkg, version)) {
      List<Advisory> candidates =
          exact
              ? byPackage.getOrDefault(key(ecosystem, p), List.of())
              : byArtifact.getOrDefault(p.substring(1).toLowerCase(Locale.ROOT), List.of());
      for (Advisory a : candidates) {
        if (a.affects(version) && seen.add(a.id())) {
          out.add(new VulnMatch(a, coord, version, a.fixedAfter(version), exact));
        }
      }
    }
    return out;
  }

  /** Spring 1.x·2.x 통짜 jar({@code org.springframework:spring}) 가 품은 모듈. 공지는 모듈 이름으로 난다. */
  private static final List<String> SPRING_FULL_MODULES =
      List.of(
          "spring-aop",
          "spring-beans",
          "spring-context",
          "spring-context-support",
          "spring-core",
          "spring-jdbc",
          "spring-jms",
          "spring-orm",
          "spring-tx",
          "spring-web");

  /**
   * 패키지 하나와 그것이 품은 패키지들(대조 키). Spring 2.5 까지의 통짜 {@code spring.jar} 는 core·beans·context·web 등을 한
   * jar 에 담아, 모듈 이름으로 난 공지(Spring4Shell 등)를 함께 맞춘다. 2.0 이하는 webmvc 도 담았다.
   */
  static List<String> withBundled(String ecosystem, String pkg, String version) {
    String p = pkg.toLowerCase(Locale.ROOT);
    boolean full = p.equals("org.springframework:spring") || p.equals(":spring");
    if (!ecosystem.equalsIgnoreCase("Maven")
        || !full
        || version == null
        || !version.matches("[12]\\..*")) {
      return List.of(pkg);
    }
    String group = pkg.substring(0, pkg.indexOf(':') + 1);
    List<String> out = new ArrayList<>(List.of(pkg));
    SPRING_FULL_MODULES.forEach(m -> out.add(group + m));
    if (!version.startsWith("2.5")) {
      out.add(group + "spring-webmvc");
    }
    return out;
  }

  /** {@link #withBundled} 를 {@code 생태계:패키지} 키 집합에 — 번들을 시스템 것만 담을 때 품은 모듈도 담게. */
  static Set<String> withBundledKeys(Set<String> keys) {
    Set<String> out = new HashSet<>(keys);
    for (String k : keys) {
      int c = k.indexOf(':');
      if (c > 0) {
        withBundled(k.substring(0, c), k.substring(c + 1), "2.0")
            .forEach(p -> out.add(key(k.substring(0, c), p)));
      }
    }
    return out;
  }
}
