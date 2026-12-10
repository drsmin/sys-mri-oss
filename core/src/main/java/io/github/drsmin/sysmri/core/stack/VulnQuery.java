package io.github.drsmin.sysmri.core.stack;

import io.github.drsmin.sysmri.core.vuln.Advisory;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 취약점 찾기(D-066) — CLI {@code vulns}·MCP {@code vulnerabilities}·웹 {@code /api/vulns} 가 같은 질의를 쓴다.
 * 범위 {@code system} 은 이 시스템 근거와 맞은 것, {@code bundle} 은 번들 공지 전체에서 찾고 이 시스템이 걸렸는지를 붙인다. {@code
 * changes} 는 지난 번들 대비 새로 걸림·바뀜·해소(D-068).
 */
public final class VulnQuery {

  private VulnQuery() {}

  /** 심각도 하한·검색어(CVE·GHSA·좌표·요약·근거 파일 일부, 대소문자 무시)로 거른 이 시스템의 취약점. */
  public static List<StackVuln> system(TechStack s, String minSeverity, String q) {
    return filter(s.vulnerabilities(), minSeverity, q);
  }

  /** 유효한 예외로 가려진 취약점(D-070)을 같은 조건으로. */
  public static List<StackVuln> excepted(TechStack s, String minSeverity, String q) {
    return filter(s.exceptedVulnerabilities(), minSeverity, q);
  }

  private static List<StackVuln> filter(List<StackVuln> all, String minSeverity, String q) {
    int min = rank(minSeverity);
    String needle = needle(q);
    return all.stream()
        .filter(v -> Advisory.rank(v.match().advisory().severity()) >= min)
        .filter(
            v ->
                needle.isEmpty()
                    || (text(v.match().advisory())
                            + " "
                            + v.match().coord()
                            + " "
                            + v.location()
                            + " "
                            + exceptionText(v))
                        .toLowerCase(Locale.ROOT)
                        .contains(needle))
        .toList();
  }

  /** 지난 번들 대비 바뀐 근거(D-068)를 심각도 하한·검색어로 거른 것. 해소는 지난 번들의 공지로 거른다. */
  public static List<VulnChanges.Change> changes(TechStack s, String minSeverity, String q) {
    int min = rank(minSeverity);
    String needle = needle(q);
    return s.vulnChanges().changes().stream()
        .filter(c -> Advisory.rank(c.vuln().match().advisory().severity()) >= min)
        .filter(
            c ->
                needle.isEmpty()
                    || (text(c.vuln().match().advisory())
                            + " "
                            + c.vuln().match().coord()
                            + " "
                            + c.vuln().location()
                            + " "
                            + c.reason())
                        .toLowerCase(Locale.ROOT)
                        .contains(needle))
        .toList();
  }

  /** 번들 전체에서 찾은 공지(심각도 높은 순). */
  public static List<Advisory> bundle(TechStack s, String minSeverity, String q) {
    int min = rank(minSeverity);
    String needle = needle(q);
    return s.vulnBundle().advisories().stream()
        .filter(a -> Advisory.rank(a.severity()) >= min)
        .filter(
            a ->
                needle.isEmpty()
                    || (text(a) + " " + a.ecosystem() + ":" + a.pkg())
                        .toLowerCase(Locale.ROOT)
                        .contains(needle))
        .sorted(
            java.util.Comparator.comparing((Advisory a) -> -Advisory.rank(a.severity()))
                .thenComparing(Advisory::pkg)
                .thenComparing(Advisory::primaryId))
        .toList();
  }

