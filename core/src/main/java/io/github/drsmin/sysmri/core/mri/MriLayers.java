package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriFigure.Box;
import io.github.drsmin.sysmri.core.mri.MriFigure.Link;
import io.github.drsmin.sysmri.core.mri.MriFigure.Pt;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 층 배치 그림(D-073): 부르는 쪽이 위, 불리는 쪽이 아래. 층 = 가장 긴 호출 경로 깊이(순환은 이름 순 깊이 우선 탐색에서 되돌아가는 선을 빼고 센다), 부르기만
 * 하는 상자는 부르는 상자 바로 위 층으로 내린다(긴 선을 줄인다). 한 층이 {@link #PER_ROW} 개를 넘으면 줄을 나눈다. DB 는 오른쪽 세로 막대이고, 줄마다
 * 상자 아래 틈의 가로 버스로 모아 들어간다. 바로 아래 줄로 가는 선은 줄 사이 틈에서 꺾고, 두 줄 이상 건너뛰거나 위로 가는 선은 왼쪽 통로로 돈다 — 선이 상자를
 * 가로지르지 않는다. 같은 입력이면 같은 좌표가 나온다.
 */
final class MriLayers {

  static final int PER_ROW = 4;
  static final int W = 648;
  static final int M = 10;
  static final int BH = 44;
  static final int GAP = 56;
  static final int HGAP = 18;
  static final int CORR = 40;
  static final int DB_W = 74;
  static final int MAX_BW = 168;

  /** 숫자를 적는 선 상한(연결 많은 순). 나머지는 선만 그린다. */
  static final int MAX_LABELS = 10;

  /** 상자 하나(id 로 선이 가리킨다). */
  record Node(String id, String title, String sub, String tone) {}

  /** 선 하나. {@code weight} 가 큰 선부터 숫자를 적는다. */
  record Edge(String from, String to, String label, int weight, boolean dashed) {}

  private final List<Node> nodes;
  private final List<Edge> edges;
  private final String db;
  private final Map<String, Box> boxes = new LinkedHashMap<>();
  private final Map<String, Integer> rowOf = new HashMap<>();
  private int rows;
  private int left;
  private int right;
  private int top;

  private MriLayers(List<Node> nodes, List<Edge> edges, String db) {
    this.db = db;
    this.nodes = nodes.stream().filter(n -> !n.id().equals(db)).toList();
    this.edges = edges;
  }

  /**
   * @param nodes 상자(받은 순서 = 연결 많은 순이면 좋다)
   * @param edges 선(받은 순서 = 연결 많은 순). 앞의 {@link #MAX_LABELS} 개만 숫자를 적는다
   * @param db 오른쪽 세로 막대로 둘 상자 id(DB). 그 상자가 nodes 에 없으면 막대도 없다
   */
  static MriFigure layout(List<Node> nodes, List<Edge> edges, String db) {
    Node dbNode = nodes.stream().filter(n -> n.id().equals(db)).findFirst().orElse(null);
    return new MriLayers(nodes, edges, db).run(dbNode);
  }

  private MriFigure run(Node dbNode) {
    List<List<Node>> grid = rows(layers());
    boolean corridor = needsCorridor();
    left = M + (corridor ? CORR : 0);
    top = M + (corridor ? 16 : 0);
    right = W - M - (dbNode == null ? 0 : DB_W + 22);
    place(grid);
    int height = top + rows * (BH + GAP) - GAP + 26 + M;
    if (dbNode != null) {
      int h = rows * (BH + GAP) - GAP + 14;
      boxes.put(
          db, new Box(W - M - DB_W, top, DB_W, h, dbNode.title(), dbNode.sub(), dbNode.tone()));
    }
    List<Link> links = route();
    return new MriFigure(W, height, List.of(), links, List.copyOf(boxes.values()));
  }

  // ── 층 ──

  private Map<String, Integer> layers() {
    Set<Edge> back = backEdges();
    List<Edge> forward =
        edges.stream().filter(e -> !back.contains(e) && !touchesDb(e) && !self(e)).toList();
    Map<String, Integer> layer = new HashMap<>();
    nodes.forEach(n -> layer.put(n.id(), 0));
    for (int round = 0; round < nodes.size(); round++) {
      for (Edge e : forward) {
        layer.merge(e.to(), layer.get(e.from()) + 1, Math::max);
      }
    }
    // 부르기만 하는 상자: 가장 가까운 불리는 상자 바로 위로
    for (Node n : nodes) {
      boolean called = forward.stream().anyMatch(e -> e.to().equals(n.id()));
      forward.stream()
          .filter(e -> e.from().equals(n.id()))
          .mapToInt(e -> layer.get(e.to()) - 1)
          .min()
          .ifPresent(l -> layer.put(n.id(), called ? layer.get(n.id()) : Math.max(0, l)));
    }
    return layer;
  }

  private boolean touchesDb(Edge e) {
    return e.to().equals(db) || e.from().equals(db);
  }

  private static boolean self(Edge e) {
    return e.from().equals(e.to());
  }

  /** 이름 순 깊이 우선 탐색에서 아직 탐색 중인 상자로 돌아가는 선(순환). */
  private Set<Edge> backEdges() {
    Map<String, List<Edge>> out = new HashMap<>();
    edges.stream()
        .filter(e -> !touchesDb(e))
        .forEach(e -> out.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e));
    Set<Edge> back = new HashSet<>();
    Set<String> done = new HashSet<>();
    Set<String> open = new HashSet<>();
    nodes.stream().map(Node::id).sorted().forEach(id -> dfs(id, out, done, open, back));
    return back;
  }

  private void dfs(
      String id, Map<String, List<Edge>> out, Set<String> done, Set<String> open, Set<Edge> back) {
    if (done.contains(id)) {
      return;
    }
    open.add(id);
    List<Edge> next = new ArrayList<>(out.getOrDefault(id, List.of()));
    next.sort(Comparator.comparing(Edge::to));
    for (Edge e : next) {
      if (open.contains(e.to())) {
        back.add(e);
      } else {
        dfs(e.to(), out, done, open, back);
      }
    }
    open.remove(id);
    done.add(id);
  }

  /** 층 → 줄: 위 줄에서 부르는 상자의 평균 자리 순(같으면 이름 순), {@link #PER_ROW} 개씩 끊는다. */
  private List<List<Node>> rows(Map<String, Integer> layer) {
    int deepest = layer.values().stream().mapToInt(Integer::intValue).max().orElse(0);
    Map<String, Double> pos = new HashMap<>();
    List<List<Node>> grid = new ArrayList<>();
    for (int l = 0; l <= deepest; l++) {
      int fl = l;
      List<Node> in = new ArrayList<>(nodes.stream().filter(n -> layer.get(n.id()) == fl).toList());
      in.sort(
          Comparator.comparingDouble((Node n) -> bary(n.id(), pos))
              .thenComparing(Node::title)
              .thenComparing(Node::id));
      for (int i = 0; i < in.size(); i += PER_ROW) {
        List<Node> row = in.subList(i, Math.min(in.size(), i + PER_ROW));
        for (int j = 0; j < row.size(); j++) {
          pos.put(row.get(j).id(), (j + 0.5) / row.size());
          rowOf.put(row.get(j).id(), grid.size());
        }
        grid.add(row);
      }
    }
    rows = grid.size();
    return grid;
  }

  private double bary(String id, Map<String, Double> pos) {
    return edges.stream()
        .filter(e -> e.to().equals(id) && pos.containsKey(e.from()))
        .mapToDouble(e -> pos.get(e.from()))
        .average()
        .orElse(2);
  }

  private boolean needsCorridor() {
    return edges.stream()
        .filter(e -> !touchesDb(e) && !self(e))
        .anyMatch(e -> rowOf.get(e.to()) != rowOf.get(e.from()) + 1);
  }

  private void place(List<List<Node>> grid) {
    int usable = right - left;
    for (int r = 0; r < grid.size(); r++) {
      List<Node> row = grid.get(r);
      int n = row.size();
      int bw = Math.min(MAX_BW, (usable - (n - 1) * HGAP) / n);
      int x = left + (usable - (n * bw + (n - 1) * HGAP)) / 2;
      int y = top + r * (BH + GAP);
      for (Node node : row) {
        boxes.put(node.id(), new Box(x, y, bw, BH, node.title(), node.sub(), node.tone()));
        x += bw + HGAP;
      }
    }
  }

  // ── 선 ──

  private List<Link> route() {
    Map<Edge, Integer> outX = ports(true);
    Map<Edge, Integer> inX = ports(false);
    Map<Integer, Integer> gapTrack = new HashMap<>();
    int lane = 0;
    List<Link> out = new ArrayList<>();
    for (int i = 0; i < edges.size(); i++) {
      Edge e = i < MAX_LABELS ? edges.get(i) : unlabeled(edges.get(i));
      if (self(e)) {
        continue;
      }
      Box a = boxes.get(e.from());
      Box b = boxes.get(e.to());
      if (e.to().equals(db)) {
        out.add(toDb(e, a, b, outX.get(edges.get(i))));
        continue;
      }
      int ra = rowOf.get(e.from());
      if (rowOf.get(e.to()) == ra + 1) {
        int track = gapTrack.merge(ra, 1, Integer::sum) - 1;
        out.add(adjacent(e, a, b, outX.get(edges.get(i)), inX.get(edges.get(i)), track));
      } else {
        out.add(around(e, a, b, outX.get(edges.get(i)), inX.get(edges.get(i)), lane++));
      }
    }
    return out;
  }

  private static Edge unlabeled(Edge e) {
    return new Edge(e.from(), e.to(), "", e.weight(), e.dashed());
  }

  /** 상자마다 나가는 선은 아래 변, 들어오는 선은 위 변에 상대 상자 x 순으로 고르게 나눈다(DB 로 가는 선은 오른쪽 끝). */
  private Map<Edge, Integer> ports(boolean outgoing) {
    Map<Edge, Integer> x = new HashMap<>();
    for (Map.Entry<String, Box> en : boxes.entrySet()) {
      List<Edge> es =
          new ArrayList<>(
              edges.stream()
                  .filter(e -> !self(e))
                  .filter(e -> (outgoing ? e.from() : e.to()).equals(en.getKey()))
                  .toList());
      es.sort(Comparator.comparingInt(e -> centre(boxes.get(outgoing ? e.to() : e.from()))));
      Box b = en.getValue();
      for (int i = 0; i < es.size(); i++) {
        x.put(es.get(i), b.x() + b.w() * (i + 1) / (es.size() + 1));
      }
    }
    return x;
  }

  private static int centre(Box b) {
    return b.x() + b.w() / 2;
  }

  private static Link adjacent(Edge e, Box a, Box b, int ax, int bx, int track) {
    int y0 = a.y() + a.h();
    int ymid = y0 + GAP / 2 + ((track % 5) - 2) * 4;
    List<Pt> pts =
        ax == bx
            ? List.of(new Pt(ax, y0), new Pt(bx, b.y()))
            : List.of(new Pt(ax, y0), new Pt(ax, ymid), new Pt(bx, ymid), new Pt(bx, b.y()));
    Pt at = new Pt(bx, (ymid + b.y()) / 2 + 2);
    return new Link(pts, e.label(), at, e.weight(), e.dashed());
  }

  /** DB 막대로: 상자 아래 틈의 가로 버스(같은 줄은 같은 높이)로 모아 막대 왼쪽 변에 닿는다. */
  private static Link toDb(Edge e, Box a, Box dbBox, int ax) {
    int bus = a.y() + a.h() + 7;
    List<Pt> pts = List.of(new Pt(ax, a.y() + a.h()), new Pt(ax, bus), new Pt(dbBox.x(), bus));
    double half = MriFigure.textWidth(e.label(), MriSvg.LABEL) / 2 + 4;
    Pt at = new Pt((int) (ax + half + 3), bus);
    return new Link(pts, e.label(), at, e.weight(), e.dashed());
  }

  /**
   * 왼쪽 통로로 도는 선: 두 줄 이상 아래로 가거나 같은 줄·위로 가는(순환) 선. 나갈 때는 출발 상자 바로 아래 틈, 들어갈 때는 도착 상자 바로 위 틈에서 가로로 간다
   * — 상자를 가로지르지 않는다.
   */
  private static Link around(Edge e, Box a, Box b, int ax, int bx, int lane) {
    int cx = M + 8 + (lane % 4) * 7;
    int y1 = a.y() + a.h() + 16 + (lane % 3) * 3;
    int yIn = b.y() - 12 - (lane % 3) * 3;
    List<Pt> pts =
        List.of(
            new Pt(ax, a.y() + a.h()),
            new Pt(ax, y1),
            new Pt(cx, y1),
            new Pt(cx, yIn),
            new Pt(bx, yIn),
            new Pt(bx, b.y()));
    double half = MriFigure.textWidth(e.label(), MriSvg.LABEL) / 2 + 4;
    // 통로 선끼리 숫자가 겹치지 않게 높이를 엇갈린다
    Pt at = new Pt((int) Math.max(cx, half + 1), (y1 + yIn) / 2 + ((lane % 3) - 1) * 18);
    return new Link(pts, e.label(), at, e.weight(), e.dashed());
  }
}
