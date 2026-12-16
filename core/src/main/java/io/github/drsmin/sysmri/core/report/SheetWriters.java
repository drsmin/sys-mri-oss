package io.github.drsmin.sysmri.core.report;

import static io.github.drsmin.sysmri.core.text.Tr.t;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 표 → Markdown·HTML·엑셀(xlsx)·CSV(FR-103). 의존성 없이 JDK 만 쓴다(폐쇄망·오프라인). HTML 은 CSS 를 안에 넣은 한 파일이라
 * 메일·결재에 그대로 붙는다. xlsx 는 OOXML 최소 구성(inline 문자열, 머리 행 굵게·고정, 줄바꿈 칸)이다.
 */
public final class SheetWriters {

  private SheetWriters() {}

  /** Markdown: 표마다 {@code ## 제목} + 설명 + 표. 칸 안 줄바꿈은 {@code <br>}. */
  public static String markdown(String title, List<Sheet> sheets) {
    StringBuilder sb = new StringBuilder("# ").append(title).append("\n\n");
    for (Sheet s : sheets) {
      sb.append("## ").append(s.title()).append(" (").append(s.rows().size()).append(")\n\n");
      if (!s.note().isEmpty()) {
        sb.append("> ").append(s.note()).append("\n\n");
      }
      if (s.rows().isEmpty()) {
        sb.append("_").append(t("없음")).append("_\n\n");
        continue;
      }
      sb.append(mdRow(s.header()));
      sb.append("|").append(" --- |".repeat(s.header().size())).append('\n');
      s.rows().forEach(r -> sb.append(mdRow(r)));
      sb.append('\n');
    }
    return sb.toString();
  }

  private static String mdRow(List<String> cells) {
    StringBuilder sb = new StringBuilder("|");
    for (String c : cells) {
      sb.append(' ')
          .append(
              c.replace("\\", "\\\\").replace("|", "\\|").replace("\r", "").replace("\n", "<br>"))
          .append(" |");
    }
    return sb.append('\n').toString();
  }

  /** 한 파일 HTML(인쇄 가능). {@code 경고} 표는 눈에 띄게, {@code 위험도} 칸은 색으로. */
  public static String html(String title, List<Sheet> sheets) {
    StringBuilder sb = new StringBuilder();
    sb.append("<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\">")
        .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>")
        .append(esc(title))
        .append("</title><style>")
        .append(CSS)
        .append("</style></head><body><h1>")
        .append(esc(title))
        .append("</h1><nav>");
    for (int i = 0; i < sheets.size(); i++) {
      sb.append("<a href=\"#s")
          .append(i)
          .append("\">")
          .append(esc(sheets.get(i).title()))
          .append(" <span>")
          .append(sheets.get(i).rows().size())
          .append("</span></a>");
    }
    sb.append("</nav>");
    for (int i = 0; i < sheets.size(); i++) {
      htmlSheet(sb, sheets.get(i), i);
    }
    return sb.append("</body></html>\n").toString();
  }

  private static void htmlSheet(StringBuilder sb, Sheet s, int i) {
    boolean warn = s.title().equals("경고");
    sb.append("<section id=\"s")
        .append(i)
        .append("\"")
        .append(warn ? " class=\"warn\"" : "")
        .append("><h2>")
        .append(esc(s.title()))
        .append("</h2>");
    if (!s.note().isEmpty()) {
      sb.append("<p class=\"note\">").append(esc(s.note())).append("</p>");
    }
    if (s.rows().isEmpty()) {
      sb.append("<p class=\"empty\">없음</p></section>");
      return;
    }
    int levelCol = s.header().indexOf("위험도");
    sb.append("<table><thead><tr>");
    s.header().forEach(h -> sb.append("<th>").append(esc(h)).append("</th>"));
    sb.append("</tr></thead><tbody>");
    for (List<String> r : s.rows()) {
      sb.append("<tr>");
      for (int c = 0; c < r.size(); c++) {
        String v = r.get(c);
        String cls = c == levelCol ? " class=\"risk " + riskClass(v) + "\"" : "";
        sb.append("<td")
            .append(cls)
            .append(">")
            .append(esc(v).replace("\n", "<br>"))
            .append("</td>");
      }
      sb.append("</tr>");
    }
    sb.append("</tbody></table></section>");
  }

  private static String riskClass(String level) {
    return switch (level) {
      case "높음" -> "high";
      case "중간" -> "mid";
      default -> "low";
    };
  }

