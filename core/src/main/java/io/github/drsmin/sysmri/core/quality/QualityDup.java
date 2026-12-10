package io.github.drsmin.sysmri.core.quality;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 파일 사이·파일 안 중복 코드(D-123). 주석을 지우고 공백을 모두 뺀 "의미 있는 줄"(괄호만 있는 줄·import·애노테이션 한 줄 빼고)을 {@link #MIN} 줄
 * 창으로 해시해, 같은 창이 두 곳 이상이면 앞뒤로 같은 데까지 늘려 덩어리 하나로 본다. 변수 이름만 바꾼 복사(2형)는 못 잡는다.
 */
final class QualityDup {

  /** 싣는 덩어리의 최소 의미 줄(기준 {@code quality.dup.lines} 는 이 이상만 뜻이 있다). */
  static final int MIN = 8;

  /** 한 창이 이보다 많이 나오면 틀에 박힌 코드(접근자 등)로 보고 건너뛴다. */
  private static final int BUCKET_MAX = 30;

  private static final Pattern TRIVIAL =
      Pattern.compile(
          "^(?:[{}()\\[\\];,]*|import.*|package.*|from\\S*import.*|@\\w+(?:\\(.*\\))?|else\\{?|try\\{?|\\}else\\{?|\\}catch.*|\\}finally\\{|return;|break;|pass|\"\"\"|'''|\\*.*|//.*|#.*)$");

  /** 파일 하나의 의미 있는 줄. */
  record Source(String path, List<String> norm, List<Integer> lines) {}

  /** 덩어리 하나: 의미 줄 수·첫 줄 견본·자리({@code 경로 → [시작, 끝]}, 원문 줄). */
  record Clone(int length, String sample, List<String> at) {}

  private QualityDup() {}

  static Source source(String path, List<String> rawLines) {
    List<String> norm = new ArrayList<>();
    List<Integer> lines = new ArrayList<>();
    for (int i = 0; i < rawLines.size(); i++) {
      String n = rawLines.get(i).replaceAll("\\s+", "");
      if (!n.isEmpty() && !TRIVIAL.matcher(n).matches()) {
        norm.add(n);
        lines.add(i + 1);
      }
    }
    return new Source(path, norm, lines);
  }

  static List<Clone> find(List<Source> sources) {
    Map<Long, List<int[]>> buckets = new HashMap<>();
    for (int f = 0; f < sources.size(); f++) {
      List<String> n = sources.get(f).norm();
      for (int p = 0; p + MIN <= n.size(); p++) {
        buckets.computeIfAbsent(hash(n, p), k -> new ArrayList<>()).add(new int[] {f, p});
      }
    }
    Map<String, TreeSet<String>> classes = new LinkedHashMap<>();
    Map<String, int[]> lengths = new HashMap<>();
    for (List<int[]> occ : buckets.values()) {
      if (occ.size() < 2 || occ.size() > BUCKET_MAX) {
        continue;
      }
      for (int x = 0; x < occ.size(); x++) {
        for (int y = x + 1; y < occ.size(); y++) {
          pair(sources, occ.get(x), occ.get(y), classes, lengths);
        }
      }
    }
    List<Clone> out = new ArrayList<>();
    classes.forEach(
        (key, at) -> {
          int[] len = lengths.get(key);
          out.add(new Clone(len[0], sources.get(len[1]).norm().get(len[2]), List.copyOf(at)));
        });
    out.sort(
        (a, b) ->
            a.length() != b.length()
                ? Integer.compare(b.length(), a.length())
                : a.at().get(0).compareTo(b.at().get(0)));
    return out;
  }

  private static void pair(
      List<Source> sources,
      int[] a,
      int[] b,
      Map<String, TreeSet<String>> classes,
      Map<String, int[]> lengths) {
    List<String> na = sources.get(a[0]).norm();
    List<String> nb = sources.get(b[0]).norm();
    if (a[1] > 0 && b[1] > 0 && na.get(a[1] - 1).equals(nb.get(b[1] - 1))) {
      return; // 앞에서 시작한 덩어리의 가운데
    }
    int len = 0;
    while (a[1] + len < na.size()
        && b[1] + len < nb.size()
        && na.get(a[1] + len).equals(nb.get(b[1] + len))
        && !(a[0] == b[0] && a[1] + len >= b[1])) {
      len++;
    }
    if (len < MIN) {
      return;
    }
    String key = String.join("\n", na.subList(a[1], a[1] + len));
    String hk = Integer.toHexString(key.hashCode()) + ":" + len;
    TreeSet<String> at = classes.computeIfAbsent(hk, k -> new TreeSet<>());
    at.add(where(sources.get(a[0]), a[1], len));
    at.add(where(sources.get(b[0]), b[1], len));
    lengths.putIfAbsent(hk, new int[] {len, a[0], a[1]});
  }

  private static String where(Source s, int p, int len) {
    return s.path() + ":" + s.lines().get(p) + "-" + s.lines().get(p + len - 1);
  }

  private static long hash(List<String> n, int p) {
    long h = 1125899906842597L;
    for (int i = p; i < p + MIN; i++) {
      h = 31 * h + n.get(i).hashCode();
    }
    return h;
  }

  /** 자리 목록 → 파일별 원문 줄 수(겹침 합침). */
  static Map<String, Integer> coveredLines(List<List<String>> ats) {
    Map<String, TreeMap<Integer, Integer>> ranges = new TreeMap<>();
    for (List<String> at : ats) {
      for (String w : at) {
        int c = w.lastIndexOf(':');
        String[] r = w.substring(c + 1).split("-");
        ranges
            .computeIfAbsent(w.substring(0, c), k -> new TreeMap<>())
            .merge(Integer.parseInt(r[0]), Integer.parseInt(r[1]), Math::max);
      }
    }
    Map<String, Integer> out = new TreeMap<>();
    ranges.forEach((path, rs) -> out.put(path, union(rs)));
    return out;
  }

  private static int union(TreeMap<Integer, Integer> rs) {
    int total = 0;
    int curS = -1;
    int curE = -1;
    for (Map.Entry<Integer, Integer> e : rs.entrySet()) {
      if (e.getKey() > curE) {
        total += curE >= curS && curS > 0 ? curE - curS + 1 : 0;
        curS = e.getKey();
        curE = e.getValue();
      } else {
        curE = Math.max(curE, e.getValue());
      }
    }
    return total + (curS > 0 ? curE - curS + 1 : 0);
  }
}
