package io.github.drsmin.sysmri.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.mri.MriFigure;
import io.github.drsmin.sysmri.core.mri.MriHtml;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.report.Sheet;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** 결과서 XHTML → PDF(D-063): 표지·목차·장마다 쪽, 책갈피, 표 글자가 PDF 에 남는다. */
class OpenHtmlPdfRendererTest {

  @Test
  void 표지_목차_장마다_새_쪽에_책갈피까지() throws IOException {
    MriReport r =
        new MriReport(
            "MRI Report",
            Map.of("System", "VBANK"),
            List.of(new MriReport.Metric("Score", "39", "mid", "mid")),
            List.of(),
            List.of(
                new MriReport.Chapter(
                    "Overview",
                    List.of(
                        new MriReport.Heading("Scope"),
                        new MriReport.Text("Static analysis & graph <only>."))),
                new MriReport.Chapter(
                    "Data",
                    List.of(
                        new MriReport.Table(
                            new Sheet(
                                "CRUD",
                                "",
                                List.of("ID", "TB_ACCOUNT"),
                                List.of(List.of("AC0101", "R"), List.of("TR0201", "RU"))),
                            2,
                            -1),
                        new MriReport.Bars(
                            "bars", List.of(new MriReport.Bar("P01", 3, 7, "3", "base")))))));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new OpenHtmlPdfRenderer().render(MriHtml.render(r, true), List.of(), out);
    try (PDDocument doc = Loader.loadPDF(out.toByteArray())) {
      // 표지 1 + 목차 1 + 장 2
      assertThat(doc.getNumberOfPages()).isEqualTo(4);
      assertThat(doc.getDocumentCatalog().getDocumentOutline()).isNotNull();
      String text = new PDFTextStripper().getText(doc);
      assertThat(text)
          .contains("TB_ACCOUNT")
          .contains("TR0201")
          .contains("Static analysis & graph");
      assertThat(doc.getDocumentInformation().getTitle()).isEqualTo("MRI Report");
    }
    assertThat(new OpenHtmlPdfRenderer().id()).isEqualTo("openhtmltopdf");
  }

  @Test
  void 그림_SVG_는_외부_라이브러리_없이_벡터로_그린다() throws IOException {
    // 빨간 상자 하나(오른쪽 아래)와 선: 쪽을 그림으로 굽어 그 자리 색을 본다
    MriFigure fig =
        new MriFigure(
            400,
            200,
            List.of(),
            List.of(
                new MriFigure.Link(
                    List.of(new MriFigure.Pt(10, 10), new MriFigure.Pt(150, 10)),
                    "",
                    new MriFigure.Pt(0, 0),
                    1,
                    false)),
            List.of(new MriFigure.Box(200, 100, 190, 90, "A", "", "high")));
    MriReport r =
        new MriReport(
            "T",
            Map.of(),
            List.of(),
            List.of(),
            List.of(
                new MriReport.Chapter(
                    "C",
                    List.of(
                        new MriReport.Diagram(
                            "fig", "", fig, new Sheet("d", "", List.of("a"), List.of()))))));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new OpenHtmlPdfRenderer().render(MriHtml.render(r, true), List.of(), out);
    try (PDDocument doc = Loader.loadPDF(out.toByteArray())) {
      assertThat(doc.getNumberOfPages()).isEqualTo(3);
      BufferedImage page = new PDFRenderer(doc).renderImageWithDPI(2, 72);
      int reds = 0;
      for (int y = 0; y < page.getHeight(); y++) {
        for (int x = 0; x < page.getWidth(); x++) {
          Color c = new Color(page.getRGB(x, y));
          if (c.getRed() > 240 && c.getGreen() < 235 && c.getGreen() > 215 && c.getBlue() < 230) {
            reds++;
          }
        }
      }
      // 상자 채움(#fde2e1)이 쪽 위에 넓게 칠해졌다(190×90 px ≈ 143×68 pt)
      assertThat(reds).isGreaterThan(5000);
    }
  }
}
