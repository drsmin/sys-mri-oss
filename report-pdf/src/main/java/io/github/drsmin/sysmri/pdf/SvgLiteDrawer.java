package io.github.drsmin.sysmri.pdf;

import com.openhtmltopdf.css.sheet.FontFaceRule;
import com.openhtmltopdf.css.style.CssContext;
import com.openhtmltopdf.extend.OutputDevice;
import com.openhtmltopdf.extend.SVGDrawer;
import com.openhtmltopdf.layout.SharedContext;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.render.Box;
import com.openhtmltopdf.render.RenderingContext;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * 결과서 그림용 작은 SVG 그리개(D-073). core {@code MriSvg} 가 쓰는 좁은 어휘 — {@code rect}·{@code line}·{@code
 * polyline}·{@code polygon}·{@code text}·{@code g} 와 표현
 * 속성(fill·stroke·stroke-width·stroke-dasharray·rx·font-size·font-weight·text-anchor) — 만 읽어 PDF 에
 * 벡터로 그린다. Batik 같은 외부 SVG 라이브러리를 들이지 않으려는 것이다(폐쇄망 반입·취약점 관리 부담). 그 밖의 요소·속성은 무시한다. 글자는 결과서
 * 글꼴(TTF)의 윤곽선으로 그린다(PDF 안에서 글자 검색은 안 된다 — 같은 내용은 그림 아래 설명과 xlsx 표에 있다).
 */
final class SvgLiteDrawer implements SVGDrawer {

  private final Font regular;
  private final Font bold;

  SvgLiteDrawer(List<Path> fonts) {
    Font r = load(fonts.isEmpty() ? null : fonts.get(0));
    Font b = fonts.size() > 1 ? load(fonts.get(1)) : null;
    this.regular = r == null ? new Font(Font.SANS_SERIF, Font.PLAIN, 10) : r;
    this.bold = b == null ? regular.deriveFont(Font.BOLD) : b;
  }

  private static Font load(Path p) {
    if (p == null) {
      return null;
    }
    try {
      return Font.createFont(Font.TRUETYPE_FONT, p.toFile());
    } catch (IOException | FontFormatException e) {
      return null;
    }
  }

  @Override
  public void importFontFaceRules(List<FontFaceRule> rules, SharedContext ctx) {
    // 결과서는 @font-face 를 쓰지 않는다 — 글꼴은 생성자에서 받는다
  }

  @Override
  public void addFontFile(File font, String family, Integer weight, FontStyle style) {
    // 같은 이유로 무시한다
  }

  @Override
  public SVGImage buildSVGImage(
      Element svg, Box box, CssContext c, double cssWidth, double cssHeight, double dotsPerPixel) {
    double w = number(svg, "width", cssWidth > 0 ? cssWidth : 300);
    double h = number(svg, "height", cssHeight > 0 ? cssHeight : 150);
    return new Image(svg, w, h, dotsPerPixel);
  }

  @Override
  public void close() {
    // 붙잡은 자원 없음
  }

  /** SVG 하나. 크기 단위는 CSS px, 그릴 때 장치 단위로 늘린다. */
  private final class Image implements SVGImage {

    private final Element svg;
    private final double w;
    private final double h;
    private final double dpp;

    Image(Element svg, double w, double h, double dpp) {
      this.svg = svg;
      this.w = w;
      this.h = h;
      this.dpp = dpp;
    }

    @Override
    public int getIntrinsicWidth() {
      return (int) Math.round(w * dpp);
    }

    @Override
    public int getIntrinsicHeight() {
      return (int) Math.round(h * dpp);
    }

    @Override
    public void drawSVG(OutputDevice out, RenderingContext ctx, double x, double y) {
      out.drawWithGraphics(
          (float) x,
          (float) y,
          (float) (w * dpp),
          (float) (h * dpp),
          g -> {
            children(g, svg);
          });
    }
  }

