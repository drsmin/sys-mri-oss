package io.github.drsmin.sysmri.core.contrib;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.quality.QualityFact;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 그래프에서 담당을 셀 단위(D-127): 거래(진입점 → 호출·SQL 이 닿는 파일)와 파일별 최대 순환 복잡도(품질 사실 D-123). */
final class ContribUnits {

  /** 한 거래가 따라갈 최대 노드 수. */
  private static final int MAX_NODES = 3000;

  /** 거래 하나: 진입점 이름·진입점 파일·닿는 파일·테이블 쓰기. */
  record Tx(String name, String entryFile, Set<String> files, boolean writes) {}

  private ContribUnits() {}

  static List<Tx> transactions(CodeGraph g) {
    Map<String, List<String>> next = new HashMap<>();
    Set<String> writers = new HashSet<>();
    for (CodeEdge e : g.edges()) {
      switch (e.kind()) {
        case ROUTES_TO, CALLS, EXECUTES ->
            next.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e.to());
        case WRITES -> writers.add(e.from());
        default -> {}
      }
    }
    List<Tx> out = new ArrayList<>();
    for (CodeNode n : new TreeMap<>(g.nodes()).values()) {
      if (n.kind() != NodeKind.ENTRYPOINT) {
        continue;
      }
      Set<String> seen = new HashSet<>();
      Set<String> files = new TreeSet<>();
      boolean writes = false;
      Deque<String> todo = new ArrayDeque<>(List.of(n.id()));
      while (!todo.isEmpty() && seen.size() < MAX_NODES) {
        String id = todo.poll();
        if (!seen.add(id)) {
          continue;
        }
        writes |= writers.contains(id);
        CodeNode c = g.nodes().get(id);
        if (c != null) {
          String f = file(c.location());
          if (!f.isEmpty()) {
            files.add(f);
          }
        }
        todo.addAll(next.getOrDefault(id, List.of()));
      }
      out.add(new Tx(n.name(), file(n.location()), files, writes));
    }
    return out;
  }

  /** 파일 → 그 안 함수의 최대 순환 복잡도(품질 사실이 없으면 빈 지도). 시험 코드는 빼 "자주 바뀌는 복잡한 파일" 소견에 걸리지 않는다. */
  static Map<String, Integer> complexity(CodeGraph g) {
    Map<String, Integer> m = new HashMap<>();
    for (CodeNode n : g.nodes().values()) {
      if (!QualityFact.is(n)
          || !QualityFact.K_FILE.equals(n.attributes().get(QualityFact.KIND))
          || "true".equals(n.attributes().get(QualityFact.GENERATED))
          || "true".equals(n.attributes().get(QualityFact.TEST))) {
        continue;
      }
      int max = 0;
      for (QualityFact.Function f :
          QualityFact.parseFunctions(n.attributes().get(QualityFact.FUNCTIONS))) {
        max = Math.max(max, f.complexity());
      }
      m.put(n.name(), max);
    }
    return m;
  }

  /** 품질 사실(D-123)이 생성 코드로 본 파일(@Generated·DO NOT EDIT·MyBatis Generator). */
  static Set<String> generated(CodeGraph g) {
    Set<String> out = new HashSet<>();
    for (CodeNode n : g.nodes().values()) {
      if (QualityFact.is(n)
          && QualityFact.K_FILE.equals(n.attributes().get(QualityFact.KIND))
          && "true".equals(n.attributes().get(QualityFact.GENERATED))) {
        out.add(n.name());
      }
    }
    return out;
  }

  static String file(String location) {
    if (location == null) {
      return "";
    }
    int c = location.lastIndexOf(':');
    return c > 0 && location.substring(c + 1).chars().allMatch(Character::isDigit)
        ? location.substring(0, c)
        : location;
  }
}
