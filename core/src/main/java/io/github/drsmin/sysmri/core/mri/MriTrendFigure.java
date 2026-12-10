package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriFigure.Dot;
import io.github.drsmin.sysmri.core.mri.MriFigure.Label;
import io.github.drsmin.sysmri.core.mri.MriFigure.Lane;
import io.github.drsmin.sysmri.core.mri.MriFigure.Line;
import io.github.drsmin.sysmri.core.mri.MriFigure.Mark;
import io.github.drsmin.sysmri.core.mri.MriFigure.Pt;
import io.github.drsmin.sysmri.core.mri.MriTrend.Series;
import io.github.drsmin.sysmri.core.mri.MriTrend.Step;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 작은 추이 그림(D-077): 지표마다 칸 하나({@link #COLS}열). 칸 안은 회차 값 꺾은선·점·값 글, 가로축 작성일, 규칙 판이 바뀐 회차 사이 주황 점선,
 * 오른쪽 위 처음 대비 변화. 세로축은 칸마다 그 지표의 최소~최대다. 좌표는 모두 정수로 정해 같은 추이면 같은 SVG 다.
 */
final class MriTrendFigure {

  /** 그림 폭(구조도와 같다). */
  static final int W = 648;

  static final int COLS = 3;
  static final int PANEL_H = 96;
  static final int GAP = 10;

  /** 그림에 싣는 지표 칸 상한(넘으면 표에만). */
  static final int MAX_PANELS = 12;

  /** 값 글을 모든 점에 붙이는 회차 상한(넘으면 처음·마지막만). */
  static final int ALL_VALUES = 6;

  /** 가로축 글을 모든 회차에 붙이는 상한. */
  static final int ALL_DATES = 8;

  private MriTrendFigure() {}

  /** 그림에 싣는 지표(값이 하나라도 있는 것, 앞에서부터 {@link #MAX_PANELS}개). */
  static List<Series> panels(MriTrend t) {
    return t.series().stream()
        .filter(s -> s.values().stream().anyMatch(Objects::nonNull))
        .limit(MAX_PANELS)
        .toList();
  }

  static MriFigure of(MriTrend t) {
    List<Series> ps = panels(t);
    int pw = (W - GAP * (COLS - 1)) / COLS;
    int rows = (ps.size() + COLS - 1) / COLS;
    int height = Math.max(PANEL_H, rows * PANEL_H + (rows - 1) * GAP);
    List<Lane> lanes = new ArrayList<>();
    List<Mark> marks = new ArrayList<>();
    List<String> xs = xLabels(t);
    for (int p = 0; p < ps.size(); p++) {
      Series s = ps.get(p);
      Panel box = new Panel((p % COLS) * (pw + GAP), (p / COLS) * (PANEL_H + GAP), pw);
      lanes.add(
          new Lane(
              box.x,
              box.y,
              pw,
              PANEL_H,
              s.name() + (s.unit().isEmpty() ? "" : " (" + s.unit() + ")")));
      box.draw(marks, t, s, xs);
    }
    return new MriFigure(W, height, lanes, List.of(), List.of(), marks);
  }

  /** 칸 하나의 자리와 그리는 영역. */
  private record Panel(int x, int y, int w) {

    int left() {
      return x + 20;
    }

    int right() {
      return x + w - 20;
    }

    int top() {
      return y + 32;
    }

    int bottom() {
      return y + PANEL_H - 22;
    }

    void draw(List<Mark> marks, MriTrend t, Series s, List<String> xs) {
      int n = t.rounds().size();
      int[] px = xs(n);
      int[] py = ys(s);
      head(marks, s);
      marks.add(
          new Line(
              List.of(new Pt(x + 8, bottom() + 5), new Pt(x + w - 8, bottom() + 5)),
              "axis",
              0.6,
              false));
      for (Step st : t.steps()) {
        if (!st.ruleGaps().isEmpty()) {
          int bx = (px[st.to() - 1] + px[st.to()]) / 2;
          marks.add(
              new Line(
                  List.of(new Pt(bx, top() - 10), new Pt(bx, bottom() + 5)), "rule", 0.9, true));
        }
      }
      lines(marks, s, px, py);
      points(marks, s, px, py, xs);
    }

    private void head(List<Mark> marks, Series s) {
      String delta = s.delta();
      if (!delta.equals("-")) {
        String tone = delta.equals("같음") ? "muted" : "text";
        marks.add(new Label(x + w - 7, y + 14, "처음 대비 " + delta, 8, "end", false, tone));
      }
    }

    private int[] xs(int n) {
      int[] out = new int[n];
      for (int i = 0; i < n; i++) {
        out[i] =
            n == 1
                ? (left() + right()) / 2
                : left() + (int) Math.round((double) i * (right() - left()) / (n - 1));
      }
      return out;
    }

    /** 세로 자리: 최소~최대를 칸 높이에. 값이 하나뿐이면 가운데. */
    private int[] ys(Series s) {
      long lo =
          s.values().stream().filter(Objects::nonNull).mapToLong(Long::longValue).min().orElse(0);
      long hi =
          s.values().stream().filter(Objects::nonNull).mapToLong(Long::longValue).max().orElse(0);
      int[] out = new int[s.values().size()];
      for (int i = 0; i < out.length; i++) {
        Long v = s.values().get(i);
        if (v == null) {
          continue;
        }
        out[i] =
            hi == lo
                ? (top() + bottom()) / 2
                : bottom() - (int) Math.round((double) (v - lo) * (bottom() - top()) / (hi - lo));
      }
      return out;
    }

    /** 값이 이어진 회차끼리 꺾은선(빠진 회차에서 끊는다). */
    private static void lines(List<Mark> marks, Series s, int[] px, int[] py) {
      List<Pt> run = new ArrayList<>();
      for (int i = 0; i <= px.length; i++) {
        if (i < px.length && s.values().get(i) != null) {
          run.add(new Pt(px[i], py[i]));
          continue;
        }
        if (run.size() > 1) {
          marks.add(new Line(run, "series", 1.6, false));
        }
        run = new ArrayList<>();
      }
    }

    private void points(List<Mark> marks, Series s, int[] px, int[] py, List<String> xs) {
      int n = px.length;
      for (int i = 0; i < n; i++) {
        Long v = s.values().get(i);
        boolean edge = i == 0 || i == n - 1;
        boolean last = i == n - 1;
        if (v != null) {
          marks.add(new Dot(px[i], py[i], last ? 6 : 5, last ? "now" : "series"));
          if (n <= ALL_VALUES || edge) {
            marks.add(new Label(px[i], py[i] - 5, String.valueOf(v), 8, "middle", last, "text"));
          }
        }
        if (n <= ALL_DATES || edge) {
          marks.add(new Label(px[i], y + PANEL_H - 7, xs.get(i), 7.5, "middle", false, "muted"));
        }
      }
    }
  }

  /** 가로축 글: 작성일이 모두 있으면 "YY.MM.DD", 아니면 "N회". */
  private static List<String> xLabels(MriTrend t) {
    List<String> cols = t.columns();
    List<String> out = new ArrayList<>();
    for (int i = 0; i < cols.size(); i++) {
      String c = cols.get(i);
      out.add(c.matches("\\d{4}-\\d{2}-\\d{2}") ? c.substring(2).replace('-', '.') : (i + 1) + "회");
    }
    return out;
  }
}
