package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Edge;
import io.github.drsmin.sysmri.core.mri.MriFigure.Box;
import io.github.drsmin.sysmri.core.mri.MriFigure.Link;
import io.github.drsmin.sysmri.core.mri.MriFigure.Pt;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 에이전트 그래프 그림(D-108): START 에서 너비 우선으로 단계를 매겨 위 → 아래 줄로 놓는다(쪽 너비 {@link #PAGE} 안). 앞으로 가는 전이는 아래로
 * 내려가는 화살표, 되돌아가는 전이(루프)는 그림 오른쪽으로 돌아 들어간다. 조건 엣지는 점선. 같은 그래프 → 같은 그림.
 */
final class MriAgentFigure {

  static final int W = 150;
  static final int H = 40;
  static final int GAP_X = 18;
  static final int GAP_Y = 34;
  static final int LANE = 14;
  static final int LANE_PAD = 40;
  static final int PAD = 16;
  static final int MAX_NODES = 24;

  private MriAgentFigure() {}

  /** 결과서 쪽 너비(px). */
  static final int PAGE = 648;

  /** 그릴 노드가 없으면 null. */
  static MriFigure of(Agent a) {
    List<Edge> edges = edges(a);
    if (edges.isEmpty()) {
      return null;
    }
    Set<String> nodes = nodes(a, edges);
    if (nodes.size() > MAX_NODES) {
      return null;
    }
    Map<String, Integer> depth = depth(nodes, edges);
    Map<Integer, List<String>> rows = new LinkedHashMap<>();
    for (String n : nodes) {
      rows.computeIfAbsent(depth.get(n), k -> new ArrayList<>()).add(n);
    }
    long backs = edges.stream().filter(e -> kind(e, depth) == BACK).count();
    long skips = edges.stream().filter(e -> kind(e, depth) == SKIP).count();
    int lanes = LANE_PAD + (int) backs * LANE;
    int left = skips == 0 ? 0 : LANE_PAD / 2 + (int) skips * LANE;
    int widest = rows.values().stream().mapToInt(List::size).max().orElse(1);
    int w = Math.min(W, (PAGE - PAD * 2 - lanes - left - (widest - 1) * GAP_X) / widest);
    int contentW = widest * w + (widest - 1) * GAP_X;
    Map<String, Box> boxes = boxes(a, rows, w, contentW, left);
    List<Link> links = new ArrayList<>();
    int back = 0;
    int skip = 0;
    for (Edge e : edges) {
      Box f = boxes.get(e.from());
      Box t = e.to().equals("*") ? null : boxes.get(e.to());
      if (f == null || t == null || f == t) {
        continue;
      }
      switch (kind(e, depth)) {
        case BACK ->
            links.add(side(e, f, t, PAD + left + contentW + LANE_PAD / 2 + back++ * LANE, true));
        case SKIP -> links.add(side(e, f, t, PAD + left - LANE_PAD / 4 - skip++ * LANE, false));
        default -> links.add(forward(e, f, t));
      }
    }
    int height = PAD * 2 + rows.size() * (H + GAP_Y) - GAP_Y;
    return new MriFigure(
        PAD * 2 + left + contentW + lanes,
        height,
        List.of(),
        links,
        new ArrayList<>(boxes.values()));
  }

  /** START·노드·END 순서의 노드 이름. */
  private static Set<String> nodes(Agent a, List<Edge> edges) {
    Set<String> nodes = new LinkedHashSet<>();
    nodes.add("START");
    nodes.addAll(a.nodes());
    for (Edge e : edges) {
      nodes.add(e.from());
      if (!e.to().equals("*")) {
        nodes.add(e.to());
      }
    }
    nodes.remove("END");
    nodes.add("END");
    return nodes;
  }

  /** 그래프 전이. 프리빌트(노드 없음, 순환 있음)는 START → 모델 ⇄ 도구 → END 로 그린다. */
  private static List<Edge> edges(Agent a) {
    List<Edge> edges = new ArrayList<>(a.edges());
    if (edges.isEmpty() && a.nodes().isEmpty() && !a.cycle().isEmpty()) {
      String tools = a.tools().isEmpty() ? "도구" : "도구 " + a.tools().size() + "개";
      edges.add(new Edge("START", "모델", "static"));
      edges.add(new Edge("모델", tools, "conditional"));
      edges.add(new Edge(tools, "모델", "static"));
      edges.add(new Edge("모델", "END", "conditional"));
    }
    return edges;
  }

  private static Map<String, Box> boxes(
      Agent a, Map<Integer, List<String>> rows, int w, int contentW, int left) {
    Map<String, Box> boxes = new LinkedHashMap<>();
    int r = 0;
    for (List<String> row : rows.values()) {
      int rowW = row.size() * w + (row.size() - 1) * GAP_X;
      int x0 = PAD + left + (contentW - rowW) / 2;
      int y = PAD + r * (H + GAP_Y);
      for (int i = 0; i < row.size(); i++) {
        String n = row.get(i);
        boxes.put(n, new Box(x0 + i * (w + GAP_X), y, w, H, fit(n, w), sub(a, n), tone(a, n)));
      }
      r++;
    }
    return boxes;
  }

  private static String label(Edge e) {
    return e.how().equals("conditional") ? "조건" : e.how().equals("command") ? "이동" : "";
  }

  /** 아래 줄로 가는 선: 곧게(가로 자리가 다르면 줄 사이에서 꺾음). */
  private static Link forward(Edge e, Box f, Box t) {
    int x1 = f.x() + f.w() / 2;
    int x2 = t.x() + t.w() / 2;
    int my = f.y() + H + GAP_Y / 2;
    List<Pt> pts =
        x1 == x2
            ? List.of(new Pt(x1, f.y() + H), new Pt(x2, t.y()))
            : List.of(new Pt(x1, f.y() + H), new Pt(x1, my), new Pt(x2, my), new Pt(x2, t.y()));
    return new Link(pts, label(e), new Pt((x1 + x2) / 2, my - 3), 1, !e.how().equals("static"));
  }

  private static final int FORWARD = 0;
  private static final int BACK = 1;
  private static final int SKIP = 2;

  /** 바로 아래 줄로 가는 선·되돌아가는 선·줄을 건너뛰는 선. */
  private static int kind(Edge e, Map<String, Integer> depth) {
    if (e.to().equals("*") || !depth.containsKey(e.to())) {
      return FORWARD;
    }
    int d = depth.get(e.to()) - depth.get(e.from());
    return d <= 0 ? BACK : d > 1 ? SKIP : FORWARD;
  }

  /** 옆길로 도는 선: 되돌아가는 전이는 오른쪽, 줄을 건너뛰는 전이는 왼쪽. */
  private static Link side(Edge e, Box f, Box t, int lane, boolean right) {
    int y1 = f.y() + H / 2 + (right ? 6 : 0);
    int y2 = t.y() + H / 2 - (right ? 6 : 0);
    int fx = right ? f.x() + f.w() : f.x();
    int tx = right ? t.x() + t.w() : t.x();
    List<Pt> pts = List.of(new Pt(fx, y1), new Pt(lane, y1), new Pt(lane, y2), new Pt(tx, y2));
    String l = label(e);
    String text = right ? (l.isEmpty() ? "반복" : l + "·반복") : l;
    return new Link(pts, text, new Pt(lane, (y1 + y2) / 2), 1, !e.how().equals("static"));
  }

  /** START 에서 너비 우선 단계. 닿지 않는 노드는 1단계, END 는 맨 끝. */
  static Map<String, Integer> depth(Set<String> nodes, List<Edge> edges) {
    Map<String, Integer> d = new LinkedHashMap<>();
    d.put("START", 0);
    Deque<String> q = new ArrayDeque<>(List.of("START"));
    while (!q.isEmpty()) {
      String at = q.poll();
      for (Edge e : edges) {
        if (e.from().equals(at)
            && !e.to().equals("END")
            && !e.to().equals("*")
            && !d.containsKey(e.to())) {
          d.put(e.to(), d.get(at) + 1);
          q.add(e.to());
        }
      }
    }
    for (String n : nodes) {
      if (!n.equals("END")) {
        d.putIfAbsent(n, 1);
      }
    }
    int max = d.values().stream().mapToInt(Integer::intValue).max().orElse(0);
    d.put("END", max + 1);
    return d;
  }

  private static String fit(String s, int w) {
    double tw = MriFigure.textWidth(s, 12);
    if (tw <= w - 12) {
      return s;
    }
    StringBuilder sb = new StringBuilder();
    for (char c : s.toCharArray()) {
      if (MriFigure.textWidth(sb + "…" + c, 12) > w - 12) {
        break;
      }
      sb.append(c);
    }
    return sb + "…";
  }

  private static String sub(Agent a, String n) {
    if (n.equals("START") || n.equals("END")) {
      return "";
    }
    if (n.equals("tools") || n.startsWith("도구")) {
      return a.tools().isEmpty() ? "ToolNode" : "도구 " + a.tools().size() + "개";
    }
    if (n.equals("모델")) {
      return a.models().isEmpty() ? "" : "LLM";
    }
    return "";
  }

  private static String tone(Agent a, String n) {
    if (n.equals("START") || n.equals("END")) {
      return "low";
    }
    if (n.equals("tools") || n.startsWith("도구")) {
      return "ext";
    }
    return "base";
  }

  /** 그림 아래 전체 전이 표. */
  static io.github.drsmin.sysmri.core.report.Sheet data(AgentTuning t) {
    List<List<String>> rows = new ArrayList<>();
    for (Agent a : t.agents()) {
      for (Edge e : a.edges()) {
        rows.add(List.of(a.name(), e.from(), e.to(), how(e.how())));
      }
    }
    return new io.github.drsmin.sysmri.core.report.Sheet(
        "에이전트 전이", "", List.of("에이전트", "출발", "도착", "종류"), rows);
  }

  static String how(String h) {
    return switch (h) {
      case "conditional" -> "조건 엣지";
      case "command" -> "Command 이동";
      default -> "고정 엣지";
    };
  }
}
