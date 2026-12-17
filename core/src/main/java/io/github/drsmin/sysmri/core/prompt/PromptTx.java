package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.fix.FixArea;
import io.github.drsmin.sysmri.core.fix.FixTask;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.pattern.Step;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.quality.QualityFact;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.TraceResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 거래 하나의 작업 단위 재료(D-155): 진입점에서 테이블까지 지나는 파일·단계·테이블, 그 거래를 지키는 AS-IS 회귀 테스트(D-098 이 넣은 {@code
 * sysmri/asis/<거래>/asis.properties}), 그 코드 경로에 걸린 소견.
 *
 * @param name 거래 이름(원문 값)
 * @param entry 진입점 id
 * @param location 진입점 위치
 * @param codes 거래코드·연계 인터페이스 ID
 * @param route 진입점 URL(없으면 빈 값)
 * @param steps 대표 흐름 단계(역할·이름·위치)
 * @param files 지나는 파일(경로 순서, 테이블 정의 뺌)
 * @param nodes 지나는 노드 id
 * @param tables 닿는 테이블과 CRUD
 * @param asis AS-IS 회귀 테스트 자료 폴더({@code …/sysmri/asis/<거래>})
 * @param paths 진입점에서 테이블까지 경로 수(단계는 대표 경로 하나만 싣는다)
 */
