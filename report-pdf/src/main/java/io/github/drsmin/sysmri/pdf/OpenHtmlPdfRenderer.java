package io.github.drsmin.sysmri.pdf;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.util.XRLog;
import io.github.drsmin.sysmri.core.mri.MriHtml;
import io.github.drsmin.sysmri.core.mri.PdfRenderer;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;

/**
 * openhtmltopdf(PDFBox) 로 결과서 XHTML 을 PDF 로(D-063). 글꼴은 쓴 글자만 넣는다(subset) — 맑은 고딕·나눔고딕 전체를 넣지 않아
 * 파일이 작다. 굵게 글꼴이 없으면 보통 글꼴을 굵게 자리에도 등록해 굵은 글자가 빈칸(□)이 되지 않게 한다.
 */
public final class OpenHtmlPdfRenderer implements PdfRenderer {

  static {
    XRLog.setLoggingEnabled(false);
  }

  @Override
  public String id() {
    return "openhtmltopdf";
  }

  @Override
  public void render(String xhtml, List<Path> fonts, OutputStream out) throws IOException {
    PdfRendererBuilder b = new PdfRendererBuilder();
    b.useFastMode();
    if (!fonts.isEmpty()) {
      Path regular = fonts.get(0);
      Path bold = fonts.size() > 1 ? fonts.get(1) : regular;
      b.useFont(regular.toFile(), MriHtml.FONT_FAMILY, 400, FontStyle.NORMAL, true);
      b.useFont(bold.toFile(), MriHtml.FONT_FAMILY, 700, FontStyle.NORMAL, true);
    }
    b.useSVGDrawer(new SvgLiteDrawer(fonts));
    b.withHtmlContent(xhtml, null);
    b.toStream(out);
    try {
      b.run();
    } catch (RuntimeException e) {
      throw new IOException("PDF 를 만들지 못했다: " + e.getMessage(), e);
    }
  }
}
