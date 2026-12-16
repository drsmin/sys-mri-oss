package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.mri.MriReport.Bar;
import io.github.drsmin.sysmri.core.mri.MriReport.Bars;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.FlowLine;
import io.github.drsmin.sysmri.core.mri.MriReport.FlowStep;
import io.github.drsmin.sysmri.core.mri.MriReport.Flows;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.mri.MriReport.Table;
import io.github.drsmin.sysmri.core.mri.MriReport.Text;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 결과서 → 인쇄용 XHTML 한 파일(D-063). 같은 문서를 브라우저로 열어 인쇄하거나, {@link PdfRenderer} 가 PDF 로 굽는다. XML 로 읽혀야
 * 하므로 닫는 태그·실체 참조를 지킨다. A4 세로, 표지·목차·장마다 새 쪽, 머리말·쪽 번호는 CSS {@code @page} 로.
 */
public final class MriHtml {

  /** PDF 렌더러가 글꼴을 이 이름으로 등록한다. */
  public static final String FONT_FAMILY = "SysmriSans";

  private static final Set<String> HIGH = Set.of("치명", "높음", "지원 종료", "취약", "미분류");
  private static final Set<String> MID = Set.of("중간", "구식", "보통", "부분");
  private static final Set<String> LOW = Set.of("낮음", "정상", "참고", "완전", "변형");

  /** 이 글자 수 이하인 칸은 줄바꿈하지 않는다. */
  static final int NARROW = 8;

  private MriHtml() {}

  /**
   * @param pdf PDF 용이면 책갈피(PDF 목차)를 머리에 넣는다. 브라우저용은 넣지 않는다
   */
  public static String render(MriReport r, boolean pdf) {
    StringBuilder sb = new StringBuilder(64 * 1024);
    sb.append("<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" lang=\"")
        .append(Tr.active() ? "en" : "ko")
        .append("\"><head>")
        .append("<meta charset=\"utf-8\"/><title>")
        .append(esc(r.title()))
        .append("</title>");
    r.meta().forEach((k, v) -> meta(sb, k, v));
    sb.append("<style>").append(css(r)).append("</style>");
    if (pdf) {
      sb.append("<bookmarks>");
      for (int i = 0; i < r.chapters().size(); i++) {
        sb.append("<bookmark name=\"")
            .append(esc((i + 1) + ". " + r.chapters().get(i).title()))
            .append("\" href=\"#ch")
            .append(i + 1)
            .append("\"/>");
      }
      sb.append("</bookmarks>");
    }
    sb.append("</head><body>");
    cover(sb, r);
    toc(sb, r);
    for (int i = 0; i < r.chapters().size(); i++) {
      chapter(sb, r.chapters().get(i), i + 1, r.criteria());
    }
    return sb.append("</body></html>\n").toString();
  }

  private static void meta(StringBuilder sb, String k, String v) {
    if (k.equals(t("작성 기관"))) {
      sb.append("<meta name=\"author\" content=\"").append(esc(v)).append("\"/>");
    }
  }

  private static void cover(StringBuilder sb, MriReport r) {
    String system = r.meta().getOrDefault(t("시스템"), "");
    sb.append("<div class=\"cover\"><div class=\"cover-band\"></div>")
        .append("<p class=\"cover-kicker\">SYSTEM MRI · ")
        .append(t("정적 분석 결과서"))
        .append("</p>")
        .append("<h1 class=\"cover-title\">")
        .append(esc(r.title()))
        .append("</h1>");
    if (!system.isEmpty()) {
      sb.append("<p class=\"cover-system\">").append(esc(system)).append("</p>");
    }
    sb.append("<table class=\"cover-meta\"><tbody>");
    for (Map.Entry<String, String> e : r.meta().entrySet()) {
      sb.append("<tr><th>")
          .append(esc(e.getKey()))
          .append("</th><td>")
          .append(esc(e.getValue()))
          .append("</td></tr>");
    }
    sb.append("</tbody></table>")
        .append("<p class=\"cover-foot\">")
        .append(t("이 문서는 SYS-MRI 가 원문을 정적 분석해 자동으로 만들었다. 같은 원문·규칙이면 같은 결과가 나온다."))
        .append("</p></div>");
  }