  private static final String CSS =
      "body{font-family:'Pretendard','Malgun Gothic','Apple SD Gothic Neo',sans-serif;margin:24px;color:#1d2430;"
          + "background:#fff;font-size:13px}h1{font-size:20px;margin:0 0 12px}h2{font-size:15px;margin:24px 0 6px;"
          + "border-left:4px solid #3b6fd8;padding-left:8px}nav{display:flex;flex-wrap:wrap;gap:6px;margin-bottom:8px}"
          + "nav a{border:1px solid #d4d9e2;border-radius:12px;padding:2px 10px;color:#1d2430;text-decoration:none}"
          + "nav a span{color:#6b7584}.note{color:#5b6576;margin:0 0 6px}table{border-collapse:collapse;width:100%}"
          + "th,td{border:1px solid #d4d9e2;padding:4px 6px;vertical-align:top;text-align:left;word-break:break-all}"
          + "th{background:#eef2f8;font-weight:600}tr:nth-child(even) td{background:#fafbfd}"
          + ".risk.high{background:#fde2e1!important;color:#a1231b;font-weight:600}"
          + ".risk.mid{background:#fff1d6!important;color:#8a5a00}.risk.low{color:#3c6b3c}"
          + ".warn td{background:#fff8e6!important}.empty{color:#8a93a3}"
          + "@media print{nav{display:none}body{margin:8mm}section{break-inside:avoid-page}}";

  static String esc(String s) {
    return s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;");
  }

  /** CSV(UTF-8 BOM — 엑셀이 한글을 바로 읽는다). */
  public static String csv(Sheet s) {
    StringBuilder sb = new StringBuilder("\uFEFF");
    sb.append(csvRow(s.header()));
    s.rows().forEach(r -> sb.append(csvRow(r)));
    return sb.toString();
  }

