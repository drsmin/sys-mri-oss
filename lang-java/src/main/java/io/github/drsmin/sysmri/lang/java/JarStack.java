package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.core.vuln.JarHashes;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * {@code WEB-INF/lib}·{@code lib} 의 jar 하나(FR-90). 이름·버전은 ① jar 안 {@code
 * META-INF/maven/…/pom.properties} ② 파일 이름 {@code 이름-버전.jar} ③ MANIFEST {@code
 * Implementation-Version}·{@code Bundle-Version} 순으로 고른다. 근거 위치는 jar 파일(1줄). jar 내용은 core 가 바이너리를
 * ISO-8859-1 로 읽어 주므로 바이트를 그대로 되찾는다({@code SourceText}). 바이트의 SHA-1 도 남긴다 — 해시 대응표(D-069)가 있으면 core
 * 가 이 값으로 좌표·버전을 정확히 찾는다.
 *
 * <p>shaded·uber jar(D-081): pom.properties 가 여럿이면 파일 이름과 같은 artifactId(없으면 첫 것)가 바깥 jar 이고, 나머지는
 * 안에 든 라이브러리로 근거 종류 {@value #SHADED} 노드를 따로 낸다. jar 안 jar({@code BOOT-INF/lib}·{@code
 * WEB-INF/lib}·{@code lib} 의 {@code *.jar}, 한 단계만)는 그 바이트로 같은 규칙을 다시 돌려 {@value #NESTED} 노드를 내고
 * SHA-1 도 그 jar 것을 남긴다.
 */
final class JarStack {

  /** shaded jar 안에 녹아든 라이브러리(pom.properties 만 남은 것). */
  static final String SHADED = "jar-shaded";

  /** jar 안에 통째로 든 jar. */
  static final String NESTED = "jar-nested";

  /** 한 jar 에서 따로 내는 안쪽 라이브러리 상한(이상한 파일로 노드가 폭증하지 않게). */
  private static final int MAX_INNER = 500;

  private static final Pattern FILE_NAME =
      Pattern.compile("(.+?)-(\\d[\\w.\\-]*)\\.jar", Pattern.CASE_INSENSITIVE);

  private static final Pattern NESTED_DIR =
      Pattern.compile("(BOOT-INF/lib|WEB-INF/lib|lib)/[^/]+\\.jar", Pattern.CASE_INSENSITIVE);

  /** jar 에서 읽은 것. 없으면 null. */
  private record Meta(String group, String artifact, String version, String evidence) {}

  /** jar 한 개를 훑은 결과: pom.properties 들 · MANIFEST · 안에 든 jar(이름·바이트). */
  private record Contents(List<Meta> poms, Meta manifest, List<Inner> jars) {}

  private record Inner(String entry, byte[] bytes) {}

  /** 근거 하나에 쓸 값. */
  private record Found(
      String group, String artifact, String version, String evidence, String basis) {}

  private JarStack() {}

  static List<StackFact> scan(SourceFile file) {
    byte[] bytes = file.content().getBytes(StandardCharsets.ISO_8859_1);
    String path = file.path();
    String name = StackScanner.fileName(path);
    Contents c = read(bytes, true);
    Meta own = own(c.poms(), fileArtifact(name));
    List<StackFact> out = new ArrayList<>();
    out.add(fact(path, main(name, name, c, own, null), JarHashes.sha1(bytes)));
    for (Meta p : c.poms()) {
      if (p != own && out.size() <= MAX_INNER) {
        String ev = name + " · " + p.evidence() + " (shaded)";
        out.add(fact(path, new Found(p.group(), p.artifact(), p.version(), ev, SHADED), ""));
      }
    }
    for (Inner j : c.jars()) {
      if (out.size() <= MAX_INNER) {
        String inner = StackScanner.fileName(j.entry());
        Contents ic = read(j.bytes(), false);
        Meta io = own(ic.poms(), fileArtifact(inner));
        Found f = main(inner, name + "!/" + j.entry(), ic, io, NESTED);
        out.add(fact(path, f, JarHashes.sha1(j.bytes())));
      }
    }
    return List.copyOf(out);
  }

  /**
   * jar 하나의 근거.
   *
   * @param label 근거 원문 앞머리(바깥은 파일 이름, 안쪽은 {@code 바깥.jar!/경로})
   * @param nested 안쪽 jar 면 그 근거 종류, 바깥이면 null
   */
  private static Found main(String name, String label, Contents c, Meta pom, String nested) {
    Matcher m = FILE_NAME.matcher(name);
    String artifact = fileArtifact(name);
    String version = m.matches() ? m.group(2) : null;
    String group = null;
    String evidence = label;
    String basis = "jar";
    Meta meta = pom != null ? pom : c.manifest();
    if (meta != null) {
      if (meta.artifact() != null) {
        artifact = meta.artifact();
        group = meta.group();
      }
      if (meta.version() != null && (version == null || meta.artifact() != null)) {
        version = meta.version();
        evidence = label + " · " + meta.evidence();
        basis = meta.artifact() != null ? "jar-pom" : "jar-manifest";
      }
    }
    return new Found(group, artifact, version, evidence, nested != null ? nested : basis);
  }

  private static String fileArtifact(String name) {
    Matcher m = FILE_NAME.matcher(name);
    return m.matches() ? m.group(1) : name.substring(0, name.length() - 4);
  }

  private static StackFact fact(String path, Found f, String sha1) {
    StackCatalog.Label l = StackCatalog.bundled().artifact(f.group(), f.artifact());
    return new StackFact(
        l.category(),
        l.name(),
        f.version(),
        path,
        1,
        f.evidence(),
        f.basis(),
        StackFact.maven(f.group(), f.artifact()),
        sha1,
        "");
  }

  /** 이 jar 자신의 pom: 파일 이름과 같은 artifactId, 없으면 첫 것(옛 동작). */
  private static Meta own(List<Meta> poms, String fileArtifact) {
    String a = fileArtifact.toLowerCase(Locale.ROOT);
    return poms.stream()
        .filter(p -> p.artifact().toLowerCase(Locale.ROOT).equals(a))
        .findFirst()
        .orElse(poms.isEmpty() ? null : poms.get(0));
  }

  private static Contents read(byte[] bytes, boolean nested) {
    List<Meta> poms = new ArrayList<>();
    List<Inner> jars = new ArrayList<>();
    Meta manifest = null;
    try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
      ZipEntry e;
      while ((e = zip.getNextEntry()) != null) {
        String n = e.getName();
        if (n.equalsIgnoreCase("META-INF/MANIFEST.MF")) {
          manifest = manifest(zip.readAllBytes());
        } else if (n.startsWith("META-INF/maven/") && n.endsWith("/pom.properties")) {
          Meta p = pom(zip.readAllBytes(), n);
          if (p != null) {
            poms.add(p);
          }
        } else if (nested && jars.size() < MAX_INNER && NESTED_DIR.matcher(n).matches()) {
          jars.add(new Inner(n, zip.readAllBytes()));
        }
      }
    } catch (IOException | IllegalArgumentException e) {
      return new Contents(poms, manifest, jars);
    }
    return new Contents(poms, manifest, jars);
  }

  private static Meta pom(byte[] bytes, String entry) throws IOException {
    Properties p = new Properties();
    p.load(new StringReader(new String(bytes, StandardCharsets.ISO_8859_1)));
    String artifact = p.getProperty("artifactId");
    String version = p.getProperty("version");
    if (artifact == null || version == null) {
      return null;
    }
    return new Meta(p.getProperty("groupId"), artifact, version, entry + " version=" + version);
  }

  private static Meta manifest(byte[] bytes) throws IOException {
    var attrs = new Manifest(new ByteArrayInputStream(bytes)).getMainAttributes();
    for (String key :
        List.of("Implementation-Version", "Bundle-Version", "Specification-Version")) {
      String v = attrs.getValue(key);
      if (v != null && !v.isBlank()) {
        return new Meta(null, null, v.strip(), "MANIFEST.MF " + key + ": " + v.strip());
      }
    }
    return null;
  }
}
