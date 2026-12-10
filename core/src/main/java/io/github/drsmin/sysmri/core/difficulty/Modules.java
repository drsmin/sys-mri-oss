package io.github.drsmin.sysmri.core.difficulty;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 파일 → 모듈(FR-111). 모듈 = 표지 파일({@code pom.xml} 등, 가중치 파일 {@code module.markers})이 있는 가장 가까운 폴더. 표지가
 * 하나도 없으면 경로 첫 폴더, 루트 파일은 {@code .}. 표지는 그래프 노드 위치에 나온 파일에서 찾는다(언어 플러그인이 빌드 파일을 기술 스택 근거로 남긴다,
 * D-022) — core 는 빌드 도구를 모른다.
 */
final class Modules {

  /** 루트 모듈 이름. */
  static final String ROOT = ".";

  private static final Pattern LINE_SUFFIX = Pattern.compile(":\\d+$");

  /** 긴 것부터(가장 가까운 폴더가 먼저 맞게). */
  private final List<String> roots;

  private Modules(List<String> roots) {
    this.roots = roots;
  }

  static Modules of(CodeGraph graph, List<String> markers) {
    Set<String> roots = new TreeSet<>();
    Set<String> names = Set.copyOf(markers);
    for (CodeNode n : graph.nodes().values()) {
      String file = fileOf(n.location());
      int slash = file.lastIndexOf('/');
      String base = file.substring(slash + 1);
      if (!file.isEmpty() && names.contains(base)) {
        roots.add(slash < 0 ? ROOT : file.substring(0, slash));
      }
    }
    List<String> ordered = new ArrayList<>(roots);
    ordered.sort(Comparator.comparingInt(String::length).reversed().thenComparing(s -> s));
    return new Modules(ordered);
  }

  /** 위치({@code 파일:줄})에서 파일 부분. 위치가 없으면 빈 문자열. */
  static String fileOf(String location) {
    if (location == null || location.isBlank()) {
      return "";
    }
    return LINE_SUFFIX.matcher(location.trim()).replaceFirst("");
  }

  String moduleOf(String file) {
    for (String r : roots) {
      if (r.equals(ROOT) || file.startsWith(r + "/")) {
        return r;
      }
    }
    int slash = file.indexOf('/');
    return slash < 0 ? ROOT : file.substring(0, slash);
  }
}
