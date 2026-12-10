package io.github.drsmin.sysmri.core.report;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * 파일 → 그 파일에 있는 노드(시작 줄 순). Git diff 의 줄과 변경요청의 {@code file:} 을 노드로 바꿀 때 쓴다. 경로는 분석 루트 기준이고, diff
 * 경로(저장소 루트 기준)와는 <b>뒤쪽이 겹치면</b> 같은 파일로 본다 — 분석 루트가 저장소의 하위 폴더여도 맞는다.
 */
final class FileIndex {

  /** 변경 지점이 될 수 있는 노드 종류(흐름 엣지가 붙는 것). */
  static final Set<NodeKind> CHANGEABLE =
      Set.of(NodeKind.FUNCTION, NodeKind.QUERY, NodeKind.ENTRYPOINT);

  private final Map<String, List<Located>> byFile = new TreeMap<>();
  private final Map<String, CodeNode> containers = new TreeMap<>();

  /** 노드와 그 시작 줄. */
  record Located(CodeNode node, int line) {}

  FileIndex(CodeGraph graph) {
    for (CodeNode n : graph.nodes().values()) {
      String file = file(n.location());
      if (file.isEmpty()) {
        continue;
      }
      if (n.kind() == NodeKind.CONTAINER && n.id().startsWith("file:")) {
        containers.put(file, n);
      } else if (CHANGEABLE.contains(n.kind())) {
        byFile.computeIfAbsent(file, k -> new ArrayList<>()).add(new Located(n, line(n)));
      }
    }
    byFile
        .values()
        .forEach(
            l -> l.sort(Comparator.comparingInt(Located::line).thenComparing(x -> x.node().id())));
  }

  /** 경로(저장소·분석 루트 어느 쪽 기준이든)를 분석 루트 기준 파일로. 뒤쪽이 가장 길게 겹치는 것, 없으면 빈 값. */
  Optional<String> resolve(String path) {
    String p = normalize(path);
    if (byFile.containsKey(p) || containers.containsKey(p)) {
      return Optional.of(p);
    }
    String best = null;
    for (String f : allFiles()) {
      boolean match = p.endsWith("/" + f) || f.endsWith("/" + p);
      if (match && (best == null || f.length() > best.length())) {
        best = f;
      }
    }
    return Optional.ofNullable(best);
  }

  /** 그 파일의 변경 가능한 노드(줄 순). */
  List<Located> nodesIn(String file) {
    return byFile.getOrDefault(file, List.of());
  }

  /** 그 파일의 파일 노드. */
  Optional<CodeNode> container(String file) {
    return Optional.ofNullable(containers.get(file));
  }

  private List<String> allFiles() {
    TreeMap<String, Boolean> all = new TreeMap<>();
    byFile.keySet().forEach(f -> all.put(f, true));
    containers.keySet().forEach(f -> all.put(f, true));
    return new ArrayList<>(all.keySet());
  }

  static String normalize(String path) {
    String p = path.replace('\\', '/').trim();
    while (p.startsWith("./")) {
      p = p.substring(2);
    }
    return p.startsWith("/") ? p.substring(1) : p;
  }

  static String file(String location) {
    int c = location.lastIndexOf(':');
    if (c > 0 && location.substring(c + 1).chars().allMatch(Character::isDigit)) {
      return location.substring(0, c);
    }
    return location;
  }

  static int line(CodeNode n) {
    int c = n.location().lastIndexOf(':');
    try {
      return c > 0 ? Integer.parseInt(n.location().substring(c + 1)) : 1;
    } catch (NumberFormatException e) {
      return 1;
    }
  }
}
