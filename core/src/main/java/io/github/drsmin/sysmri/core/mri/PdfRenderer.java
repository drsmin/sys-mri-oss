package io.github.drsmin.sysmri.core.mri;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;

/**
 * 인쇄용 XHTML → PDF(D-063). core 는 PDF 를 모른다 — 구현은 어댑터 모듈({@code report-pdf})이 {@link ServiceLoader}
 * 로 내놓는다. 폐쇄망 배포에서 그 모듈을 빼면 결과서는 HTML(브라우저 인쇄)·xlsx·md 로만 나온다.
 */
public interface PdfRenderer {

  /** 구현 이름(로그·오류 메시지용). */
  String id();

  /**
   * @param xhtml {@link MriHtml#render(MriReport, boolean)} 결과(pdf = true)
   * @param fonts 한글 글꼴 TTF(첫째 = 보통, 둘째가 있으면 굵게). {@link MriHtml#FONT_FAMILY} 로 등록한다
   */
  void render(String xhtml, List<Path> fonts, OutputStream out) throws IOException;

  /** 클래스패스에서 첫 구현. */
  static Optional<PdfRenderer> find(ClassLoader loader) {
    return ServiceLoader.load(PdfRenderer.class, loader).findFirst();
  }
}
