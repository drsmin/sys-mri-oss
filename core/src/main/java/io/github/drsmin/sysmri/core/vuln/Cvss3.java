package io.github.drsmin.sysmri.core.vuln;

import java.util.HashMap;
import java.util.Map;

/** CVSS 3.x 벡터의 기본 점수(FIRST 명세 공식). OSV 에 GHSA 심각도가 없을 때만 쓴다(D-066). */
final class Cvss3 {

  private Cvss3() {}

  /** 벡터 → 기본 점수 0~10. 읽지 못하면 -1. */
  static double baseScore(String vector) {
    Map<String, String> m = new HashMap<>();
    for (String part : vector.split("/")) {
      int c = part.indexOf(':');
      if (c > 0) {
        m.put(part.substring(0, c), part.substring(c + 1));
      }
    }
    if (!vector.startsWith("CVSS:3")) {
      return -1;
    }
    try {
      boolean changed = "C".equals(m.get("S"));
      double av = pick(m.get("AV"), "N", .85, "A", .62, "L", .55, "P", .2);
      double ac = pick(m.get("AC"), "L", .77, "H", .44);
      double pr =
          changed
              ? pick(m.get("PR"), "N", .85, "L", .68, "H", .5)
              : pick(m.get("PR"), "N", .85, "L", .62, "H", .27);
      double ui = pick(m.get("UI"), "N", .85, "R", .62);
      double c = pick(m.get("C"), "H", .56, "L", .22, "N", 0);
      double i = pick(m.get("I"), "H", .56, "L", .22, "N", 0);
      double a = pick(m.get("A"), "H", .56, "L", .22, "N", 0);
      double iss = 1 - (1 - c) * (1 - i) * (1 - a);
      double impact = changed ? 7.52 * (iss - .029) - 3.25 * Math.pow(iss - .02, 15) : 6.42 * iss;
      double exploit = 8.22 * av * ac * pr * ui;
      if (impact <= 0) {
        return 0;
      }
      double raw = changed ? 1.08 * (impact + exploit) : impact + exploit;
      return roundUp(Math.min(raw, 10));
    } catch (IllegalArgumentException e) {
      return -1;
    }
  }

  static String rating(double score) {
    if (score >= 9) {
      return "CRITICAL";
    }
    if (score >= 7) {
      return "HIGH";
    }
    if (score >= 4) {
      return "MEDIUM";
    }
    return score > 0 ? "LOW" : "UNKNOWN";
  }

  private static double roundUp(double x) {
    long n = Math.round(x * 100000);
    return n % 10000 == 0 ? n / 100000.0 : (Math.floor(n / 10000.0) + 1) / 10.0;
  }

  private static double pick(String v, Object... pairs) {
    for (int k = 0; k < pairs.length; k += 2) {
      if (pairs[k].equals(v)) {
        return (Double) (pairs[k + 1] instanceof Integer n ? n.doubleValue() : pairs[k + 1]);
      }
    }
    throw new IllegalArgumentException("CVSS 값: " + v);
  }
}