  private void children(Graphics2D g, Element parent) {
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e) {
        element(g, e);
      }
    }
  }

  private void element(Graphics2D g, Element e) {
    switch (e.getLocalName() == null ? e.getTagName() : e.getLocalName()) {
      case "g" -> children(g, e);
      case "rect" -> shape(g, e, rect(e), true);
      case "line" ->
          shape(
              g,
              e,
              new Line2D.Double(
                  number(e, "x1", 0), number(e, "y1", 0), number(e, "x2", 0), number(e, "y2", 0)),
              false);
      case "polyline" -> shape(g, e, poly(e, false), false);
      case "polygon" -> shape(g, e, poly(e, true), true);
      case "text" -> text(g, e);
      default -> {
        // 결과서 그림은 이 밖의 요소를 쓰지 않는다
      }
    }
  }

  private static Shape rect(Element e) {
    double rx = number(e, "rx", 0);
    return new RoundRectangle2D.Double(
        number(e, "x", 0),
        number(e, "y", 0),
        number(e, "width", 0),
        number(e, "height", 0),
        rx * 2,
        rx * 2);
  }

  private static Shape poly(Element e, boolean close) {
    String[] ps = e.getAttribute("points").trim().split("[\\s,]+");
    Path2D.Double p = new Path2D.Double();
    for (int i = 0; i + 1 < ps.length; i += 2) {
      double x = Double.parseDouble(ps[i]);
      double y = Double.parseDouble(ps[i + 1]);
      if (i == 0) {
        p.moveTo(x, y);
      } else {
        p.lineTo(x, y);
      }
    }
    if (close) {
      p.closePath();
    }
    return p;
  }

  /** SVG 기본값을 따른다: fill 은 없으면 검정(polyline 은 없음), stroke 는 없으면 그리지 않는다. */
  private static void shape(Graphics2D g, Element e, Shape s, boolean fillable) {
    Color fill = color(e.getAttribute("fill"), fillable ? Color.BLACK : null);
    if (fill != null) {
      g.setColor(fill);
      g.fill(s);
    }
    Color stroke = color(e.getAttribute("stroke"), null);
    if (stroke != null) {
      g.setColor(stroke);
      g.setStroke(stroke(e));
      g.draw(s);
    }
  }

  private static BasicStroke stroke(Element e) {
    float width = (float) number(e, "stroke-width", 1);
    String dash = e.getAttribute("stroke-dasharray").trim();
    if (dash.isEmpty() || dash.equals("none")) {
      return new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER);
    }
    String[] parts = dash.split("[\\s,]+");
    float[] d = new float[parts.length];
    for (int i = 0; i < parts.length; i++) {
      d[i] = Float.parseFloat(parts[i]);
    }
    return new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, d, 0);
  }

  private void text(Graphics2D g, Element e) {
    String s = e.getTextContent();
    if (s == null || s.isBlank()) {
      return;
    }
    boolean b = e.getAttribute("font-weight").equals("bold");
    Font f = (b ? bold : regular).deriveFont((float) number(e, "font-size", 12));
    g.setFont(f);
    g.setColor(color(e.getAttribute("fill"), Color.BLACK));
    double x = number(e, "x", 0);
    double width = g.getFontMetrics(f).getStringBounds(s, g).getWidth();
    switch (e.getAttribute("text-anchor")) {
      case "middle" -> x -= width / 2;
      case "end" -> x -= width;
      default -> {
        // start
      }
    }
    // 글자는 윤곽선(벡터 도형)으로 채운다 — PDF 글꼴 대응(표준 14 글꼴 등)을 거치지 않아 한글이 빠지지 않는다
    g.fill(
        f.createGlyphVector(g.getFontRenderContext(), s)
            .getOutline((float) x, (float) number(e, "y", 0)));
  }

  static Color color(String v, Color fallback) {
    if (v == null || v.isBlank()) {
      return fallback;
    }
    if (v.equals("none")) {
      return null;
    }
    if (v.startsWith("#") && v.length() == 7) {
      return new Color(Integer.parseInt(v.substring(1), 16));
    }
    if (v.startsWith("#") && v.length() == 4) {
      int r = Integer.parseInt(v.substring(1, 2), 16) * 17;
      int gr = Integer.parseInt(v.substring(2, 3), 16) * 17;
      int b = Integer.parseInt(v.substring(3, 4), 16) * 17;
      return new Color(r, gr, b);
    }
    return fallback;
  }

  static double number(Element e, String attr, double fallback) {
    String v = e.getAttribute(attr).trim().replace("px", "");
    if (v.isEmpty()) {
      return fallback;
    }
    try {
      return Double.parseDouble(v);
    } catch (NumberFormatException ex) {
      return fallback;
    }
  }
}