record PromptTx(
    String name,
    String entry,
    String location,
    List<String> codes,
    String route,
    List<StepLine> steps,
    List<String> files,
    Set<String> nodes,
    List<String> tables,
    List<String> asis,
    int paths) {

  /** 흐름 단계 한 줄. */
  record StepLine(String stage, String name, String location) {}

  /** 단계 수 상한. */
  private static final int MAX_STEPS = 12;

  /** 모든 거래(진입점 순서 그대로). */
  static List<PromptTx> all(CodeGraph g, List<Transaction> txs) {
    GraphQuery q = new GraphQuery(g);
    List<AsisNode> asis = asisNodes(g);
    List<PromptTx> out = new ArrayList<>();
    for (Transaction t : txs) {
      out.add(of(g, q, t, asis));
    }
    return out;
  }

  private static PromptTx of(CodeGraph g, GraphQuery q, Transaction t, List<AsisNode> asis) {
    Map<String, CodeNode> nodes = g.nodes();
    Set<String> ids = new LinkedHashSet<>();
    ids.add(t.entry());
    TraceResult tr = q.traceFrom(t.entry(), QueryOptions.DEFAULT);
    tr.paths().forEach(p -> ids.addAll(p.nodes()));
    t.flows().forEach(f -> f.steps().forEach(s -> ids.add(s.ref())));
    Set<String> codes = new TreeSet<>();
    t.flows().forEach(f -> codes.addAll(f.codes()));
    String route = route(nodes.get(t.entry()));
    List<String> tables =
        t.endpoints().stream()
            .map(e -> table(e.table()) + "(" + e.crud() + ")")
            .distinct()
            .toList();
    List<String> tests =
        asis.stream()
            .filter(a -> a.covers(t.name(), route, codes, ids))
            .map(AsisNode::dir)
            .toList();
    return new PromptTx(
        t.name(),
        t.entry(),
        t.location(),
        List.copyOf(codes),
        route,
        steps(t, nodes),
        files(ids, nodes),
        ids,
        tables,
        tests,
        tr.paths().size());
  }

  /** 지나는 노드의 파일(테이블 정의 뺌). */
  private static List<String> files(Set<String> ids, Map<String, CodeNode> nodes) {
    Set<String> files = new LinkedHashSet<>();
    for (String id : ids) {
      CodeNode n = nodes.get(id);
      String file = n == null || n.kind() == NodeKind.TABLE ? "" : file(n.location());
      if (!file.isEmpty()) {
        files.add(file);
      }
    }
    return List.copyOf(files);
  }

  private static String route(CodeNode entry) {
    return entry != null
            && entry.kind() == NodeKind.ENTRYPOINT
            && entry.name().matches("(?:[A-Z]+ )?/.*")
        ? entry.name()
        : "";
  }

  /** 대표 흐름(첫 흐름) 단계. */
  private static List<StepLine> steps(Transaction t, Map<String, CodeNode> nodes) {
    if (t.flows().isEmpty()) {
      return List.of();
    }
    List<StepLine> steps = new ArrayList<>();
    for (Step s : t.flows().get(0).steps().stream().limit(MAX_STEPS).toList()) {
      CodeNode n = nodes.get(s.ref());
      steps.add(new StepLine(s.stage(), n == null ? "" : n.name(), s.location()));
    }
    return steps;
  }

  /** 이 소견이 이 거래의 코드 경로에 걸렸나: 소견이 닿는 진입점에 이 거래가 있거나, 같은 파일에 같은 메서드(대상)가 경로 위에 있다. */
  boolean touches(FixTask t) {
    if (t.area() == FixArea.VULN) {
      return false;
    }
    if (t.entries().contains(name)) {
      return true;
    }
    if (t.path().isEmpty() || !files.contains(t.path())) {
      return false;
    }
    String member = member(t.target());
    if (member.isEmpty()) {
      return true;
    }
    for (String id : nodes) {
      if (id.contains("." + member) || id.contains(":" + member)) {
        return true;
      }
    }
    return false;
  }

  /** 대상 {@code Class.method ← …} → {@code Class#method}(메서드가 아니면 빈 값 — 파일만으로 잇는다). */
  static String member(String target) {
    String head = target.split(" ", 2)[0];
    int dot = head.lastIndexOf('.');
    if (dot <= 0 || dot == head.length() - 1 || !head.matches("[\\w$.]+")) {
      return "";
    }
    return head.substring(0, dot) + "#" + head.substring(dot + 1);
  }

  /** 거래 대표 코드: 진입점 이름에 든 거래코드 → 첫 거래코드 → URL → 이름. */
  String key() {
    String c = code();
    if (!c.isEmpty()) {
      return c;
    }
    return route.isEmpty() ? name : route;
  }

  private String code() {
    String leaf = leaf(entry).toUpperCase(java.util.Locale.ROOT);
    return codes.stream()
        .filter(c -> leaf.contains(c.toUpperCase(java.util.Locale.ROOT)))
        .findFirst()
        .orElse(codes.isEmpty() ? "" : codes.get(0));
  }

  /** 파일 이름에 쓸 조각: 진입점 이름에 든 거래코드면 그것, 아니면 거래코드-진입점 이름(여러 화면이 같은 거래코드를 부른다). */
  String slug() {
    String c = code();
    String leaf = leaf(entry);
    String base;
    if (c.isEmpty()) {
      base = route.isEmpty() ? leaf : route;
    } else if (leaf.toUpperCase(java.util.Locale.ROOT)
        .contains(c.toUpperCase(java.util.Locale.ROOT))) {
      base = c;
    } else {
      base = c + "-" + leaf;
    }
    String s =
        base.toLowerCase(java.util.Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("^-+|-+$", "");
    return s.isEmpty() ? "tx" : s.length() > 48 ? s.substring(0, 48) : s;
  }

  private static String leaf(String id) {
    String s = id.replaceFirst("^[a-z]+:", "");
    s = s.substring(s.lastIndexOf('/') + 1);
    return s.replaceFirst("\\.(?:jsp|xml|html?|java|py|php|tsx?|jsx?)$", "").replace('#', '-');
  }

  /** 위치 {@code 경로:줄} → 경로. */
  static String file(String location) {
    if (location == null || location.isBlank()) {
      return "";
    }
    return location.replaceFirst(":\\d+(?:[-~]\\d+)?$", "");
  }

  private static String table(String id) {
    int c = id.indexOf(':');
    return c < 0 ? id : id.substring(c + 1);
  }

  /** AS-IS 회귀 테스트 설정 하나. */
  record AsisNode(String dir, String tx, String handler) {
    boolean covers(String name, String route, Set<String> codes, Set<String> ids) {
      if (!tx.isEmpty() && (tx.equals(name) || tx.equals(route) || codes.contains(tx))) {
        return true;
      }
      if (handler.isEmpty()) {
        return false;
      }
      String id = "java:" + handler;
      return ids.stream().anyMatch(n -> n.equals(id) || n.startsWith(id + "("));
    }
  }

  static List<AsisNode> asisNodes(CodeGraph g) {
    List<AsisNode> out = new ArrayList<>();
    Map<String, CodeNode> sorted = new java.util.TreeMap<>(g.nodes());
    for (CodeNode n : sorted.values()) {
      if (QualityFact.K_ASIS.equals(n.attributes().get(QualityFact.KIND))) {
        String path = file(n.location());
        int slash = path.lastIndexOf('/');
        out.add(
            new AsisNode(
                slash < 0 ? path : path.substring(0, slash),
                n.attributes().getOrDefault(QualityFact.TX, ""),
                n.attributes().getOrDefault(QualityFact.HANDLER, "")));
      }
    }
    return out;
  }

  /** 여러 거래가 지나는 파일(바꾸면 다른 거래도 바뀐다). */
  static Map<String, Integer> sharedFiles(List<PromptTx> all) {
    Map<String, Integer> use = new LinkedHashMap<>();
    all.forEach(t -> t.files().forEach(f -> use.merge(f, 1, Integer::sum)));
    use.values().removeIf(n -> n < 2);
    return use;
  }
}