  private static String csvRow(List<String> cells) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < cells.size(); i++) {
      if (i > 0) {
        sb.append(',');
      }
      String c = cells.get(i);
      boolean quote = c.contains(",") || c.contains("\"") || c.contains("\n") || c.startsWith("=");
      sb.append(quote ? "\"" + c.replace("\"", "\"\"") + "\"" : c);
    }
    return sb.append("\r\n").toString();
  }

  /** 엑셀 통합 문서. 시트 이름은 31자·금지 문자 없이 줄이고, 겹치면 번호를 붙인다. */
  public static void xlsx(List<Sheet> sheets, OutputStream out) throws IOException {
    ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
    put(zip, "[Content_Types].xml", contentTypes(sheets.size()));
    put(
        zip,
        "_rels/.rels",
        XML
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/"
            + "relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
    StringBuilder wb =
        new StringBuilder(XML)
            .append(
                "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ")
            .append(
                "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
    StringBuilder rels =
        new StringBuilder(XML)
            .append(
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
    java.util.Set<String> used = new java.util.HashSet<>();
    for (int i = 0; i < sheets.size(); i++) {
      String name = sheetName(sheets.get(i).title(), used);
      wb.append("<sheet name=\"")
          .append(esc(name))
          .append("\" sheetId=\"")
          .append(i + 1)
          .append("\" r:id=\"rId")
          .append(i + 1)
          .append("\"/>");
      rels.append("<Relationship Id=\"rId")
          .append(i + 1)
          .append(
              "\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\"")
          .append(" Target=\"worksheets/sheet")
          .append(i + 1)
          .append(".xml\"/>");
      put(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", worksheet(sheets.get(i)));
    }
    int n = sheets.size() + 1;
    rels.append("<Relationship Id=\"rId")
        .append(n)
        .append(
            "\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\"")
        .append(" Target=\"styles.xml\"/></Relationships>");
    put(zip, "xl/workbook.xml", wb.append("</sheets></workbook>").toString());
    put(zip, "xl/_rels/workbook.xml.rels", rels.toString());
    put(zip, "xl/styles.xml", STYLES);
    zip.finish();
  }

  private static final String XML =
      "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

  private static final String STYLES =
      XML
          + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
          + "<fonts count=\"2\"><font><sz val=\"10\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>"
          + "<font><b/><sz val=\"10\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font></fonts>"
          + "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill>"
          + "<fill><patternFill patternType=\"gray125\"/></fill>"
          + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFEEF2F8\"/><bgColor indexed=\"64\"/>"
          + "</patternFill></fill></fills>"
          + "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>"
          + "<border><left style=\"thin\"><color rgb=\"FFD4D9E2\"/></left><right style=\"thin\"><color rgb=\"FFD4D9E2\"/>"
          + "</right><top style=\"thin\"><color rgb=\"FFD4D9E2\"/></top><bottom style=\"thin\"><color rgb=\"FFD4D9E2\"/>"
          + "</bottom><diagonal/></border></borders>"
          + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
          + "<cellXfs count=\"3\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
          + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\""
          + " applyBorder=\"1\"/>"
          + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\">"
          + "<alignment vertical=\"top\" wrapText=\"1\"/></xf></cellXfs>"
          + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
          + "</styleSheet>";

  private static String contentTypes(int sheets) {
    StringBuilder sb =
        new StringBuilder(XML)
            .append(
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
            .append(
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
            .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
            .append(
                "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-")
            .append("officedocument.spreadsheetml.sheet.main+xml\"/>")
            .append(
                "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-")
            .append("officedocument.spreadsheetml.styles+xml\"/>");
    for (int i = 1; i <= sheets; i++) {
      sb.append("<Override PartName=\"/xl/worksheets/sheet")
          .append(i)
          .append(
              ".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
    }
    return sb.append("</Types>").toString();
  }

  private static String worksheet(Sheet s) {
    StringBuilder sb =
        new StringBuilder(XML)
            .append(
                "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
            .append(
                "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" ")
            .append("activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews><cols>");
    for (int c = 0; c < s.header().size(); c++) {
      sb.append("<col min=\"")
          .append(c + 1)
          .append("\" max=\"")
          .append(c + 1)
          .append("\" width=\"")
          .append(width(s, c))
          .append("\" customWidth=\"1\"/>");
    }
    sb.append("</cols><sheetData>");
    row(sb, 1, s.header(), 1);
    for (int r = 0; r < s.rows().size(); r++) {
      row(sb, r + 2, s.rows().get(r), 2);
    }
    return sb.append("</sheetData></worksheet>").toString();
  }

  private static void row(StringBuilder sb, int r, List<String> cells, int style) {
    sb.append("<row r=\"").append(r).append("\">");
    for (int c = 0; c < cells.size(); c++) {
      sb.append("<c r=\"")
          .append(column(c))
          .append(r)
          .append("\" s=\"")
          .append(style)
          .append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
          .append(esc(xmlSafe(cells.get(c))))
          .append("</t></is></c>");
    }
    sb.append("</row>");
  }

  /** 칸 너비: 가장 긴 줄(한글은 2칸) 기준, 8~60. */
  private static int width(Sheet s, int c) {
    int w = displayWidth(s.header().get(c));
    for (List<String> r : s.rows()) {
      for (String line : r.get(c).split("\n")) {
        w = Math.max(w, displayWidth(line));
      }
    }
    return Math.max(8, Math.min(60, w + 2));
  }

  private static int displayWidth(String s) {
    int w = 0;
    for (char ch : s.toCharArray()) {
      w += ch > 0x2E80 ? 2 : 1;
    }
    return w;
  }

  static String column(int c) {
    StringBuilder sb = new StringBuilder();
    for (int n = c + 1; n > 0; n = (n - 1) / 26) {
      sb.insert(0, (char) ('A' + (n - 1) % 26));
    }
    return sb.toString();
  }

  private static String xmlSafe(String s) {
    StringBuilder sb = new StringBuilder(s.length());
    s.codePoints()
        .filter(cp -> cp == 0x9 || cp == 0xA || cp == 0xD || cp >= 0x20)
        .forEach(sb::appendCodePoint);
    return sb.toString();
  }

  private static String sheetName(String title, java.util.Set<String> used) {
    String base = title.replaceAll("[\\[\\]:*?/\\\\]", " ").strip();
    if (base.length() > 28) {
      base = base.substring(0, 28);
    }
    String name = base.isEmpty() ? "Sheet" : base;
    for (int i = 2; !used.add(name.toLowerCase(Locale.ROOT)); i++) {
      name = base + " " + i;
    }
    return name;
  }

  private static void put(ZipOutputStream zip, String name, String body) throws IOException {
    ZipEntry e = new ZipEntry(name);
    e.setTime(315_532_800_000L);
    zip.putNextEntry(e);
    zip.write(body.getBytes(StandardCharsets.UTF_8));
    zip.closeEntry();
  }
}
