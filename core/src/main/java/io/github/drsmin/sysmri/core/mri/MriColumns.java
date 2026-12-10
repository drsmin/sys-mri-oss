package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriFigure.Box;
import io.github.drsmin.sysmri.core.mri.MriFigure.Lane;
import io.github.drsmin.sysmri.core.mri.MriFigure.Link;
import io.github.drsmin.sysmri.core.mri.MriFigure.Pt;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 열 배치 그림(D-073): 왼쪽에서 오른쪽으로 흐르는 열(띠)마다 상자를 세로로 쌓는다. 첫 열은 받은 순서(거래 많은 순), 다음 열은 들어오는 선의 출발 자리 평균
 * 순("기타"는 늘 아래). 이웃 열 사이 선은 열 사이 틈에서 꺾고, 열을 건너뛰는 선은 모든 상자 아래로 돈다 — 선이 상자를 가로지르지 않는다.
 */
final class MriColumns {

  static final int W = 648;
  static final int M = 6;
  static final int GAP = 34;
  static final int HEAD = 24;
  static final int BH = 38;
  static final int VGAP = 12;
  static final int PAD = 8;

  /** 열 상자. */
  record ColBox(int col, String id, String title, String sub, String tone) {}

  /** 열 사이 선. */
  record ColLink(String from, String to, String label, int weight, boolean dashed) {}

  private final int cols;
  private final int laneW;
  private final Map<String, Box> placed = new LinkedHashMap<>();
  private final Map<String, Integer> colOf = new HashMap<>();
  private int bottom;

  private MriColumns(int cols) {
    this.cols = cols;
    this.laneW = (W - 2 * M - (cols - 1) * GAP) / cols;
  }

  static MriFigure layout(List<String> titles, List<ColBox> boxes, List<ColLink> links) {
    return new MriColumns(titles.size()).run(titles, boxes, links);
  }

  private MriFigure run(List<String> titles, List<ColBox> boxes, List<ColLink> links) {
    List<List<ColBox>> byCol = order(boxes, links);
    int maxN = byCol.stream().mapToInt(List::size).max().orElse(0);
    for (int c = 0; c < cols; c++) {
      List<ColBox> col = byCol.get(c);
      int off = (maxN - col.size()) * (BH + VGAP) / 2;
      for (int i = 0; i < col.size(); i++) {
        ColBox b = col.get(i);
        int y = HEAD + PAD + off + i * (BH + VGAP);
        placed.put(
            b.id(), new Box(laneX(c) + PAD, y, laneW - 2 * PAD, BH, b.title(), b.sub(), b.tone()));
        colOf.put(b.id(), c);
      }
    }
    bottom = HEAD + PAD + maxN * (BH + VGAP) - VGAP;
    List<Link> drawn = route(links);
    long skips = links.stream().filter(l -> colOf.get(l.to()) - colOf.get(l.from()) > 1).count();
    int height = bottom + PAD + (skips > 0 ? 14 + (int) Math.min(skips, 4) * 5 : 0) + 4;
    List<Lane> lanes = new ArrayList<>();
    for (int c = 0; c < cols; c++) {
      lanes.add(new Lane(laneX(c), 0, laneW, height, titles.get(c)));
    }
    return new MriFigure(W, height, lanes, drawn, List.copyOf(placed.values()));
  }

  private int laneX(int c) {
    return M + c * (laneW + GAP);
  }

  /** 열마다 상자 순서: 첫 열은 그대로, 다음 열은 들어오는 선 출발 자리 평균(기타는 아래). */
  private List<List<ColBox>> order(List<ColBox> boxes, List<ColLink> links) {
    Map<String, Double> pos = new HashMap<>();
    List<List<ColBox>> out = new ArrayList<>();
    for (int c = 0; c < cols; c++) {
      int fc = c;
      List<ColBox> col = new ArrayList<>(boxes.stream().filter(b -> b.col() == fc).toList());
      if (c > 0) {
        Map<String, Integer> given = new HashMap<>();
        col.forEach(b -> given.put(b.id(), given.size()));
        col.sort(
            Comparator.comparingInt((ColBox b) -> b.tone().equals("more") ? 1 : 0)
                .thenComparingDouble(b -> bary(b.id(), links, pos))
                .thenComparingInt(b -> given.get(b.id())));
      }
      for (int i = 0; i < col.size(); i++) {
        pos.put(col.get(i).id(), (i + 0.5) / col.size());
      }
      out.add(col);
    }
    return out;
  }

  private static double bary(String id, List<ColLink> links, Map<String, Double> pos) {
    return links.stream()
        .filter(l -> l.to().equals(id) && pos.containsKey(l.from()))
        .mapToDouble(l -> pos.get(l.from()))
        .average()
        .orElse(2);
  }

  private List<Link> route(List<ColLink> links) {
    Map<ColLink, Integer> outY = ports(links, true);
    Map<ColLink, Integer> inY = ports(links, false);
    Map<Integer, Integer> track = new HashMap<>();
    int skip = 0;
    List<Link> out = new ArrayList<>();
    for (ColLink l : links) {
      Box a = placed.get(l.from());
      Box b = placed.get(l.to());
      int ca = colOf.get(l.from());
      int cb = colOf.get(l.to());
      int ay = outY.get(l);
      int by = inY.get(l);
      int x0 = a.x() + a.w();
      if (cb == ca + 1) {
        int t = track.merge(ca, 1, Integer::sum) - 1;
        int mx = gapX(ca) + ((t % 7) - 3) * 4;
        List<Pt> pts =
            ay == by
                ? List.of(new Pt(x0, ay), new Pt(b.x(), by))
                : List.of(new Pt(x0, ay), new Pt(mx, ay), new Pt(mx, by), new Pt(b.x(), by));
        Pt at = Math.abs(by - ay) >= 18 ? new Pt(mx, (ay + by) / 2) : new Pt(gapX(ca), ay);
        out.add(new Link(pts, l.label(), at, l.weight(), l.dashed()));
      } else {
        int yb = bottom + PAD + 6 + (skip++ % 4) * 5;
        int m1 = gapX(ca);
        int m2 = gapX(cb - 1);
        List<Pt> pts =
            List.of(
                new Pt(x0, ay),
                new Pt(m1, ay),
                new Pt(m1, yb),
                new Pt(m2, yb),
                new Pt(m2, by),
                new Pt(b.x(), by));
        out.add(new Link(pts, l.label(), new Pt((m1 + m2) / 2, yb), l.weight(), l.dashed()));
      }
    }
    return out;
  }

  /** 열 c 와 c+1 사이 틈 가운데 x. */
  private int gapX(int c) {
    return laneX(c) + laneW + GAP / 2;
  }

  /** 나가는 선은 오른쪽 변, 들어오는 선은 왼쪽 변에 상대 상자 y 순으로 고르게. */
  private Map<ColLink, Integer> ports(List<ColLink> links, boolean outgoing) {
    Map<ColLink, Integer> y = new HashMap<>();
    for (Map.Entry<String, Box> en : placed.entrySet()) {
      List<ColLink> ls =
          new ArrayList<>(
              links.stream()
                  .filter(l -> (outgoing ? l.from() : l.to()).equals(en.getKey()))
                  .toList());
      ls.sort(Comparator.comparingInt((ColLink l) -> placed.get(outgoing ? l.to() : l.from()).y()));
      Box b = en.getValue();
      for (int i = 0; i < ls.size(); i++) {
        y.put(ls.get(i), b.y() + b.h() * (i + 1) / (ls.size() + 1));
      }
    }
    return y;
  }
}
