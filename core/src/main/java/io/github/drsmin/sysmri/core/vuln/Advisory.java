package io.github.drsmin.sysmri.core.vuln;

import java.util.ArrayList;
import java.util.List;

/**
 * 오프라인 번들의 취약점 공지 하나 = 패키지 하나(D-066). OSV 의 {@code affected[]} 하나가 한 줄이 된다.
 *
 * @param ecosystem OSV 생태계({@code Maven}·{@code npm})
 * @param pkg 패키지({@code group:artifact} · npm 이름)
 * @param id 공지 id(예 {@code GHSA-…})
 * @param aliases 별칭(CVE 등)
 * @param severity {@code CRITICAL}·{@code HIGH}·{@code MEDIUM}·{@code LOW}·{@code UNKNOWN}
 * @param ranges 영향 범위(OR)
 * @param versions 범위 없이 낱개로 적힌 영향 버전
 * @param summary 한 줄 요약
 */
public record Advisory(
    String ecosystem,
    String pkg,
    String id,
    List<String> aliases,
    String severity,
    List<Range> ranges,
    List<String> versions,
    String summary) {

  public Advisory {
    aliases = List.copyOf(aliases);
    ranges = List.copyOf(ranges);
    versions = List.copyOf(versions);
  }

  /** 심각도 순서(높을수록 큰 수). */
  public static int rank(String severity) {
    return switch (severity) {
      case "CRITICAL" -> 4;
      case "HIGH" -> 3;
      case "MEDIUM" -> 2;
      case "LOW" -> 1;
      default -> 0;
    };
  }

  /**
   * 영향 범위 하나. {@code introduced} 이상(빈 값 = 처음부터), {@code fixed} 미만 또는 {@code lastAffected} 이하(둘 다 비면
   * 끝까지).
   */
  public record Range(String introduced, String fixed, String lastAffected) {

    boolean contains(String v) {
      if (!introduced.isEmpty()
          && !introduced.equals("0")
          && VulnVersion.compare(v, introduced) < 0) {
        return false;
      }
      if (!fixed.isEmpty()) {
        return VulnVersion.compare(v, fixed) < 0;
      }
      if (!lastAffected.isEmpty()) {
        return VulnVersion.compare(v, lastAffected) <= 0;
      }
      return true;
    }

    /** 번들 칸: {@code 시작..고침} · {@code 시작..=마지막} · {@code 시작..}. */
    String encode() {
      String from = introduced.isEmpty() ? "0" : introduced;
      if (!fixed.isEmpty()) {
        return from + ".." + fixed;
      }
      return lastAffected.isEmpty() ? from + ".." : from + "..=" + lastAffected;
    }

    static Range decode(String s) {
      int at = s.indexOf("..");
      if (at < 0) {
        throw new IllegalArgumentException("범위 형식(시작..끝): " + s);
      }
      String from = s.substring(0, at);
      String rest = s.substring(at + 2);
      if (rest.startsWith("=")) {
        return new Range(from, "", rest.substring(1));
      }
      return new Range(from, rest, "");
    }
  }

  /** 이 버전이 영향 받는가. */
  public boolean affects(String version) {
    if (versions.contains(version)) {
      return true;
    }
    for (Range r : ranges) {
      if (r.contains(version)) {
        return true;
      }
    }
    return false;
  }

  /** 이 버전에서 가장 가까운 고친 버전(그 버전보다 큰 {@code fixed} 중 가장 작은 것). 없으면 빈 값. */
  public String fixedAfter(String version) {
    String best = "";
    for (Range r : ranges) {
      if (r.contains(version) && !r.fixed().isEmpty()) {
        if (best.isEmpty() || VulnVersion.compare(r.fixed(), best) < 0) {
          best = r.fixed();
        }
      }
    }
    return best;
  }

  /** 보일 대표 이름: 첫 CVE 별칭, 없으면 id. */
  public String primaryId() {
    for (String a : aliases) {
      if (a.startsWith("CVE-")) {
        return a;
      }
    }
    return id;
  }

  /** CVE 별칭만. */
  public List<String> cves() {
    List<String> out = new ArrayList<>();
    if (id.startsWith("CVE-")) {
      out.add(id);
    }
    aliases.stream().filter(a -> a.startsWith("CVE-") && !out.contains(a)).forEach(out::add);
    return out;
  }
}
