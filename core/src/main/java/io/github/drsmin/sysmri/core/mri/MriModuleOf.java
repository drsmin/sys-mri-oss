package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 노드 → 모듈(D-073 그림용). 모듈 목록은 난이도 집계(FR-111)의 것을 그대로 쓴다 — 표와 그림의 모듈 이름이 같다. 가장 긴 모듈 경로가 먼저 맞는다. 모듈 밖
 * 파일은 경로 첫 폴더, 위치가 없거나 스택 근거 노드면 빈 문자열.
 */
final class MriModuleOf {

  private final List<String> roots;

  MriModuleOf(List<ModuleScore> modules) {
    List<String> r = new ArrayList<>(modules.stream().map(ModuleScore::module).toList());
    r.sort(Comparator.comparingInt(String::length).reversed().thenComparing(s -> s));
    this.roots = List.copyOf(r);
  }

  String of(CodeNode n) {
    if (n == null || TechStack.isStackNode(n)) {
      return "";
    }
    String file = MriChapters.fileOf(n.location());
    if (file.isEmpty()) {
      return "";
    }
    for (String r : roots) {
      if (r.equals(".") || file.startsWith(r + "/")) {
        return r;
      }
    }
    int slash = file.indexOf('/');
    return slash < 0 ? "." : file.substring(0, slash);
  }
}
