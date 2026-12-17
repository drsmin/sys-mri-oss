package io.github.drsmin.sysmri.core.vuln;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * jar SHA-1 → Maven 좌표 대응표(D-069). pom.properties 없는 jar({@code WEB-INF/lib} 에 이름만 바꿔 넣은 것 등)를 바이트
 * 그대로 알아본다. 폐쇄망에서는 취약점 번들(D-066)처럼 바깥에서 만들어 반입한다: 사내 Maven 저장소(로컬 {@code ~/.m2}·Nexus 사본) 폴더를 걸어
 * 만들거나({@link #fromRepository}), 인터넷 PC 에서 Maven Central 검색으로 만든다({@link #fromCentralJson}). 형식
 * {@value #FORMAT}: UTF-8 탭 구분(이름이 {@code .gz} 면 gzip), {@code #} 줄은 머리말({@code built}·{@code
 * source}), 본문 칸 {@code sha1 Maven:group:artifact 버전 출처}. 한 해시에 좌표가 여럿(이전·재배치)이면 줄이 여럿이다.
 */
public final class JarHashes {

  /** 형식 머리말 값. */
  public static final String FORMAT = "sysmri-jarhash/1";

  /**
   * 대응 한 줄.
   *
   * @param sha1 소문자 16진 40자
   * @param coord {@code Maven:group:artifact}
   * @param version 버전
   * @param source 출처({@code repo}·{@code central} 등)
   */
  public record Entry(String sha1, String coord, String version, String source) {

    /** {@code group:artifact:version}. */
    public String gav() {
      return coord.substring(coord.indexOf(':') + 1) + ":" + version;
    }
  }

  private final List<Entry> entries;
  private final Map<String, String> meta;
  private final Map<String, List<Entry>> bySha = new LinkedHashMap<>();

  private JarHashes(List<Entry> entries, Map<String, String> meta) {
    this.entries = List.copyOf(entries);
    this.meta = Map.copyOf(meta);
    for (Entry e : this.entries) {
      bySha.computeIfAbsent(e.sha1(), k -> new ArrayList<>()).add(e);
    }
  }

  /** 빈 표. */
  public static JarHashes empty() {
    return new JarHashes(List.of(), Map.of());
  }

  /** 줄과 머리말로(같은 해시·좌표·버전은 하나, 해시 → 좌표 순). */
  public static JarHashes of(List<Entry> entries, Map<String, String> meta) {
    Map<String, Entry> uniq = new LinkedHashMap<>();
    entries.stream()
        .sorted(
            Comparator.comparing(Entry::sha1)
                .thenComparing(Entry::coord)
                .thenComparing(Entry::version))
        .forEach(e -> uniq.putIfAbsent(e.sha1() + "\t" + e.coord() + "\t" + e.version(), e));
    return new JarHashes(List.copyOf(uniq.values()), meta);
  }

  /** 파일 여러 개를 하나로. */
  public static JarHashes load(List<Path> files) throws IOException {
    List<Entry> all = new ArrayList<>();
    Map<String, String> meta = new LinkedHashMap<>();
    for (Path p : files) {
      JarHashes h = parse(read(p), p.toString());
      all.addAll(h.entries);
      h.meta.forEach((k, v) -> meta.merge(k, v, (x, y) -> x + ", " + y));
    }
    return of(all, meta);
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
  public static JarHashes parse(String text, String source) {
    List<Entry> out = new ArrayList<>();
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
      if (f.length < 3 || !isSha1(f[0].strip()) || !f[1].strip().startsWith("Maven:")) {
        throw new IllegalArgumentException(
            source + ":" + no + " 형식이 다르다(sha1 Maven:group:artifact 버전 [출처])");
      }
      out.add(
          new Entry(
              f[0].strip().toLowerCase(Locale.ROOT),
              f[1].strip(),
              f[2].strip(),
              f.length > 3 ? f[3].strip() : ""));
    }
    String format = meta.get("format");
    if (format != null && !format.equals(FORMAT)) {
      throw new IllegalArgumentException(source + ": 모르는 형식 " + format + "(" + FORMAT + " 이어야)");
    }
    return of(out, meta);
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
    b.append("# 칸: sha1 Maven:group:artifact 버전 출처 — D-069\n");
    for (Entry e : entries) {
      b.append(e.sha1())
          .append('\t')
          .append(e.coord())
          .append('\t')
          .append(e.version())
          .append('\t')
          .append(e.source())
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

  /** 해시에 맞는 줄(좌표 순, 없으면 빈 목록). */
  public List<Entry> lookup(String sha1) {
    return sha1 == null ? List.of() : bySha.getOrDefault(sha1.toLowerCase(Locale.ROOT), List.of());
  }

  /** 줄 전부. */
  public List<Entry> entries() {
    return entries;
  }

  /** 비었나. */
  public boolean isEmpty() {
    return entries.isEmpty();
  }

  /** 머리말. */
  public Map<String, String> meta() {
    return meta;
  }

  /** 서로 다른 해시 수. */
  public int hashes() {
    return bySha.size();
  }

  /** 바이트의 SHA-1(소문자 16진). Maven 저장소의 {@code .jar.sha1} 과 같은 값이다. */
  public static String sha1(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-1 이 없는 JVM", e);
    }
  }

  /** 파일의 SHA-1 — 통째로 싣지 않고 흘려 읽는다(큰 jar 도 메모리가 늘지 않게, D-157). */
  public static String sha1(Path file) throws IOException {
    try (InputStream in = Files.newInputStream(file)) {
      return sha1(in);
    }
  }

  /** 흐름 끝까지의 SHA-1(소문자 16진). 흐름은 닫지 않는다. */
  public static String sha1(InputStream in) throws IOException {
    MessageDigest d = digest();
    byte[] buf = new byte[64 * 1024];
    for (int n = in.read(buf); n >= 0; n = in.read(buf)) {
      d.update(buf, 0, n);
    }
    return HexFormat.of().formatHex(d.digest());
  }

  /** 새 SHA-1 계산기. */
  public static MessageDigest digest() {
    try {
      return MessageDigest.getInstance("SHA-1");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-1 이 없는 JVM", e);
    }
  }

  /** 40자 16진인가. */
  public static boolean isSha1(String s) {
    return s != null && s.length() == 40 && s.chars().allMatch(c -> Character.digit(c, 16) >= 0);
  }

  /**
   * Maven 저장소 배치({@code group/경로/artifact/version/artifact-version[-분류].jar})에서 좌표를 읽는다. 소스·문서 jar
   * 와 배치가 다른 파일은 빈 값.
   */
  public static Optional<Entry> fromRepositoryPath(String relative, String sha1) {
    String[] p = relative.replace('\\', '/').split("/");
    if (p.length < 4) {
      return Optional.empty();
    }
    String file = p[p.length - 1];
    String version = p[p.length - 2];
    String artifact = p[p.length - 3];
    String prefix = artifact + "-" + version;
    if (!file.endsWith(".jar") || !file.startsWith(prefix)) {
      return Optional.empty();
    }
    String rest = file.substring(prefix.length(), file.length() - 4);
    if (!rest.isEmpty() && !rest.startsWith("-")) {
      return Optional.empty();
    }
    if (Set.of("-sources", "-javadoc", "-test-sources").contains(rest)) {
      return Optional.empty();
    }
    String group = String.join(".", List.of(p).subList(0, p.length - 3));
    return Optional.of(new Entry(sha1, "Maven:" + group + ":" + artifact, version, "repo"));
  }

  /**
   * 사내 Maven 저장소 폴더를 걸어 만든다. {@code only} 가 비지 않으면 그 해시만 남긴다(시스템에서 뽑은 해시 목록, 결과가 작다).
   *
   * @param roots 저장소 뿌리들({@code ~/.m2/repository} 등)
   */
  public static JarHashes fromRepository(List<Path> roots, Set<String> only, String built)
      throws IOException {
    List<Entry> out = new ArrayList<>();
    for (Path root : roots) {
      List<Path> jars;
      try (Stream<Path> s = Files.walk(root)) {
        jars = s.filter(f -> f.toString().endsWith(".jar") && Files.isRegularFile(f)).toList();
      }
      for (Path jar : jars) {
        String rel = root.relativize(jar).toString();
        if (fromRepositoryPath(rel, "0".repeat(40)).isEmpty()) {
          continue;
        }
        String sha = sha1(jar);
        if (only.isEmpty() || only.contains(sha)) {
          fromRepositoryPath(rel, sha).ifPresent(out::add);
        }
      }
    }
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("built", built);
    meta.put("source", "Maven 저장소 " + roots.size() + "곳");
    return of(out, meta);
  }

  /**
   * Maven Central 검색 응답({@code solrsearch/select?q=1:"sha1"&wt=json}) 하나 → 줄들. {@code
   * response.docs[]} 의 {@code g}·{@code a}·{@code v}.
   */
  public static List<Entry> fromCentralJson(String sha1, String json) {
    List<Entry> out = new ArrayList<>();
    Object root = OsvJson.parse(json);
    for (Object d :
        OsvJson.array(OsvJson.object(OsvJson.object(root).get("response")).get("docs"))) {
      Map<String, Object> doc = OsvJson.object(d);
      String g = OsvJson.text(doc.get("g"));
      String a = OsvJson.text(doc.get("a"));
      String v = OsvJson.text(doc.get("v"));
      if (!g.isEmpty() && !a.isEmpty() && !v.isEmpty()) {
        out.add(new Entry(sha1.toLowerCase(Locale.ROOT), "Maven:" + g + ":" + a, v, "central"));
      }
    }
    return out;
  }
}