  private static void toc(StringBuilder sb, MriReport r) {
    sb.append(
        "<div class=\"toc\"><h1 class=\"toc-title\">"
            + t("목차")
            + "</h1><table class=\"toc-list\"><tbody>");
    for (int i = 0; i < r.chapters().size(); i++) {
      sb.append("<tr><td class=\"toc-no\">")
          .append(i + 1)
          .append(".</td><td class=\"toc-name\"><a href=\"#ch")
          .append(i + 1)
          .append("\">")
          .append(esc(r.chapters().get(i).title()))
          .append("</a></td><td class=\"toc-page\"><a class=\"pn\" href=\"#ch")
          .append(i + 1)
          .append("\"></a></td></tr>");
    }
    sb.append("</tbody></table></div>");
  }

  private static void chapter(StringBuilder sb, Chapter c, int no, MriCriteria k) {
    sb.append("<div class=\"chapter\" id=\"ch")
        .append(no)
        .append("\"><h1 class=\"ch-title\"><span class=\"ch-no\">")
        .append(no)
        .append("</span>")
        .append(esc(c.title()))
        .append("</h1>");
    int sub = 0;
    for (Block b : c.blocks()) {
      if (b instanceof Heading h) {
        sub++;
        sb.append("<h2>").append(no).append('.').append(sub).append(' ').append(esc(h.text()));
        sb.append("</h2>");
      } else {
        block(sb, b, k);
      }
    }
    sb.append("</div>");
  }

  private static void block(StringBuilder sb, Block b, MriCriteria k) {
    switch (b) {
      case Text t -> sb.append("<p>").append(esc(t.text())).append("</p>");
      case Table t -> table(sb, t, k);
      case Bars bars -> bars(sb, bars);
      case Flows f -> flows(sb, f);
      case Cards c -> cards(sb, c.metrics());
      case MriReport.Diagram d -> diagram(sb, d);
      case Heading h -> sb.append("<h2>").append(esc(h.text())).append("</h2>");
      case MriReport.SheetOnly x -> {
        // xlsx·md 전용(D-100)
      }
    }
  }

  private static void table(StringBuilder sb, Table t, MriCriteria k) {
    Sheet s = t.sheet();
    sb.append("<p class=\"caption\">").append(esc(s.title())).append("</p>");
    if (!s.note().isEmpty()) {
      sb.append("<p class=\"note\">").append(esc(s.note())).append("</p>");
    }
    if (s.rows().isEmpty()) {
      sb.append("<p class=\"empty\">").append(t("해당 없음")).append("</p>");
      return;
    }
    boolean[] narrow = narrow(s);
    sb.append("<table class=\"grid\"><thead><tr>");
    for (int c = 0; c < s.header().size(); c++) {
      sb.append(narrow[c] ? "<th class=\"nw\">" : "<th>").append(esc(s.header().get(c)));
      sb.append("</th>");
    }
    sb.append("</tr></thead><tbody>");
    for (List<String> row : s.rows()) {
      sb.append("<tr>");
      for (int c = 0; c < row.size(); c++) {
        String v = row.get(c);
        String cls = (c == t.toneColumn() ? "tone " + toneOf(v, k) : "") + (narrow[c] ? " nw" : "");
        sb.append(cls.isBlank() ? "<td>" : "<td class=\"" + cls.trim() + "\">")
            .append(esc(v))
            .append("</td>");
      }
      sb.append("</tr>");
    }
    sb.append("</tbody></table>");
  }

  /** 짧은 칸(머리·값 모두 {@value #NARROW}자 이하)은 줄바꿈하지 않는다 — 글자 단위로 세로로 쪼개지지 않게. */
  private static boolean[] narrow(Sheet s) {
    boolean[] out = new boolean[s.header().size()];
    for (int c = 0; c < out.length; c++) {
      int max = s.header().get(c).length();
      for (List<String> row : s.rows()) {
        max = Math.max(max, row.get(c).length());
      }
      out[c] = max <= NARROW;
    }
    return out;
  }

  /** 칸 값의 색: 등급·상태 낱말 또는 점수(0~100). */
  static String toneOf(String shown, MriCriteria k) {
    String v = Tr.korean(shown); // 영어 판(D-148)은 칸이 영어라 사전을 거꾸로 본다
    String grade = k.gradeTone(v);
    if (grade != null) {
      return grade;
    }
    if (HIGH.contains(v)) {
      return "high";
    }
    if (MID.contains(v)) {
      return "mid";
    }
    if (LOW.contains(v)) {
      return "low";
    }
    if (v.matches("\\d{1,3}")) {
      return k.tone(Integer.parseInt(v));
    }
    return "";
  }

