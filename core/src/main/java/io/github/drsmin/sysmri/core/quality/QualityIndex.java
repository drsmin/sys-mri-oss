package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 코드 품질 판정(D-123)이 그래프에서 한 번 모아 두는 것: 파일 사실·중복·AS-IS 회귀 테스트, 호출(앞으로), SQL 쓰기, 파일 줄 → 함수 노드. */
final class QualityIndex {

  /** 파일 하나의 사실. */
  record FileInfo(
      String path,
      String lang,
      int lines,
      int loc,
      boolean test,
      boolean generated,
      List<QualityFact.Type> types,
      List<QualityFact.Function> functions,
      List<String> urls,
      java.util.Set<String> names) {}

  /** 중복 덩어리. */
  record Dup(int lines, List<String> at, String sample, String location) {}

  /** AS-IS 회귀 테스트(D-098) 설정 하나. */
  record Asis(String path, String tx, String handler) {}

  final CodeGraph g;
  final Map<String, FileInfo> files = new TreeMap<>();
  final List<Dup> dups = new ArrayList<>();
  final List<Asis> asis = new ArrayList<>();
  final Map<String, List<String>> callees = new HashMap<>();
  final Map<String, List<String>> entryRoutes = new HashMap<>();
  final Map<String, Boolean> writesQuery = new HashMap<>();
  private final Map<String, TreeMap<Integer, String>> functionsAt = new HashMap<>();

  QualityIndex(CodeGraph g) {
    this.g = g;
    for (CodeNode n : new TreeMap<>(g.nodes()).values()) {
      node(n);
    }
    for (CodeEdge e : g.edges()) {
      edge(e);
    }
  }

  private void node(CodeNode n) {
    if (QualityFact.is(n)) {
      fact(n);
    } else if (n.kind() == NodeKind.FUNCTION) {
      int c = n.location().lastIndexOf(':');
      if (c > 0) {
        try {
          functionsAt
              .computeIfAbsent(n.location().substring(0, c), k -> new TreeMap<>())
              .putIfAbsent(Integer.parseInt(n.location().substring(c + 1)), n.id());
        } catch (NumberFormatException e) {
          // 줄 없는 위치는 담은 곳으로 쓰지 않는다
        }
      }
    }
  }

  private void fact(CodeNode n) {
    Map<String, String> a = n.attributes();
    switch (a.getOrDefault(QualityFact.KIND, "")) {
      case QualityFact.K_FILE ->
          files.put(
              n.name(),
              new FileInfo(
                  n.name(),
                  n.language(),
                  num(a.get(QualityFact.LINES)),
                  num(a.get(QualityFact.LOC)),
                  "true".equals(a.get(QualityFact.TEST)),
                  "true".equals(a.get(QualityFact.GENERATED)),
                  QualityFact.parseTypes(a.get(QualityFact.TYPES)),
                  QualityFact.parseFunctions(a.get(QualityFact.FUNCTIONS)),
                  split(a.get(QualityFact.URLS), "\\|"),
                  new java.util.HashSet<>(split(a.get(QualityFact.NAMES), " "))));
      case QualityFact.K_DUP ->
          dups.add(
              new Dup(
                  num(a.get(QualityFact.DUP_LINES)),
                  split(a.get(QualityFact.DUP_AT), ","),
                  a.getOrDefault(QualityFact.DUP_SAMPLE, ""),
                  n.location()));
      case QualityFact.K_ASIS ->
          asis.add(
              new Asis(
                  n.location().replaceAll(":\\d+$", ""),
                  a.getOrDefault(QualityFact.TX, ""),
                  a.getOrDefault(QualityFact.HANDLER, "")));
      default -> {}
    }
  }

  private void edge(CodeEdge e) {
    switch (e.kind()) {
      case CALLS, EXECUTES -> callees.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e.to());
      case ROUTES_TO -> {
        CodeNode from = g.nodes().get(e.from());
        if (from != null && from.kind() == NodeKind.ENTRYPOINT) {
          entryRoutes.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e.from());
        } else {
          callees.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e.to());
        }
      }
      case WRITES -> writesQuery.put(e.from(), true);
      default -> {}
    }
  }

  static int num(String s) {
    try {
      return s == null ? 0 : Integer.parseInt(s.trim());
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static List<String> split(String s, String sep) {
    return s == null || s.isEmpty() ? List.of() : List.of(s.split(sep));
  }

  static String path(String location) {
    int c = location.lastIndexOf(':');
    return c < 0 ? location : location.substring(0, c);
  }

  static int line(String location) {
    int c = location.lastIndexOf(':');
    return c < 0 ? 0 : num(location.substring(c + 1));
  }

  /** 시험 코드 파일인가(사실이 없으면 경로로). */
  boolean testFile(String path) {
    FileInfo f = files.get(path);
    return f != null ? f.test() : QualityScan.testPath(path);
  }

  /** 그래프 함수 노드가 있는 줄을 담은 품질 함수(가장 좁은 것, 없으면 null). */
  QualityFact.Function span(String location) {
    FileInfo f = files.get(path(location));
    int l = line(location);
    QualityFact.Function best = null;
    for (QualityFact.Function fn : f == null ? List.<QualityFact.Function>of() : f.functions()) {
      if (fn.start() <= l && l <= fn.end() && (best == null || fn.span() < best.span())) {
        best = fn;
      }
    }
    return best;
  }

  /** 품질 함수 범위의 첫 그래프 함수 노드(없으면 null). */
  String node(String path, QualityFact.Function fn) {
    TreeMap<Integer, String> at = functionsAt.get(path);
    if (at == null) {
      return null;
    }
    Map.Entry<Integer, String> e = at.ceilingEntry(fn.start());
    return e != null && e.getKey() <= fn.end() ? e.getValue() : null;
  }
}
