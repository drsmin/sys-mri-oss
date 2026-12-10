package io.github.drsmin.sysmri.core.stack;

import io.github.drsmin.sysmri.core.vuln.Advisory;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.core.vuln.VulnVersion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 취약점 번들 두 판 비교(D-068). 같은 그래프를 지난 번들과 이번 번들로 각각 맞춰, 근거 하나(공지·좌표·버전·위치)마다 새로 걸림·바뀜·해소를 가른다. 폐쇄망에서
 * 번들을 정기 반입한 뒤 "이번에 새로 생긴 것"을 보고하는 용도다.
 */
public final class VulnChanges {

  /** 바뀐 종류. 보이는 순서도 이 순서다. */
  public enum Kind {
    /** 지난 번들로는 안 걸리고 이번 번들로 걸린다. */
    NEW,
    /** 둘 다 걸리지만 심각도·고친 버전이 바뀌었다. */
    CHANGED,
    /** 지난 번들로는 걸렸고 이번 번들로는 안 걸린다. */
    RESOLVED
  }

  /**
   * 바뀐 근거 하나.
   *
   * @param kind 종류
   * @param vuln 이번 번들로 맞은 것(해소면 지난 번들로 맞은 것)
   * @param before 바뀜이면 지난 번들로 맞은 것, 아니면 null
   * @param reason 사유 한 줄(새 공지·영향 범위 넓어짐·심각도 HIGH → CRITICAL·공지 빠짐 …)
   */
  public record Change(Kind kind, StackVuln vuln, StackVuln before, String reason) {}

  private static final VulnChanges NONE =
      new VulnChanges(VulnBundle.empty(), VulnBundle.empty(), List.of(), 0);

  private final VulnBundle previous;
  private final VulnBundle current;
  private final List<Change> changes;
  private final int unchanged;

  private VulnChanges(
      VulnBundle previous, VulnBundle current, List<Change> changes, int unchanged) {
    this.previous = previous;
    this.current = current;
    this.changes = List.copyOf(changes);
    this.unchanged = unchanged;
  }

  /** 지난 번들이 없을 때. */
  public static VulnChanges none() {
    return NONE;
  }

  /**
   * 지난 번들로 맞춘 근거와 이번 번들로 맞춘 근거를 견준다.
   *
   * @param before 지난 번들로 맞은 것
   * @param previous 지난 번들
   * @param after 이번 번들로 맞은 것
   * @param current 이번 번들
   */
  public static VulnChanges of(
      List<StackVuln> before, VulnBundle previous, List<StackVuln> after, VulnBundle current) {
    Map<String, StackVuln> old = index(before);
    Map<String, StackVuln> now = index(after);
    Set<String> prevAds = advisoryKeys(previous);
    Set<String> curAds = advisoryKeys(current);
    List<Change> out = new ArrayList<>();
    int same = 0;
    for (Map.Entry<String, StackVuln> e : now.entrySet()) {
      StackVuln v = e.getValue();
      StackVuln was = old.get(e.getKey());
      if (was == null) {
        out.add(
            new Change(
                Kind.NEW,
                v,
                null,
                prevAds.contains(adKey(v.match().advisory())) ? "영향 범위 넓어짐(공지 수정)" : "새 공지"));
        continue;
      }
      String why = difference(was, v);
      if (why.isEmpty()) {
        same++;
      } else {
        out.add(new Change(Kind.CHANGED, v, was, why));
      }
    }
    for (Map.Entry<String, StackVuln> e : old.entrySet()) {
      if (!now.containsKey(e.getKey())) {
        StackVuln v = e.getValue();
        out.add(
            new Change(
                Kind.RESOLVED,
                v,
                null,
                curAds.contains(adKey(v.match().advisory()))
                    ? "영향 범위 좁아짐(공지 수정)"
                    : "공지 빠짐(철회·삭제)"));
      }
    }
    out.sort(
        Comparator.comparing(Change::kind)
            .thenComparing(Change::vuln, TechStack.VULN_ORDER)
            .thenComparing(c -> c.vuln().location()));
    return new VulnChanges(previous, current, out, same);
  }

  private static String difference(StackVuln was, StackVuln now) {
    List<String> why = new ArrayList<>();
    String s0 = was.match().advisory().severity();
    String s1 = now.match().advisory().severity();
    if (!s0.equals(s1)) {
      why.add("심각도 " + s0 + " → " + s1);
    }
    String f0 = was.match().fixed();
    String f1 = now.match().fixed();
    if (!f0.equals(f1)) {
      if (f0.isEmpty()) {
        why.add("고친 버전 나옴 " + f1);
      } else if (f1.isEmpty()) {
        why.add("고친 버전 없어짐(지난 " + f0 + ")");
      } else {
        why.add("고친 버전 " + f0 + " → " + f1 + (VulnVersion.compare(f1, f0) > 0 ? "(더 올려야 한다)" : ""));
      }
    }
    return String.join(" · ", why);
  }

  private static Map<String, StackVuln> index(List<StackVuln> vs) {
    Map<String, StackVuln> m = new LinkedHashMap<>();
    for (StackVuln v : vs) {
      m.putIfAbsent(key(v), v);
    }
    return m;
  }

  private static String key(StackVuln v) {
    return String.join(
        "\t", v.match().advisory().id(), v.match().coord(), v.match().version(), v.location());
  }

  private static Set<String> advisoryKeys(VulnBundle b) {
    Set<String> s = new HashSet<>();
    b.advisories().forEach(a -> s.add(adKey(a)));
    return s;
  }

  private static String adKey(Advisory a) {
    return a.ecosystem() + ":" + a.pkg() + ":" + a.id();
  }

  /** 지난 번들이 실렸나. */
  public boolean available() {
    return !previous.isEmpty();
  }

  /** 지난 번들. */
  public VulnBundle previous() {
    return previous;
  }

  /** 이번 번들. */
  public VulnBundle current() {
    return current;
  }

  /** 바뀐 근거 전부(새로 걸림 → 바뀜 → 해소, 그 안은 심각도 순). */
  public List<Change> changes() {
    return changes;
  }

  /** 한 종류만. */
  public List<Change> changes(Kind kind) {
    return changes.stream().filter(c -> c.kind() == kind).toList();
  }

  /** 둘 다 같게 걸린 근거 수. */
  public int unchanged() {
    return unchanged;
  }

  /** 지난 번들 기준일이 이번 것보다 늦다(두 파일을 바꿔 준 듯). */
  public boolean reversed() {
    String p = previous.asOf();
    String c = current.asOf();
    return !p.isEmpty() && !c.isEmpty() && p.compareTo(c) > 0;
  }

  /** 종류마다 서로 다른 공지 수(보고용 머리 숫자). */
  public Map<Kind, Integer> advisoryCounts() {
    Map<Kind, Integer> m = new LinkedHashMap<>();
    for (Kind k : Kind.values()) {
      m.put(
          k,
          (int) changes(k).stream().map(c -> c.vuln().match().advisory().id()).distinct().count());
    }
    return m;
  }
}