  /**
   * JSON 모양 결과.
   *
   * @param scope {@code system}(기본)·{@code bundle}·{@code changes}
   * @param limit 보일 줄 상한(나머지는 total 로 개수만)
   */
  public static Map<String, Object> search(
      TechStack s, String scope, String minSeverity, String q, int limit) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("asOf", s.vulnAsOf());
    m.put("source", s.vulnBundle().meta().getOrDefault("source", ""));
    m.put("built", s.vulnBundle().meta().getOrDefault("built", ""));
    m.put("bundleSize", s.vulnBundle().advisories().size());
    boolean bundle = "bundle".equals(scope);
    boolean changes = "changes".equals(scope);
    m.put("scope", bundle ? "bundle" : changes ? "changes" : "system");
    previousInto(m, s.vulnChanges());
    exceptionsInto(m, s);
    List<Object> rows = new ArrayList<>();
    if (changes) {
      rows.addAll(changesInto(m, s, minSeverity, q, limit));
    } else if (bundle) {
      Map<String, List<StackVuln>> hits = new LinkedHashMap<>();
      s.allVulnerabilities()
          .forEach(
              v -> hits.computeIfAbsent(key(v.match().advisory()), k -> new ArrayList<>()).add(v));
      List<Advisory> found = bundle(s, minSeverity, q);
      m.put("total", found.size());
      for (Advisory a : found.stream().limit(limit).toList()) {
        Map<String, Object> o = StackMaps.advisory(a);
        List<StackVuln> h = hits.getOrDefault(key(a), List.of());
        o.put("affectsSystem", !h.isEmpty());
        if (!h.isEmpty()) {
          Set<String> where = new LinkedHashSet<>();
          h.forEach(v -> where.add(v.match().version() + " @ " + v.location()));
          o.put("systemHits", List.copyOf(where));
          o.put("modules", modules(h));
          o.put("excepted", h.stream().allMatch(StackVuln::excepted));
        }
        rows.add(o);
      }
    } else {
      List<StackVuln> found = system(s, minSeverity, q);
      m.put("total", found.size());
      m.put("bySeverity", bySeverity(found));
      m.put("modules", modules(found));
      for (StackVuln v : found.stream().limit(limit).toList()) {
        Map<String, Object> o = StackMaps.vuln(v);
        o.put("module", module(v.location()));
        rows.add(o);
      }
      List<StackVuln> ex = excepted(s, minSeverity, q);
      if (!s.exceptions().isEmpty()) {
        m.put("exceptedTotal", ex.size());
        List<Object> exRows = new ArrayList<>();
        for (StackVuln v : ex.stream().limit(limit).toList()) {
          Map<String, Object> o = StackMaps.vuln(v);
          o.put("module", module(v.location()));
          exRows.add(o);
        }
        m.put("excepted", exRows);
      }
    }
    m.put("items", rows);
    return m;
  }

  /** 지난 번들 대비(D-068): 지난 번들 머리말·종류별 개수·바뀐 근거. 지난 번들이 없으면 만드는 법만. */
  private static List<Object> changesInto(
      Map<String, Object> m, TechStack s, String minSeverity, String q, int limit) {
    List<Object> rows = new ArrayList<>();
    if (!s.vulnChanges().available()) {
      m.put(
          "hint",
          "견줄 지난 번들이 없다: --vuln-prev <지난 번들>(또는 환경 변수 SYSMRI_VULN_PREV)로 띄우면 새로 걸림·해소를 보인다");
      m.put("total", 0);
      return rows;
    }
    VulnChanges vc = s.vulnChanges();
    List<VulnChanges.Change> found = changes(s, minSeverity, q);
    m.put("total", found.size());
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (VulnChanges.Kind k : VulnChanges.Kind.values()) {
      counts.put(k.name(), (int) found.stream().filter(c -> c.kind() == k).count());
    }
    counts.put("UNCHANGED", vc.unchanged());
    m.put("counts", counts);
    Map<String, Integer> ads = new LinkedHashMap<>();
    vc.advisoryCounts().forEach((k, n) -> ads.put(k.name(), n));
    m.put("advisoryCounts", ads);
    for (VulnChanges.Change c : found.stream().limit(limit).toList()) {
      Map<String, Object> o = StackMaps.vuln(c.vuln());
      o.put("change", c.kind().name());
      o.put("reason", c.reason());
      o.put("module", module(c.vuln().location()));
      if (c.before() != null) {
        o.put("beforeSeverity", c.before().match().advisory().severity());
        o.put("beforeFixed", c.before().match().fixed());
      }
      rows.add(o);
    }
    return rows;
  }

  /** 예외 목록(D-070)과 jar 해시 대응표(D-069) 머리말. 없으면 실리지 않았다는 사실만. */
  private static void exceptionsInto(Map<String, Object> m, TechStack s) {
    m.put("exceptionsLoaded", !s.exceptions().isEmpty());
    if (!s.exceptions().isEmpty()) {
      Map<String, Object> e = new LinkedHashMap<>();
      e.put("today", s.exceptions().today().toString());
      e.put("entries", s.exceptions().entries().size());
      e.put("hidden", s.exceptedVulnerabilities().size());
      e.put(
          "expired",
          s.allVulnerabilities().stream()
              .filter(v -> v.exception() != null && !v.exception().active())
              .count());
      e.put(
          "expiresSoon",
          s.exceptedVulnerabilities().stream().filter(v -> v.exception().expiresSoon()).count());
      e.put("soonDays", s.exceptions().soonDays());
      List<Object> expiring = new ArrayList<>();
      for (VulnExceptions.Applied x : s.expiringExceptions()) {
        Map<String, Object> o = StackMaps.exception(x);
        o.put("covers", s.coveredBy(x.entry()));
        expiring.add(o);
      }
      e.put("expiring", expiring);
      List<Object> lapsed = new ArrayList<>();
      for (VulnExceptions.Applied x : s.expiredExceptions()) {
        Map<String, Object> o = StackMaps.exception(x);
        o.put("covers", s.coveredBy(x.entry()));
        lapsed.add(o);
      }
      e.put("lapsed", lapsed);
      List<Object> unused = new ArrayList<>();
      for (VulnExceptions.Entry x : s.unusedExceptions()) {
        Map<String, Object> o = StackMaps.exception(s.exceptions().state(x));
        unused.add(o);
      }
      e.put("unused", unused);
      m.put("exceptions", e);
    }
    if (!s.jarHashes().isEmpty() || !s.guessedJars().isEmpty()) {
      Map<String, Object> h = new LinkedHashMap<>();
      h.put("loaded", !s.jarHashes().isEmpty());
      h.put("hashes", s.jarHashes().hashes());
      h.put("resolved", s.hashResolvedJars());
      h.put("guessed", s.guessedJars().size());
      m.put("jarHashes", h);
    }
    if (!s.bomTable().isEmpty() || s.unversionedMaven() > 0) {
      Map<String, Object> h = new LinkedHashMap<>();
      h.put("loaded", !s.bomTable().isEmpty());
      h.put("boms", List.copyOf(s.bomTable().boms()));
      h.put("filled", s.evidenceWithBasis(TechStack.BASIS_BOM));
      h.put("pulled", s.evidenceWithBasis(TechStack.BASIS_BOM_PULL));
      h.put("unversioned", s.unversionedMaven());
      m.put("boms", h);
    }
  }

  private static String exceptionText(StackVuln v) {
    return v.exception() == null
        ? ""
        : v.exception().entry().approver() + " " + v.exception().entry().reason();
  }

  private static void previousInto(Map<String, Object> m, VulnChanges vc) {
    m.put("previousLoaded", vc.available());
    if (vc.available()) {
      Map<String, Object> p = new LinkedHashMap<>();
      p.put("asOf", vc.previous().asOf());
      p.put("source", vc.previous().meta().getOrDefault("source", ""));
      p.put("built", vc.previous().meta().getOrDefault("built", ""));
      p.put("bundleSize", vc.previous().advisories().size());
      p.put("reversed", vc.reversed());
      m.put("previous", p);
    }
  }

  /** 근거 경로의 첫 폴더(벤치 앱의 {@code bank-channel}) = 모듈. 폴더가 없으면 {@code (루트)}. */
  public static String module(String location) {
    int slash = location.indexOf('/');
    return slash < 0 ? "(루트)" : location.substring(0, slash);
  }

  private static List<String> modules(List<StackVuln> vs) {
    Set<String> out = new LinkedHashSet<>();
    vs.stream().map(v -> module(v.location())).sorted().forEach(out::add);
    return List.copyOf(out);
  }

  private static Map<String, Integer> bySeverity(List<StackVuln> vs) {
    Map<String, Integer> m = new LinkedHashMap<>();
    for (String sev : List.of("CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN")) {
      Set<String> ids = new LinkedHashSet<>();
      vs.stream()
          .filter(v -> v.match().advisory().severity().equals(sev))
          .forEach(v -> ids.add(v.match().advisory().id()));
      if (!ids.isEmpty()) {
        m.put(sev, ids.size());
      }
    }
    return m;
  }

  private static String key(Advisory a) {
    return a.ecosystem() + ":" + a.pkg() + ":" + a.id();
  }

  private static int rank(String minSeverity) {
    return minSeverity == null || minSeverity.isBlank()
        ? 0
        : Advisory.rank(minSeverity.strip().toUpperCase(Locale.ROOT));
  }

  private static String needle(String q) {
    return q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
  }

  private static String text(Advisory a) {
    return a.id() + " " + String.join(" ", a.aliases()) + " " + a.summary();
  }
}
