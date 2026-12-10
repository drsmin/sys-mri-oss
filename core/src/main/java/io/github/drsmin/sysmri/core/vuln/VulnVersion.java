package io.github.drsmin.sysmri.core.vuln;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 취약점 범위 비교용 버전 순서(D-066). Maven·npm 둘 다 쓰는 단순화한 규칙: 마디는 숫자와 글자로 나누고, 숫자는 수로 비교, 글자(한정자)는 {@code
 * alpha < beta < milestone < rc < snapshot < (정식: 없음·ga·final·release) < post(PyPI) < sp} 순서, 모르는
 * 한정자는 정식과 같게 본다. 숫자 마디는 어떤 한정자보다 크다({@code 1.0-rc1 < 1.0 = 1.0.RELEASE < 1.0.1}). 모자란 마디는 숫자 쪽이면
 * 0, 한정자 쪽이면 정식으로 채운다.
 */
public final class VulnVersion {

  private static final int RELEASE = 60;

  private static final Map<String, Integer> QUALIFIERS =
      Map.ofEntries(
          Map.entry("alpha", 10),
          Map.entry("a", 10),
          Map.entry("beta", 20),
          Map.entry("b", 20),
          Map.entry("milestone", 30),
          Map.entry("m", 30),
          Map.entry("rc", 40),
          Map.entry("cr", 40),
          Map.entry("pre", 40),
          Map.entry("snapshot", 50),
          Map.entry("dev", 5),
          Map.entry("ga", RELEASE),
          Map.entry("final", RELEASE),
          Map.entry("release", RELEASE),
          Map.entry("post", 65),
          Map.entry("sp", 70));

  private VulnVersion() {}

  /** {@code a} 가 {@code b} 보다 앞이면 음수. */
  public static int compare(String a, String b) {
    List<Object> x = tokens(a);
    List<Object> y = tokens(b);
    for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
      Object p = i < x.size() ? x.get(i) : null;
      Object q = i < y.size() ? y.get(i) : null;
      int c = compareToken(p, q);
      if (c != 0) {
        return c;
      }
    }
    return 0;
  }

  private static int compareToken(Object p, Object q) {
    if (p == null && q == null) {
      return 0;
    }
    if (p == null) {
      return -compareToken(q, null);
    }
    if (p instanceof Long a) {
      if (q == null) {
        return Long.compare(a, 0);
      }
      return q instanceof Long b ? Long.compare(a, b) : 1;
    }
    int rank = (Integer) p;
    if (q == null) {
      return Integer.compare(rank, RELEASE);
    }
    return q instanceof Long ? -1 : Integer.compare(rank, (Integer) q);
  }

  /** 숫자 마디는 Long, 한정자는 순위 Integer. */
  private static List<Object> tokens(String v) {
    List<Object> out = new ArrayList<>();
    String s = v.strip().toLowerCase(Locale.ROOT);
    if (s.startsWith("v")) {
      s = s.substring(1);
    }
    int i = 0;
    while (i < s.length()) {
      char c = s.charAt(i);
      if (!Character.isLetterOrDigit(c)) {
        i++;
        continue;
      }
      int j = i;
      boolean digit = Character.isDigit(c);
      while (j < s.length()
          && Character.isLetterOrDigit(s.charAt(j))
          && Character.isDigit(s.charAt(j)) == digit) {
        j++;
      }
      String t = s.substring(i, j);
      if (digit) {
        out.add(Long.parseLong(t.length() > 18 ? t.substring(0, 18) : t));
      } else {
        out.add(QUALIFIERS.getOrDefault(t, RELEASE));
      }
      i = j;
    }
    return out;
  }
}
