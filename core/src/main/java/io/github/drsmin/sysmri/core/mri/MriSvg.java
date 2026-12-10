package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriFigure.Box;
import io.github.drsmin.sysmri.core.mri.MriFigure.Lane;
import io.github.drsmin.sysmri.core.mri.MriFigure.Link;
import io.github.drsmin.sysmri.core.mri.MriFigure.Pt;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 그림 → SVG(D-073). 일부러 좁은 어휘만 쓴다: {@code rect}·{@code polyline}·{@code polygon}·{@code text}, 모양은
 * 표현 속성(class·style· marker·path 없음). 브라우저는 이 SVG 를 그대로 그리고, PDF 는 report-pdf 의 그리개가 같은 어휘만 읽어 그린다
 * — 두 출력이 같은 그림이 된다.
 */
public final class MriSvg {

  static final double TITLE = 11;
  static final double SUB = 9;
  static final double LABEL = 8.5;
  static final double LANE = 9.5;

  static final String LINE = "#7d8aa0";

  /** 상자 색: 채움·테두리·제목 글자. */
  private static final Map<String, String[]> TONES =
      Map.of(
          "base", new String[] {"#f2f6fc", "#3b6fd8", "#1f3a6b"},
          "db", new String[] {"#eaf5ee", "#2e8b57", "#1e5c3a"},
          "ext", new String[] {"#fff6e3", "#d68910", "#7a4f00"},
          "more", new String[] {"#f4f5f7", "#8a93a3", "#4a5363"},
          "high", new String[] {"#fde2e1", "#c0392b", "#8c1f17"},
          "mid", new String[] {"#fff1d6", "#d68910", "#7a4f00"},
          "low", new String[] {"#e4f2e4", "#2e8b57", "#1e5c3a"});

  private MriSvg() {}

  public static String render(MriFigure f) {
    StringBuilder sb = new StringBuilder(8 * 1024);
    sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
        .append(f.width())
        .append("\" height=\"")
        .append(f.height())
        .append("\" viewBox=\"0 0 ")
        .append(f.width())
        .append(' ')
        .append(f.height())
        .append("\" font-family=\"")
        .append(MriHtml.FONT_FAMILY)
        .append(", Malgun Gothic, Apple SD Gothic Neo, Noto Sans KR, sans-serif\">");
    for (Lane l : f.lanes()) {
      lane(sb, l);
    }
    for (Link l : f.links()) {
      link(sb, l);
    }
    for (Box b : f.boxes()) {
      box(sb, b);
    }
    for (Link l : f.links()) {
      label(sb, l);
    }
    for (MriFigure.Mark m : f.marks()) {
      mark(sb, m);
    }
    return sb.append("</svg>").toString();
  }

  /** 표시 색(D-077). */
  private static final Map<String, String> MARKS =
      Map.of(
          "series", "#3b6fd8",
          "now", "#1f3a6b",
          "rule", "#d68910",
          "axis", "#c9d1de",
          "text", "#3a4352",
          "muted", "#5b6576",
          "up", "#c0392b",
          "down", "#2e8b57");

  private static void mark(StringBuilder sb, MriFigure.Mark m) {
    switch (m) {
      case MriFigure.Line l -> {
        sb.append("<polyline points=\"");
        for (int i = 0; i < l.points().size(); i++) {
          Pt p = l.points().get(i);
          sb.append(i == 0 ? "" : " ").append(p.x()).append(',').append(p.y());
        }
        sb.append("\" fill=\"none\" stroke=\"")
            .append(MARKS.getOrDefault(l.tone(), LINE))
            .append("\" stroke-width=\"")
            .append(num(l.width()))
            .append('"')
            .append(l.dashed() ? " stroke-dasharray=\"3 2\"" : "")
            .append("/>");
      }
      case MriFigure.Dot d -> {
        String c = MARKS.getOrDefault(d.tone(), LINE);
        double r = d.size() / 2.0;
        sb.append("<rect x=\"")
            .append(num(d.x() - r))
            .append("\" y=\"")
            .append(num(d.y() - r))
            .append("\" width=\"")
            .append(d.size())
            .append("\" height=\"")
            .append(d.size())
            .append("\" rx=\"")
            .append(num(r))
            .append("\" fill=\"")
            .append(c)
            .append("\" stroke=\"#ffffff\" stroke-width=\"1\"/>");
      }
      case MriFigure.Label t ->
          text(
              sb,
              t.x(),
              t.y(),
              new Ink(t.size(), MARKS.getOrDefault(t.tone(), "#3a4352"), t.bold(), t.anchor()),
              t.text());
    }
  }

  private static void lane(StringBuilder sb, Lane l) {
    rect(sb, l.x(), l.y(), l.w(), l.h(), new Paint("#f6f8fb", "#e1e6ee", 0.6, false));
    text(sb, l.x() + 7, l.y() + 14, new Ink(LANE, "#5b6576", true, "start"), l.title());
  }