  private static void bars(StringBuilder sb, Bars bars) {
    sb.append("<p class=\"caption\">").append(esc(bars.caption())).append("</p>");
    sb.append("<table class=\"bars\"><tbody>");
    for (Bar b : bars.bars()) {
      int w = b.max() <= 0 ? 0 : (int) Math.round(100.0 * b.value() / b.max());
      sb.append("<tr><td class=\"bar-label\">")
          .append(esc(b.label()))
          .append("</td><td class=\"bar-cell\"><div class=\"track\"><div class=\"fill ")
          .append(b.tone())
          .append("\" style=\"width:")
          .append(Math.max(w, b.value() > 0 ? 1 : 0))
          .append("%\"></div></div></td><td class=\"bar-note\">")
          .append(esc(b.note()))
          .append("</td></tr>");
    }
    sb.append("</tbody></table>");
  }

  private static void flows(StringBuilder sb, Flows f) {
    for (FlowLine l : f.lines()) {
      sb.append("<div class=\"flow\"><p class=\"flow-title\">")
          .append(esc(l.title()))
          .append(" <span class=\"flow-sub\">")
          .append(esc(l.sub()))
          .append("</span></p><div class=\"steps\">");
      for (int i = 0; i < l.steps().size(); i++) {
        FlowStep s = l.steps().get(i);
        if (i > 0) {
          sb.append("<span class=\"arrow\">&#8594;</span>");
        }
        sb.append("<span class=\"step\"><span class=\"step-stage\">")
            .append(esc(s.stage()))
            .append("</span><span class=\"step-name\">")
            .append(esc(s.name()))
            .append("</span></span>");
      }
      sb.append("</div></div>");
    }
  }

  /** 그림: 인라인 SVG. 브라우저는 그대로, PDF 는 report-pdf 그리개가 같은 SVG 를 그린다(D-073). */
  private static void diagram(StringBuilder sb, MriReport.Diagram d) {
    sb.append("<div class=\"figure\"><p class=\"caption\">")
        .append(esc(d.caption()))
        .append("</p><div class=\"fig-body\">")
        .append(MriSvg.render(d.figure()))
        .append("</div>");
    if (!d.note().isEmpty()) {
      sb.append("<p class=\"note fig-note\">").append(esc(d.note())).append("</p>");
    }
    sb.append("</div>");
  }

  private static void cards(StringBuilder sb, List<Metric> ms) {
    sb.append("<table class=\"cards\"><tbody>");
    int per = ms.size() == 5 ? 5 : 4;
    String width = "width:" + (100 / per) + "%";
    for (int i = 0; i < ms.size(); i += per) {
      sb.append("<tr>");
      for (int j = i; j < i + per; j++) {
        if (j >= ms.size()) {
          sb.append("<td class=\"card-empty\" style=\"").append(width).append("\"></td>");
          continue;
        }
        Metric m = ms.get(j);
        sb.append("<td class=\"card ")
            .append(m.tone())
            .append("\" style=\"")
            .append(width)
            .append("\"><div class=\"card-label\">")
            .append(esc(m.label()))
            .append("</div><div class=\"card-value\">")
            .append(esc(m.value()))
            .append("</div><div class=\"card-note\">")
            .append(esc(m.note()))
            .append("</div></td>");
      }
      sb.append("</tr>");
    }
    sb.append("</tbody></table>");
  }

  private static String css(MriReport r) {
    String header = cssString(r.title());
    String system = cssString(r.meta().getOrDefault(t("시스템"), ""));
    return MriCss.PAGE
            .replace("$HEADER", header)
            .replace("$SYSTEM", system)
            .replace("$FONT", FONT_FAMILY)
        + MriCss.BODY.replace("$FONT", FONT_FAMILY);
  }

  /** CSS 문자열 안: 따옴표·역슬래시는 빼고 XML 로 읽히게. */
  private static String cssString(String s) {
    return esc(s.replace("\"", "").replace("'", "").replace("\\", ""));
  }

  /** XML 로도 읽히게: 제어 문자는 빼고 다섯 글자를 바꾼다. */
  static String esc(String s) {
    if (s == null) {
      return "";
    }
    StringBuilder b = new StringBuilder(s.length() + 16);
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '&' -> b.append("&amp;");
        case '<' -> b.append("&lt;");
        case '>' -> b.append("&gt;");
        case '"' -> b.append("&quot;");
        case '\'' -> b.append("&#39;");
        default -> {
          if (c >= 0x20 || c == '\n' || c == '\t') {
            b.append(c);
          }
        }
      }
    }
    return b.toString();
  }
}
