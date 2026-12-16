package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriLayers.Edge;
import io.github.drsmin.sysmri.core.mri.MriLayers.Node;
import io.github.drsmin.sysmri.core.mri.MriReport.Diagram;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 모듈 의존 구조도(D-073): 모듈 = 상자, 모듈 사이 연결(호출·의존·거래 라우팅·SQL·테이블 읽기/쓰기) = 화살표, 테이블은 모두 오른쪽 DB 막대 하나로. 큰
 * 시스템 규칙: 모듈이 {@link #MAX_BOXES} 개를 넘으면 상위 폴더로 접고(가장 깊은 수준에서 상한 안에 드는 것), 그래도 넘으면 큰 묶음 {@code
 * MAX_BOXES-1} 개만 남기고 나머지는 "기타 모듈" 하나로. 선은 연결 수가 많은 {@link #MAX_LINKS} 개만 그린다. 전체 모듈 사이 연결은
 * 표(xlsx)에 남는다.
 */
final class MriModuleMap {

  static final int MAX_BOXES = 12;
  static final int MAX_LINKS = 16;

  /** 선이 이 수 이하면 숫자에 종류를 붙인다("라우팅 7·의존 2"), 넘으면 합계만. */
  static final int DETAILED = 6;

  static final String DB = "\u0000DB";
  static final String OTHER = "기타 모듈";

  private static final Map<EdgeKind, String> KIND =
      new EnumMap<>(
          Map.of(
              EdgeKind.ROUTES_TO, "라우팅",
              EdgeKind.CALLS, "호출",
              EdgeKind.DEPENDS_ON, "의존",
              EdgeKind.EXECUTES, "SQL",
              EdgeKind.READS, "읽기",
              EdgeKind.WRITES, "쓰기"));

  /** 모듈(또는 묶음) 둘 사이 연결 집계. */
  private static final class Agg {
    final EnumMap<EdgeKind, Integer> n = new EnumMap<>(EdgeKind.class);
    boolean strong;

    int total() {
      return n.values().stream().mapToInt(Integer::intValue).sum();
    }

    void add(EdgeKind k, int count, boolean high) {
      n.merge(k, count, Integer::sum);
      strong |= high;
    }
  }

  private record Pair(String from, String to) {}

  private final MriInput in;
  private final MriModuleOf moduleOf;
  private final Map<String, int[]> sizes = new TreeMap<>();
  private final Map<Pair, Agg> pairs = new TreeMap<>(PAIR_ORDER);

  private static final Comparator<Pair> PAIR_ORDER =
      Comparator.comparing(Pair::from).thenComparing(Pair::to);

  private MriModuleMap(MriInput in) {
    this.in = in;
    this.moduleOf = new MriModuleOf(in.difficulty().modules());
  }

  /** 모듈이 하나도 없으면 null. */
  static Diagram build(MriInput in) {
    return new MriModuleMap(in).diagram();
  }

  private Diagram diagram() {
    count();
    if (sizes.isEmpty()) {
      return null;
    }
    MriFold fold = MriFold.of(sizes, MAX_BOXES);
    Map<Pair, Agg> groups = new TreeMap<>(PAIR_ORDER);
    pairs.forEach(
        (p, a) -> {
          Pair g = new Pair(fold.group(p.from()), p.to().equals(DB) ? DB : fold.group(p.to()));
          if (!g.from().equals(g.to())) {
            Agg sum = groups.computeIfAbsent(g, k -> new Agg());
            a.n.forEach((k, v) -> sum.add(k, v, a.strong));
          }
        });
    List<Map.Entry<Pair, Agg>> shown = new ArrayList<>(groups.entrySet());
    shown.sort(
        Comparator.comparingInt((Map.Entry<Pair, Agg> e) -> -e.getValue().total())
            .thenComparing(Map.Entry::getKey, PAIR_ORDER));
    int omitted = Math.max(0, shown.size() - MAX_LINKS);
    shown = shown.subList(0, Math.min(MAX_LINKS, shown.size()));
    int max = shown.stream().mapToInt(e -> e.getValue().total()).max().orElse(1);
    List<Edge> edges = new ArrayList<>();
    boolean detailed = shown.size() <= DETAILED;
    for (Map.Entry<Pair, Agg> e : shown) {
      Agg a = e.getValue();
      String label = detailed ? label(a) : String.valueOf(a.total());
      edges.add(
          new Edge(e.getKey().from(), e.getKey().to(), label, weight(a.total(), max), !a.strong));
    }
    List<Node> nodes = nodes(fold, groups);
    MriFigure fig = MriLayers.layout(nodes, edges, DB);
    return new Diagram(
        "모듈 의존 구조도", note(fold, omitted, groups.size()), fig, data(fold, groups, shown));
  }

  // ── 집계 ──

  private void count() {
    for (ModuleScore m : in.difficulty().modules()) {
      sizes.put(m.module(), new int[4]);
    }
    for (CodeNode n : in.graph().nodes().values()) {
      String m = n.kind() == NodeKind.TABLE ? "" : moduleOf.of(n);
      if (!m.isEmpty()) {
        int[] s = sizes.computeIfAbsent(m, k -> new int[4]);
        s[0]++;
        switch (n.kind()) {
          case TYPE -> s[1]++;
          case QUERY -> s[2]++;
          case ENTRYPOINT -> s[3]++;
          default -> {}
        }
      }
    }
    for (CodeEdge e : in.graph().edges()) {
      if (KIND.containsKey(e.kind())) {
        edge(e);
      }
    }
  }

  private void edge(CodeEdge e) {
    CodeNode from = in.graph().nodes().get(e.from());
    CodeNode to = in.graph().nodes().get(e.to());
    if (from == null || to == null || from.kind() == NodeKind.TABLE) {
      return;
    }
    String a = moduleOf.of(from);
    String b = to.kind() == NodeKind.TABLE ? DB : moduleOf.of(to);
    if (a.isEmpty() || b.isEmpty() || a.equals(b)) {
      return;
    }
    pairs
        .computeIfAbsent(new Pair(a, b), k -> new Agg())
        .add(e.kind(), 1, Confidence.of(e) != Confidence.LOW);
  }

  // ── 상자 ──

  private List<Node> nodes(MriFold fold, Map<Pair, Agg> groups) {
    Map<String, Integer> score = new TreeMap<>();
    for (ModuleScore m : in.difficulty().modules()) {
      if (m.transactions() > 0) {
        score.merge(fold.group(m.module()), m.score(), Math::max);
      }
    }
    List<Node> out = new ArrayList<>();
    for (String g : fold.groups()) {
      List<String> members = fold.members(g);
      int[] s = new int[4];
      members.forEach(
          m -> {
            int[] x = sizes.get(m);
            for (int i = 0; i < 4; i++) {
              s[i] += x[i];
            }
          });
      String sub = sub(s);
      if (members.size() > 1 || !members.get(0).equals(g)) {
        sub = f("모듈 {0}개 · {1}", members.size(), sub);
      }
      String tone =
          g.equals(OTHER)
              ? "more"
              : score.containsKey(g) ? in.criteria().tone(score.get(g)) : "base";
      String title = score.containsKey(g) ? f("{0}  {1}점", g, score.get(g)) : g;
      out.add(new Node(g, title, sub, tone));
    }
    if (groups.keySet().stream().anyMatch(p -> p.to().equals(DB))) {
      long tables = MriReports.count(in, NodeKind.TABLE);
      out.add(new Node(DB, "DB", f("테이블 {0}개", tables), "db"));
    }
    return out;
  }

  private static String sub(int[] s) {
    List<String> parts = new ArrayList<>();
    if (s[1] > 0) {
      parts.add(f("클래스 {0}", s[1]));
    }
    if (s[2] > 0) {
      parts.add("SQL " + s[2]);
    }
    if (s[3] > 0) {
      parts.add(f("화면 {0}", s[3]));
    }
    return parts.isEmpty() ? f("노드 {0}", s[0]) : String.join(" · ", parts);
  }

  /** 선 글: 많은 종류 둘까지 "라우팅 7·의존 2", 더 있으면 "외". */
  private static String label(Agg a) {
    List<Map.Entry<EdgeKind, Integer>> es = new ArrayList<>(a.n.entrySet());
    es.sort(
        Comparator.comparingInt((Map.Entry<EdgeKind, Integer> e) -> -e.getValue())
            .thenComparing(Map.Entry::getKey));
    String s =
        es.stream()
            .limit(2)
            .map(e -> t(KIND.get(e.getKey())) + " " + e.getValue())
            .collect(Collectors.joining("·"));
    return es.size() > 2 ? f("{0} 외", s) : s;
  }

  static int weight(int n, int max) {
    if (max <= 1 || n * 3 <= max) {
      return 1;
    }
    return n * 3 <= max * 2 ? 2 : 3;
  }

  // ── 설명·표 ──

  private String note(MriFold fold, int omitted, int total) {
    StringBuilder sb =
        new StringBuilder(
            t(
                "상자 = 모듈(빌드 파일이 있는 폴더), 화살표 = 모듈 사이 연결(부르는 쪽 → 불리는 쪽), 숫자 = 연결 수, 점선 = 후보 연결만. 테이블은 모두 오른쪽 DB 막대로 모았다(줄마다 아래 틈의 가로선으로 들어간다). 상자 색 = 그 모듈을 지나는 거래의 현대화 난이도(초록 30점 미만 · 노랑 30~49점 · 빨강 50점 이상, 파랑 = 지나는 거래 없음)."));
    sb.append(fold.note());
    if (omitted > 0) {
      sb.append(f(" 연결 수가 적은 선 {0}개는 그림에서 뺐다.", omitted));
    }
    if (Math.min(MAX_LINKS, total) > MriLayers.MAX_LABELS) {
      sb.append(f(" 숫자는 연결이 많은 선 {0}개에만 적었다.", MriLayers.MAX_LABELS));
    }
    if (!fold.note().isEmpty() || omitted > 0) {
      sb.append(t(" 모듈 사이 전체 연결은 xlsx 의 '모듈 연결' 표에 있다."));
    }
    return sb.toString();
  }

  private Sheet data(MriFold fold, Map<Pair, Agg> groups, List<Map.Entry<Pair, Agg>> shown) {
    List<EdgeKind> kinds = new ArrayList<>(KIND.keySet());
    List<String> header = new ArrayList<>(List.of("출발 모듈", "도착 모듈"));
    kinds.forEach(k -> header.add(t(KIND.get(k))));
    header.add("합계");
    header.add("그림");
    List<Pair> drawn = shown.stream().map(Map.Entry::getKey).toList();
    List<List<String>> rows = new ArrayList<>();
    pairs.forEach(
        (p, a) -> {
          List<String> row = new ArrayList<>(List.of(p.from(), p.to().equals(DB) ? "DB" : p.to()));
          kinds.forEach(k -> row.add(String.valueOf(a.n.getOrDefault(k, 0))));
          row.add(String.valueOf(a.total()));
          Pair g = new Pair(fold.group(p.from()), p.to().equals(DB) ? DB : fold.group(p.to()));
          row.add(g.from().equals(g.to()) ? "묶음 안" : drawn.contains(g) ? "표시" : "생략");
          rows.add(row);
        });
    return new Sheet(
        "모듈 연결", "그림 칸: 표시 = 그림에 선이 있다, 묶음 안 = 같은 묶음으로 접혔다, 생략 = 연결이 적어 뺐다.", header, rows);
  }
}
