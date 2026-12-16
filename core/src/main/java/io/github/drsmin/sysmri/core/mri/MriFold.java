package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 큰 시스템에서 그림 상자 수를 상한 안으로 접는 규칙(D-073). ① 상한 이하면 그대로. ② 넘으면 모듈 경로를 앞에서 d 단계만 남겨 묶는다 — 상한 안에 드는 가장
 * 깊은 d. ③ 첫 폴더로도 넘으면 크기(노드 수) 큰 묶음 {@code max-1} 개만 두고 나머지는 "기타 모듈" 하나로. 같은 입력이면 같은 묶음이 나온다.
 */
final class MriFold {

  private final Map<String, String> groupOf;
  private final Map<String, List<String>> members;
  private final String note;

  private MriFold(Map<String, String> groupOf, String note) {
    this.groupOf = groupOf;
    this.note = note;
    this.members = new TreeMap<>();
    groupOf.forEach((m, g) -> members.computeIfAbsent(g, k -> new ArrayList<>()).add(m));
  }

  /**
   * @param sizes 모듈 → 크기(첫 칸 = 노드 수)
   * @param max 상자 상한
   */
  static MriFold of(Map<String, int[]> sizes, int max) {
    Map<String, String> id = new TreeMap<>();
    sizes.keySet().forEach(m -> id.put(m, m));
    if (sizes.size() <= max) {
      return new MriFold(id, "");
    }
    int depth = sizes.keySet().stream().mapToInt(m -> m.split("/").length).max().orElse(1);
    for (int d = depth - 1; d >= 1; d--) {
      Map<String, String> g = new TreeMap<>();
      for (String m : sizes.keySet()) {
        g.put(m, prefix(m, d));
      }
      long n = g.values().stream().distinct().count();
      if (n <= max && n >= 2) {
        return new MriFold(
            g, f(" 모듈 {0}개를 앞 {1}단계 폴더 기준 {2}묶음으로 접었다(상자 상한 {3}).", sizes.size(), d, n, max));
      }
    }
    long first = sizes.keySet().stream().map(m -> prefix(m, 1)).distinct().count();
    return top(sizes, max, first >= 2 ? 1 : depth);
  }

  /**
   * 첫 폴더로 묶어도 넘치면(또는 모두 한 폴더 아래라 묶음이 하나뿐이면 모듈 그대로): 큰 묶음만 두고 나머지는 "기타 모듈".
   *
   * @param level 묶는 폴더 단계
   */
  private static MriFold top(Map<String, int[]> sizes, int max, int level) {
    Map<String, Integer> size = new TreeMap<>();
    sizes.forEach((m, s) -> size.merge(prefix(m, level), s[0], Integer::sum));
    List<String> keys = new ArrayList<>(size.keySet());
    keys.sort(
        Comparator.comparingInt((String k) -> -size.get(k))
            .thenComparing(Comparator.naturalOrder()));
    List<String> keep = keys.subList(0, max - 1);
    Map<String, String> g = new TreeMap<>();
    for (String m : sizes.keySet()) {
      String k = prefix(m, level);
      g.put(m, keep.contains(k) ? k : MriModuleMap.OTHER);
    }
    long folded = g.values().stream().filter(MriModuleMap.OTHER::equals).count();
    return new MriFold(
        g,
        level == 1
            ? f(
                " 모듈 {0}개를 첫 폴더 기준으로 묶고, 큰 묶음 {1}개 밖의 모듈 {2}개는 '기타 모듈' 하나로 접었다.",
                sizes.size(), max - 1, folded)
            : f(
                " 모듈 {0}개 가운데 큰 모듈 {1}개 밖의 모듈 {2}개는 '기타 모듈' 하나로 접었다.",
                sizes.size(), max - 1, folded));
  }

  static String prefix(String module, int d) {
    String[] seg = module.split("/");
    if (seg.length <= d) {
      return module;
    }
    return String.join("/", Arrays.copyOf(seg, d));
  }

  String group(String module) {
    return groupOf.getOrDefault(module, module);
  }

  List<String> groups() {
    return List.copyOf(members.keySet());
  }

  List<String> members(String group) {
    return members.getOrDefault(group, List.of());
  }

  /** 접었으면 그 규칙 문장(앞에 공백), 아니면 빈 문자열. */
  String note() {
    return note;
  }
}
