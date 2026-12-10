package io.github.drsmin.sysmri.core.vuln;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * OSV 공개 덤프 → 오프라인 번들(D-066). 인터넷 되는 곳에서 {@code
 * https://osv-vulnerabilities.storage.googleapis.com/<생태계>/all.zip} 을 받아 넘긴다. 입력은 zip·json 파일·json
 * 이 든 폴더. 철회(withdrawn) 공지는 뺀다. 심각도는 {@code database_specific.severity} (GHSA) → {@code CVSS_V3} 벡터
 * 기본 점수 → {@code UNKNOWN}. 데이터 기준일은 공지 {@code modified} 의 최댓값(날짜).
 */
public final class OsvImport {

  /** 기본으로 담는 생태계. */
  public static final Set<String> DEFAULT_ECOSYSTEMS = Set.of("Maven", "npm", "PyPI", "Packagist");

  private final Set<String> ecosystems;
  private final Set<String> onlyPackages;
  private final List<Advisory> out = new ArrayList<>();
  private final Map<String, Integer> counts = new TreeMap<>();
  private String maxModified = "";
  private int records;
  private int withdrawn;

  /**
   * @param ecosystems 담을 생태계(대소문자 그대로, OSV 이름)
   * @param onlyPackages 비어 있지 않으면 이 패키지만({@code 생태계:패키지}, 소문자) — 분석한 시스템 것만 담아 번들을 작게
   */
  public OsvImport(Set<String> ecosystems, Set<String> onlyPackages) {
    this.ecosystems = Set.copyOf(ecosystems);
    this.onlyPackages = Set.copyOf(VulnBundle.withBundledKeys(onlyPackages));
  }

  /** 파일·폴더 하나를 읽어 더한다. */
  public OsvImport add(Path path) throws IOException {
    if (Files.isDirectory(path)) {
      try (Stream<Path> s = Files.walk(path)) {
        for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
          String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
          if (n.endsWith(".json") || n.endsWith(".zip")) {
            add(p);
          }
        }
      }
      return this;
    }
    if (path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
      try (InputStream in = Files.newInputStream(path);
          ZipInputStream zip = new ZipInputStream(in)) {
        ZipEntry e;
        while ((e = zip.getNextEntry()) != null) {
          if (!e.isDirectory() && e.getName().endsWith(".json")) {
            record(new String(zip.readAllBytes(), StandardCharsets.UTF_8), e.getName());
          }
        }
      }
      return this;
    }
    record(Files.readString(path, StandardCharsets.UTF_8), path.toString());
    return this;
  }

  /** JSON 공지 하나(배열이면 여럿). */
  public OsvImport record(String json, String source) {
    Object root;
    try {
      root = OsvJson.parse(json);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(source + ": " + e.getMessage(), e);
    }
    if (root instanceof List<?> list) {
      list.forEach(this::one);
    } else {
      one(root);
    }
    return this;
  }

  private void one(Object o) {
    Map<String, Object> v = OsvJson.object(o);
    records++;
    if (!OsvJson.text(v.get("withdrawn")).isEmpty()) {
      withdrawn++;
      return;
    }
    List<String> aliases = new ArrayList<>();
    OsvJson.array(v.get("aliases")).forEach(a -> aliases.add(OsvJson.text(a)));
    Advisory base =
        new Advisory(
            "",
            "",
            OsvJson.text(v.get("id")),
            aliases,
            severity(v),
            List.of(),
            List.of(),
            summary(v));
    boolean used = false;
    for (Object af : OsvJson.array(v.get("affected"))) {
      Advisory a = affected(OsvJson.object(af), base);
      if (a != null) {
        out.add(a);
        counts.merge(a.ecosystem(), 1, Integer::sum);
        used = true;
      }
    }
    String modified = OsvJson.text(v.get("modified"));
    if (used && modified.length() >= 10 && modified.substring(0, 10).compareTo(maxModified) > 0) {
      maxModified = modified.substring(0, 10);
    }
  }

  private static String summary(Map<String, Object> v) {
    String summary = OsvJson.text(v.get("summary"));
    if (!summary.isEmpty()) {
      return summary;
    }
    String d = OsvJson.text(v.get("details")).strip();
    return d.length() > 160 ? d.substring(0, 160) + "…" : d;
  }

  private boolean wanted(String eco, String name) {
    if (!ecosystems.contains(eco) || name.isEmpty()) {
      return false;
    }
    return onlyPackages.isEmpty()
        || onlyPackages.contains(VulnBundle.packageKey(eco, name))
        || onlyPackages.contains(artifactKey(eco, name));
  }

  /** {@code affected[]} 하나 → 공지 한 줄. 담지 않을 것이면 null. */
  private Advisory affected(Map<String, Object> a, Advisory base) {
    Map<String, Object> pkg = OsvJson.object(a.get("package"));
    String eco = OsvJson.text(pkg.get("ecosystem"));
    String name = OsvJson.text(pkg.get("name"));
    if (!wanted(eco, name)) {
      return null;
    }
    List<Advisory.Range> ranges = new ArrayList<>();
    for (Object ro : OsvJson.array(a.get("ranges"))) {
      Map<String, Object> r = OsvJson.object(ro);
      String type = OsvJson.text(r.get("type"));
      if (type.equals("ECOSYSTEM") || type.equals("SEMVER")) {
        ranges.addAll(ranges(OsvJson.array(r.get("events"))));
      }
    }
    List<String> versions = new ArrayList<>();
    if (ranges.isEmpty()) {
      OsvJson.array(a.get("versions")).forEach(x -> versions.add(OsvJson.text(x)));
    }
    if (ranges.isEmpty() && versions.isEmpty()) {
      return null;
    }
    String sev = base.severity();
    String ecoSev = OsvJson.text(OsvJson.object(a.get("ecosystem_specific")).get("severity"));
    if (sev.equals("UNKNOWN") && !ecoSev.isEmpty()) {
      sev = normalize(ecoSev);
    }
    return new Advisory(
        eco, name, base.id(), base.aliases(), sev, ranges, versions, base.summary());
  }

  /** {@code group:artifact} 를 artifactId 만으로도 거르게(좌표 group 을 모르는 근거용). */
  private static String artifactKey(String eco, String name) {
    int c = name.indexOf(':');
    return c < 0 ? "" : (eco + "::" + name.substring(c + 1)).toLowerCase(Locale.ROOT);
  }

  /** OSV 이벤트 → 범위. introduced 마다 새 범위, fixed·last_affected 가 닫는다. */
  static List<Advisory.Range> ranges(List<Object> events) {
    List<Advisory.Range> out = new ArrayList<>();
    String intro = null;
    for (Object eo : events) {
      Map<String, Object> e = OsvJson.object(eo);
      if (e.containsKey("introduced")) {
        if (intro != null) {
          out.add(new Advisory.Range(intro, "", ""));
        }
        intro = OsvJson.text(e.get("introduced"));
      } else if (e.containsKey("fixed")) {
        out.add(new Advisory.Range(intro == null ? "0" : intro, OsvJson.text(e.get("fixed")), ""));
        intro = null;
      } else if (e.containsKey("last_affected")) {
        out.add(
            new Advisory.Range(
                intro == null ? "0" : intro, "", OsvJson.text(e.get("last_affected"))));
        intro = null;
      } else if (e.containsKey("limit")) {
        out.add(new Advisory.Range(intro == null ? "0" : intro, OsvJson.text(e.get("limit")), ""));
        intro = null;
      }
    }
    if (intro != null) {
      out.add(new Advisory.Range(intro, "", ""));
    }
    return out;
  }

  private static String severity(Map<String, Object> v) {
    String db = OsvJson.text(OsvJson.object(v.get("database_specific")).get("severity"));
    if (!db.isEmpty()) {
      return normalize(db);
    }
    for (Object so : OsvJson.array(v.get("severity"))) {
      Map<String, Object> s = OsvJson.object(so);
      if (OsvJson.text(s.get("type")).startsWith("CVSS_V3")) {
        double score = Cvss3.baseScore(OsvJson.text(s.get("score")));
        if (score >= 0) {
          return Cvss3.rating(score);
        }
      }
    }
    return "UNKNOWN";
  }

  private static String normalize(String s) {
    String u = s.strip().toUpperCase(Locale.ROOT);
    return switch (u) {
      case "MODERATE" -> "MEDIUM";
      case "CRITICAL", "HIGH", "MEDIUM", "LOW" -> u;
      default -> "UNKNOWN";
    };
  }

  /** 지금까지 읽은 것으로 번들을 만든다. */
  public VulnBundle bundle(String built) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("as-of", maxModified.isEmpty() ? built : maxModified);
    meta.put("built", built);
    StringBuilder src = new StringBuilder("OSV");
    counts.forEach((k, n) -> src.append(' ').append(k).append('(').append(n).append(')'));
    meta.put("source", src.toString());
    return VulnBundle.of(out, meta);
  }

  /** 읽은 공지 수(철회 포함). */
  public int records() {
    return records;
  }

  /** 뺀 철회 공지 수. */
  public int withdrawn() {
    return withdrawn;
  }

  /** 담은 줄 수(공지 × 패키지). */
  public int kept() {
    return out.size();
  }
}