  private static void link(StringBuilder sb, Link l) {
    List<Pt> ps = l.points();
    double width = 0.5 + 0.6 * l.weight();
    sb.append("<polyline points=\"");
    for (int i = 0; i < ps.size(); i++) {
      Pt p = ps.get(i);
      sb.append(i == 0 ? "" : " ").append(p.x()).append(',').append(p.y());
    }
    sb.append("\" fill=\"none\" stroke=\"")
        .append(LINE)
        .append("\" stroke-width=\"")
        .append(num(width))
        .append('"')
        .append(l.dashed() ? " stroke-dasharray=\"4 3\"" : "")
        .append("/>");
    arrow(sb, ps.get(ps.size() - 2), ps.get(ps.size() - 1), 4 + l.weight());
  }

  /** 마지막 선분 끝의 화살촉(삼각형). */
  private static void arrow(StringBuilder sb, Pt from, Pt to, double size) {
    double dx = to.x() - from.x();
    double dy = to.y() - from.y();
    double len = Math.hypot(dx, dy);
    if (len == 0) {
      return;
    }
    double ux = dx / len;
    double uy = dy / len;
    double bx = to.x() - ux * size * 1.6;
    double by = to.y() - uy * size * 1.6;
    sb.append("<polygon points=\"")
        .append(num(to.x()))
        .append(',')
        .append(num(to.y()))
        .append(' ')
        .append(num(bx - uy * size * 0.75))
        .append(',')
        .append(num(by + ux * size * 0.75))
        .append(' ')
        .append(num(bx + uy * size * 0.75))
        .append(',')
        .append(num(by - ux * size * 0.75))
        .append("\" fill=\"")
        .append(LINE)
        .append("\"/>");
  }

  private static void label(StringBuilder sb, Link l) {
    if (l.label().isEmpty()) {
      return;
    }
    double w = MriFigure.textWidth(l.label(), LABEL) + 6;
    double h = LABEL + 5;
    rect(
        sb,
        l.at().x() - w / 2,
        l.at().y() - h / 2,
        w,
        h,
        new Paint("#ffffff", "#c9d1de", 0.5, false));
    Ink ink = new Ink(LABEL, "#3a4352", false, "middle");
    text(sb, l.at().x(), l.at().y() + LABEL * 0.36, ink, l.label());
  }

  private static void box(StringBuilder sb, Box b) {
    String[] c = TONES.getOrDefault(b.tone(), TONES.get("base"));
    rect(sb, b.x(), b.y(), b.w(), b.h(), new Paint(c[0], c[1], 1, b.tone().equals("more")));
    double cx = b.x() + b.w() / 2.0;
    double room = b.w() - 10;
    Ink title = new Ink(TITLE, c[2], true, "middle");
    String t = MriFigure.fit(b.title(), TITLE, room);
    double mid = b.y() + b.h() / 2.0;
    if (b.sub().isEmpty()) {
      text(sb, cx, mid + TITLE * 0.36, title, t);
      return;
    }
    text(sb, cx, mid - 2, title, t);
    Ink sub = new Ink(SUB, "#4a5363", false, "middle");
    text(sb, cx, mid + SUB + 1, sub, MriFigure.fit(b.sub(), SUB, room));
  }

  /** 칠: 채움·테두리·굵기·점선. */
  private record Paint(String fill, String stroke, double width, boolean dashed) {}

  /** 글자: 크기·색·굵게·정렬. */
  private record Ink(double size, String fill, boolean bold, String anchor) {}

  private static void rect(StringBuilder sb, double x, double y, double w, double h, Paint p) {
    sb.append("<rect x=\"")
        .append(num(x))
        .append("\" y=\"")
        .append(num(y))
        .append("\" width=\"")
        .append(num(w))
        .append("\" height=\"")
        .append(num(h))
        .append("\" rx=\"3\" fill=\"")
        .append(p.fill())
        .append("\" stroke=\"")
        .append(p.stroke())
        .append("\" stroke-width=\"")
        .append(num(p.width()))
        .append('"')
        .append(p.dashed() ? " stroke-dasharray=\"3 2\"" : "")
        .append("/>");
  }

  private static void text(StringBuilder sb, double x, double y, Ink k, String s) {
    sb.append("<text x=\"")
        .append(num(x))
        .append("\" y=\"")
        .append(num(y))
        .append("\" font-size=\"")
        .append(num(k.size()))
        .append("\" fill=\"")
        .append(k.fill())
        .append('"')
        .append(k.bold() ? " font-weight=\"bold\"" : "")
        .append(" text-anchor=\"")
        .append(k.anchor())
        .append("\">")
        .append(MriHtml.esc(s))
        .append("</text>");
  }

  static String num(double v) {
    if (v == Math.rint(v)) {
      return String.valueOf((long) v);
    }
    return String.format(Locale.ROOT, "%.1f", v);
  }
}
