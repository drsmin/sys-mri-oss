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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * BOM 관리 버전 표(D-094). Spring Boot 부모({@code spring-boot-starter-parent})·{@code
 * spring-boot-dependencies}·Spring Cloud BOM 처럼 버전을 대신 정하는 pom 이 무엇을 몇 버전으로 고정하는지, 그리고 스타터가 무엇을
 * 끌어오는지를 오프라인으로 담는다. 빌드 파일에 버전이 안 보이는 의존성({@code spring-boot-starter-web})과 아예 안 적힌 라이브러리({@code
 * spring-webmvc}·{@code tomcat-embed-core})도 취약점 번들과 맞출 수 있게 된다. 취약점 번들·jar 해시 표처럼 인터넷 PC(또는 사내
 * Maven 저장소)에서 만들어 반입한다(app {@code sysmri bom-bundle}).
 *
 * <p>형식 {@value #FORMAT}: UTF-8 탭 구분(이름이 {@code .gz} 면 gzip), {@code #} 줄은 머리말({@code built}·{@code
 * source}). 본문 두 종류:
 *
 * <ul>
 *   <li>{@code manage BOM좌표 BOM버전 좌표 버전} — BOM 이 고정하는 버전
 *   <li>{@code pull BOM좌표 BOM버전 끌어오는좌표 좌표 버전} — 그 BOM 아래에서 앞 좌표가 (전이적으로) 끌어오는
 *       라이브러리(compile·runtime, optional 아닌 것)
 * </ul>
 */
public final class BomTable {

  /** 형식 머리말 값. */
  public static final String FORMAT = "sysmri-bom/1";

  /** Gradle Boot 플러그인 좌표. 플러그인 버전 = 쓰는 {@code spring-boot-dependencies} 버전. */
  public static final String BOOT_GRADLE_PLUGIN =
      "Maven:org.springframework.boot:spring-boot-gradle-plugin";

  /** Boot BOM 좌표. */
  public static final String BOOT_DEPENDENCIES =
      "Maven:org.springframework.boot:spring-boot-dependencies";

  /**
   * BOM 이 고정하는 버전 한 줄.
   *
   * @param bom BOM 좌표({@code Maven:g:a})
   * @param bomVersion BOM 버전
   * @param coord 고정되는 좌표
   * @param version 고정 버전
   */
  public record Managed(String bom, String bomVersion, String coord, String version) {}

  /**
   * 끌어옴 한 줄.
   *
   * @param bom BOM 좌표
   * @param bomVersion BOM 버전
   * @param from 끌어오는 좌표(빌드 파일에 적히는 쪽, 주로 스타터)
   * @param coord 끌려오는 좌표
   * @param version 그 BOM 아래 버전
   */
  public record Pull(String bom, String bomVersion, String from, String coord, String version) {}

  private final List<Managed> managed;
  private final List<Pull> pulls;
  private final Map<String, String> meta;
  private final Map<String, Map<String, String>> byBom = new LinkedHashMap<>();
  private final Map<String, List<Pull>> pullsBy = new LinkedHashMap<>();

  private BomTable(List<Managed> managed, List<Pull> pulls, Map<String, String> meta) {
    this.managed = List.copyOf(managed);
    this.pulls = List.copyOf(pulls);
    this.meta = Map.copyOf(meta);
    for (Managed m : this.managed) {
      byBom
          .computeIfAbsent(key(m.bom(), m.bomVersion()), k -> new LinkedHashMap<>())
          .putIfAbsent(m.coord(), m.version());
    }
    for (Pull p : this.pulls) {
      pullsBy
          .computeIfAbsent(key(p.bom(), p.bomVersion()) + "\t" + p.from(), k -> new ArrayList<>())
          .add(p);
    }
  }

  private static String key(String bom, String version) {
    return canonical(bom) + "\t" + version;
  }

  /** 같은 BOM 을 가리키는 다른 이름을 하나로(Gradle Boot 플러그인 → spring-boot-dependencies). */
  public static String canonical(String coord) {
    return coord.equals(BOOT_GRADLE_PLUGIN) ? BOOT_DEPENDENCIES : coord;
  }

  /** 빈 표. */
  public static BomTable empty() {
    return new BomTable(List.of(), List.of(), Map.of());
  }

  /** 줄과 머리말로(같은 줄은 하나, BOM → 좌표 순). */
  public static BomTable of(List<Managed> managed, List<Pull> pulls, Map<String, String> meta) {
    Map<String, Managed> m = new LinkedHashMap<>();
    managed.stream()
        .map(x -> new Managed(canonical(x.bom()), x.bomVersion(), x.coord(), x.version()))
        .sorted(
            Comparator.comparing(Managed::bom)
                .thenComparing(Managed::bomVersion)
                .thenComparing(Managed::coord))
        .forEach(x -> m.putIfAbsent(x.bom() + "\t" + x.bomVersion() + "\t" + x.coord(), x));
    Map<String, Pull> p = new LinkedHashMap<>();
    pulls.stream()
        .map(x -> new Pull(canonical(x.bom()), x.bomVersion(), x.from(), x.coord(), x.version()))
        .sorted(
            Comparator.comparing(Pull::bom)
                .thenComparing(Pull::bomVersion)
                .thenComparing(Pull::from)
                .thenComparing(Pull::coord))
        .forEach(
            x ->
                p.putIfAbsent(
                    x.bom() + "\t" + x.bomVersion() + "\t" + x.from() + "\t" + x.coord(), x));
    return new BomTable(List.copyOf(m.values()), List.copyOf(p.values()), meta);
  }

