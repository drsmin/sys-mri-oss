package io.github.drsmin.sysmri.core.stack;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.vuln.BomTable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * BOM 표를 스택 근거에 얹는다(D-094). 그래프는 그대로 두고 물을 때 바꾼다 — 표를 새로 반입하면 재분석 없이 반영된다(jar 해시 D-069 와 같은 방식).
 *
 * <ol>
 *   <li>빌드 파일마다 그 파일과 위 폴더 빌드 파일들의 BOM 근거(표에 있는 좌표·버전: Boot 부모·import BOM·Gradle Boot 플러그인)를 모은다.
 *       같은 파일 것이 먼저, 그다음 가까운 위 폴더 순. 한 파일 안은 줄 순.
 *   <li>버전 없는 근거({@code -})는 처음 고정하는 BOM 의 버전으로 채운다(근거 종류 {@value TechStack#BASIS_BOM}).
 *   <li>test 범위가 아닌 근거가 BOM 아래에서 끌어오는 라이브러리를 근거로 더한다(근거 종류 {@value TechStack#BASIS_BOM_PULL}, 위치는
 *       끌어오는 의존성 줄). 그 파일에 이미 적힌 좌표는 더하지 않는다.
 * </ol>
 */
final class BomApply {

  private BomApply() {}

  /** BOM 근거 하나. */
  private record Bom(String coord, String version, String file, int line) {

    String label() {
      return coord.substring(coord.lastIndexOf(':') + 1) + " " + version;
    }
  }

  static List<CodeNode> apply(List<CodeNode> nodes, BomTable boms, ArtifactLabels labels) {
    if (boms.isEmpty()) {
      return nodes;
    }
    Map<String, List<Bom>> byFile = bomsByFile(nodes, boms);
    if (byFile.isEmpty()) {
      return nodes;
    }
    Map<String, Set<String>> declared = new LinkedHashMap<>();
    nodes.forEach(n -> declared.computeIfAbsent(file(n), k -> new HashSet<>()).addAll(coords(n)));
    List<CodeNode> out = new ArrayList<>();
    Map<String, Set<String>> pulled = new LinkedHashMap<>();
    for (CodeNode n : nodes) {
      List<Bom> chain = chain(file(n), byFile);
      CodeNode filled = chain.isEmpty() ? n : fill(n, chain, boms);
      out.add(filled);
      if (chain.isEmpty() || "test".equals(n.attributes().get(TechStack.SCOPE))) {
        continue;
      }
      Set<String> mine = pulled.computeIfAbsent(file(n), k -> new HashSet<>());
      for (CodeNode p : pulls(filled, chain, boms, labels)) {
        String c = p.attributes().get(TechStack.COORD);
        if (!declared.get(file(n)).contains(c) && mine.add(c)) {
          out.add(p);
        }
      }
    }
    return out;
  }

  /** 파일마다 BOM 근거(표에 있는 좌표·버전), 줄 순. */
  private static Map<String, List<Bom>> bomsByFile(List<CodeNode> nodes, BomTable boms) {
    Map<String, List<Bom>> byFile = new LinkedHashMap<>();
    for (CodeNode n : nodes) {
      String v = n.attributes().getOrDefault(TechStack.VERSION, "-");
      for (String c : coords(n)) {
        if (boms.isBom(c, v)) {
          byFile
              .computeIfAbsent(file(n), k -> new ArrayList<>())
              .add(new Bom(c, v, file(n), line(n)));
        }
      }
    }
    byFile.values().forEach(l -> l.sort(Comparator.comparingInt(Bom::line)));
    return byFile;
  }

  /** 이 파일에 걸리는 BOM: 같은 파일 → 가까운 위 폴더의 빌드 파일 순. */
  private static List<Bom> chain(String file, Map<String, List<Bom>> byFile) {
    List<Bom> out = new ArrayList<>(byFile.getOrDefault(file, List.of()));
    String dir = parent(file);
    while (dir != null) {
      for (Map.Entry<String, List<Bom>> e : byFile.entrySet()) {
        if (!e.getKey().equals(file) && dir.equals(parent(e.getKey()))) {
          out.addAll(e.getValue());
        }
      }
      dir = parent(dir);
    }
    return out;
  }

  private static String parent(String path) {
    if (path.isEmpty()) {
      return null;
    }
    int slash = path.lastIndexOf('/');
    return slash < 0 ? "" : path.substring(0, slash);
  }

  private static CodeNode fill(CodeNode n, List<Bom> chain, BomTable boms) {
    if (!n.attributes().getOrDefault(TechStack.VERSION, "-").equals("-")) {
      return n;
    }
    for (String c : coords(n)) {
      for (Bom b : chain) {
        Optional<String> v = boms.managed(b.coord(), b.version(), c);
        if (v.isPresent()) {
          Map<String, String> a = new LinkedHashMap<>(n.attributes());
          a.put(TechStack.VERSION, v.get());
          a.put(TechStack.BASIS, TechStack.BASIS_BOM);
          a.put(
              TechStack.SNIPPET,
              a.getOrDefault(TechStack.SNIPPET, "") + " · " + b.label() + " 관리 버전");
          return new CodeNode(n.id(), n.kind(), n.language(), n.name(), n.location(), a);
        }
      }
    }
    return n;
  }

  private static List<CodeNode> pulls(
      CodeNode n, List<Bom> chain, BomTable boms, ArtifactLabels labels) {
    String v = n.attributes().getOrDefault(TechStack.VERSION, "-");
    List<CodeNode> out = new ArrayList<>();
    for (String c : coords(n)) {
      Bom owner = owner(c, v, chain, boms);
      if (owner == null) {
        continue;
      }
      String from = c.substring(c.lastIndexOf(':') + 1);
      for (BomTable.Pull p : boms.pulls(owner.coord(), owner.version(), c)) {
        String pv = pinned(p.coord(), chain, boms).orElse(p.version());
        ArtifactLabels.Label l = labels.of(p.coord());
        Map<String, String> a = new LinkedHashMap<>();
        a.put(TechStack.CATEGORY, l.category());
        a.put(TechStack.NAME, l.name());
        a.put(TechStack.VERSION, pv);
        a.put(TechStack.SNIPPET, from + " 이 끌어옴(" + owner.label() + " · 빌드 파일에는 안 적힘)");
        a.put(TechStack.BASIS, TechStack.BASIS_BOM_PULL);
        a.put(TechStack.COORD, p.coord());
        String label = l.name() + " " + pv;
        out.add(
            new CodeNode(
                n.id() + "#bom:" + p.coord(), n.kind(), n.language(), label, n.location(), a));
      }
    }
    return out;
  }

  /** 이 좌표·버전의 끌어옴을 아는 BOM: 그 버전을 고정하는 사슬 앞쪽 BOM. */
  private static Bom owner(String coord, String version, List<Bom> chain, BomTable boms) {
    for (Bom b : chain) {
      if (boms.managed(b.coord(), b.version(), coord).filter(version::equals).isPresent()
          && !boms.pulls(b.coord(), b.version(), coord).isEmpty()) {
        return b;
      }
    }
    return null;
  }

  private static Optional<String> pinned(String coord, List<Bom> chain, BomTable boms) {
    for (Bom b : chain) {
      Optional<String> v = boms.managed(b.coord(), b.version(), coord);
      if (v.isPresent()) {
        return v;
      }
    }
    return Optional.empty();
  }

  private static List<String> coords(CodeNode n) {
    String attr = n.attributes().getOrDefault(TechStack.COORD, "");
    List<String> out = new ArrayList<>();
    for (String c : attr.split(",")) {
      if (c.strip().startsWith("Maven:")) {
        out.add(c.strip());
      }
    }
    return out;
  }

  private static String file(CodeNode n) {
    String loc = n.location();
    int colon = loc.lastIndexOf(':');
    return colon < 0 ? loc : loc.substring(0, colon);
  }

  private static int line(CodeNode n) {
    String loc = n.location();
    try {
      return Integer.parseInt(loc.substring(loc.lastIndexOf(':') + 1));
    } catch (NumberFormatException e) {
      return 0;
    }
  }
}