  /** 파일 여러 개를 하나로. */
  public static BomTable load(List<Path> files) throws IOException {
    List<Managed> m = new ArrayList<>();
    List<Pull> p = new ArrayList<>();
    Map<String, String> meta = new LinkedHashMap<>();
    for (Path f : files) {
      BomTable t = parse(read(f), f.toString());
      m.addAll(t.managed);
      p.addAll(t.pulls);
      t.meta.forEach((k, v) -> meta.merge(k, v, (x, y) -> x + ", " + y));
    }
    return of(m, p, meta);
  }

  private static String read(Path file) throws IOException {
    byte[] bytes = Files.readAllBytes(file);
    if (bytes.length > 2 && (bytes[0] & 0xff) == 0x1f && (bytes[1] & 0xff) == 0x8b) {
      try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
        bytes = in.readAllBytes();
      }
    }
    return new String(bytes, StandardCharsets.UTF_8);
  }

  /** 문자열 하나. */
  public static BomTable parse(String text, String source) {
    List<Managed> m = new ArrayList<>();
    List<Pull> p = new ArrayList<>();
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
      if (!body(line, m, p)) {
        throw new IllegalArgumentException(
            source
                + ":"
                + no
                + " 형식이 다르다(manage BOM좌표 BOM버전 좌표 버전 · pull BOM좌표 BOM버전 끌어오는좌표 좌표 버전)");
      }
    }
    String format = meta.get("format");
    if (format != null && !format.equals(FORMAT)) {
      throw new IllegalArgumentException(source + ": 모르는 형식 " + format + "(" + FORMAT + " 이어야)");
    }
    return of(m, p, meta);
  }

  /** 본문 한 줄. 형식이 다르면 거짓. */
  private static boolean body(String line, List<Managed> m, List<Pull> p) {
    String[] f = line.split("\t", -1);
    for (int i = 0; i < f.length; i++) {
      f[i] = f[i].strip();
    }
    if (f[0].equals("manage") && f.length >= 5 && maven(f[1], f[3])) {
      return m.add(new Managed(f[1], f[2], f[3], f[4]));
    }
    if (f[0].equals("pull") && f.length >= 6 && maven(f[1], f[3]) && maven(f[4], f[4])) {
      return p.add(new Pull(f[1], f[2], f[3], f[4], f[5]));
    }
    return false;
  }

  private static boolean maven(String a, String b) {
    return a.startsWith("Maven:") && b.startsWith("Maven:");
  }

  /** 표 텍스트. */
  public String write() {
    StringBuilder b = new StringBuilder();
    b.append("# format = ").append(FORMAT).append('\n');
    for (String k : List.of("built", "source")) {
      if (meta.containsKey(k)) {
        b.append("# ").append(k).append(" = ").append(meta.get(k)).append('\n');
      }
    }
    b.append("# 칸: manage BOM좌표 BOM버전 좌표 버전 · pull BOM좌표 BOM버전 끌어오는좌표 좌표 버전 — D-094\n");
    for (Managed x : managed) {
      b.append(String.join("\t", "manage", x.bom(), x.bomVersion(), x.coord(), x.version()))
          .append('\n');
    }
    for (Pull x : pulls) {
      b.append(String.join("\t", "pull", x.bom(), x.bomVersion(), x.from(), x.coord(), x.version()))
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

  /** 이 좌표·버전이 표에 있는 BOM 인가(부모·import·Gradle 플러그인). */
  public boolean isBom(String coord, String version) {
    return byBom.containsKey(key(coord, version));
  }

  /** BOM 이 고정하는 이 좌표의 버전. */
  public Optional<String> managed(String bom, String bomVersion, String coord) {
    Map<String, String> m = byBom.get(key(bom, bomVersion));
    return m == null ? Optional.empty() : Optional.ofNullable(m.get(coord));
  }

  /** 이 BOM 아래에서 좌표가 끌어오는 라이브러리(좌표 순). */
  public List<Pull> pulls(String bom, String bomVersion, String from) {
    return pullsBy.getOrDefault(key(bom, bomVersion) + "\t" + from, List.of());
  }

  /** 실린 BOM({@code 좌표:버전}, 순서대로). */
  public Set<String> boms() {
    Set<String> out = new LinkedHashSet<>();
    managed.forEach(m -> out.add(m.bom().substring("Maven:".length()) + ":" + m.bomVersion()));
    return out;
  }

  /** 고정 줄 전부. */
  public List<Managed> managedEntries() {
    return managed;
  }

  /** 끌어옴 줄 전부. */
  public List<Pull> pullEntries() {
    return pulls;
  }

  /** 비었나. */
  public boolean isEmpty() {
    return managed.isEmpty();
  }

  /** 머리말. */
  public Map<String, String> meta() {
    return meta;
  }
}
