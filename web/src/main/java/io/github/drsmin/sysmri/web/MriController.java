package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.mri.MriDigest;
import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.mri.MriFonts;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.mri.MriSvg;
import io.github.drsmin.sysmri.core.mri.MriTrend;
import io.github.drsmin.sysmri.core.mri.PdfRenderer;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotReports;
import io.github.drsmin.sysmri.core.text.EnglishTexts;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 시스템 분석(MRI) 결과서 내려받기(D-063): {@code /api/mri-report?format=pdf|html|xlsx|md}. 내용은 core {@code
 * SnapshotReports.mri} 하나 — CLI {@code sysmri mri-report} 와 같은 결과서다. PDF 글꼴은 {@code serve --font}
 * 또는 환경 변수·기본 위치({@link MriFonts}), 렌더러가 없으면 422 로 html 을 권한다.
 */
@RestController
@RequestMapping("/api")
class MriController {

  private final WebSystems systems;
  private final String font;

  MriController(WebSystems systems, @Value("${sysmri.font:}") String font) {
    this.systems = systems;
    this.font = font;
  }

  /** 이 요청이 고른 시스템의 스냅샷(D-091). */
  private SnapshotContext ctx() {
    return systems.current();
  }

  @GetMapping("/mri-report")
  ResponseEntity<byte[]> report(
      @RequestParam(defaultValue = "pdf") String format,
      @RequestParam(required = false) String org,
      @RequestParam(required = false) String title,
      @RequestParam(required = false) String detail,
      @RequestParam(required = false) String lang,
      @RequestHeader(value = "Accept-Language", required = false) String acceptLanguage) {
    boolean en = EnglishTexts.wantsEnglish(lang, acceptLanguage);
    Map<String, String> extra = new LinkedHashMap<>();
    if (org != null && !org.isBlank()) {
      extra.put("작성 기관", org);
    }
    extra.put("작성일", LocalDate.now().toString());
    boolean full = format.equals("xlsx") || format.equals("md");
    MriReport r =
        MriEnglish.build(
            en,
            () ->
                SnapshotReports.mri(
                    ctx(),
                    extra,
                    title,
                    full ? Integer.MAX_VALUE : MriReports.DEFAULT_LIMIT,
                    detail,
                    full));
    return switch (format) {
      case "pdf" -> file(pdf(r, en), MediaType.APPLICATION_PDF, "pdf");
      case "html" ->
          file(
              MriEnglish.html(r, false, en).getBytes(StandardCharsets.UTF_8),
              new MediaType("text", "html", StandardCharsets.UTF_8),
              "html");
      case "xlsx" ->
          file(
              xlsx(r, en),
              MediaType.parseMediaType(
                  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
              "xlsx");
      case "md" ->
          file(
              MriEnglish.render(
                      en, () -> SheetWriters.markdown(r.title(), MriEnglish.sheets(r, en)))
                  .getBytes(StandardCharsets.UTF_8),
              new MediaType("text", "markdown", StandardCharsets.UTF_8),
              "md");
      default -> throw new IllegalArgumentException("format 은 pdf·html·xlsx·md 중 하나: " + format);
    };
  }

  /**
   * 지난 분석 대비(D-074): {@code serve --prev} 로 지난 분석을 붙였을 때 결과서의 같은 비교. 없으면 {@code available=false}.
   */
  @GetMapping("/mri-diff")
  Map<String, Object> diff() {
    return SnapshotReports.mriDiffAnswer(ctx(), null, Integer.MAX_VALUE);
  }

  /** 여러 회차 추이(D-077): {@code serve --trend} 로 지난 회차 요지들을 붙였을 때. 없으면 {@code available=false}. */
  @GetMapping("/mri-trend")
  Map<String, Object> trend(
      @RequestParam(required = false) String series,
      @RequestParam(required = false) String transaction,
      @RequestParam(defaultValue = "" + SnapshotReports.TREND_TX_LIMIT) int limit) {
    return SnapshotReports.mriTrendAnswer(ctx(), series, transaction, Math.min(limit, 500));
  }

  /** 이 스냅샷의 결과서 요지(D-075): 다음 분석에서 {@code --prev} 로 준다. */
  @GetMapping(value = "/mri-digest", produces = "text/plain;charset=UTF-8")
  ResponseEntity<String> digest() {
    Map<String, String> extra = new LinkedHashMap<>();
    extra.put("작성일", LocalDate.now().toString());
    return ResponseEntity.ok()
        .header(
            "Content-Disposition",
            "attachment; filename=\"" + ctx().ref().snapshotId() + MriDigest.SUFFIX + "\"")
        .body(SnapshotReports.mriDigest(ctx(), extra));
  }

  /**
   * 결과서 그림(D-073)을 SVG 로: {@code name=modules}(모듈 의존 구조도) · {@code flows}(거래 흐름 지도) · {@code
   * trend}(주요 지표 추이, D-077 — 추이 회차가 없으면 404). 결과서와 같은 그림이다.
   */
  @GetMapping(value = "/mri-figure", produces = "image/svg+xml")
  ResponseEntity<String> figure(
      @RequestParam(defaultValue = "modules") String name,
      @RequestParam(required = false) String lang,
      @RequestHeader(value = "Accept-Language", required = false) String acceptLanguage) {
    boolean en = EnglishTexts.wantsEnglish(lang, acceptLanguage);
    if (name.equals("trend")) {
      MriTrend t = SnapshotReports.mriTrend(ctx());
      return t == null
          ? ResponseEntity.notFound().build()
          : ResponseEntity.ok()
              .contentType(MediaType.parseMediaType("image/svg+xml;charset=UTF-8"))
              .body(MriSvg.render(MriEnglish.figure(en, () -> MriReports.trendFigure(t))));
    }
    String caption =
        switch (name) {
          case "modules" -> "모듈 의존 구조도";
          case "flows" -> "거래 흐름 지도";
          default -> throw new IllegalArgumentException("name 은 modules·flows·trend 중 하나: " + name);
        };
    MriReport r = SnapshotReports.mri(ctx(), Map.of(), null, MriReports.DEFAULT_LIMIT);
    return r.chapters().stream()
        .flatMap(c -> c.blocks().stream())
        .filter(b -> b instanceof MriReport.Diagram d && d.caption().equals(caption))
        .map(b -> (MriReport.Diagram) b)
        .findFirst()
        .map(
            d ->
                ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType("image/svg+xml;charset=UTF-8"))
                    .body(MriSvg.render(MriEnglish.figure(en, d::figure))))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  private byte[] pdf(MriReport r, boolean en) {
    PdfRenderer renderer =
        PdfRenderer.find(MriController.class.getClassLoader())
            .orElseThrow(
                () ->
                    new IllegalArgumentException(
                        "PDF 렌더러(report-pdf 모듈)가 없다. format=html 로 받아 브라우저에서 인쇄한다"));
    List<Path> fonts = MriFonts.resolve(font, System.getenv());
    if (fonts.isEmpty()) {
      throw new IllegalArgumentException(MriFonts.missingMessage());
    }
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    try {
      renderer.render(MriEnglish.html(r, true, en), fonts, buf);
    } catch (IOException e) {
      throw new UncheckedIOException(e.getMessage(), e);
    }
    return buf.toByteArray();
  }

  private static byte[] xlsx(MriReport r, boolean en) {
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    try {
      SheetWriters.xlsx(MriEnglish.sheets(r, en), buf);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return buf.toByteArray();
  }

  private static ResponseEntity<byte[]> file(byte[] body, MediaType type, String ext) {
    HttpHeaders h = new HttpHeaders();
    h.setContentType(type);
    h.setContentDisposition(
        ContentDisposition.attachment()
            .filename("mri-report." + ext, StandardCharsets.UTF_8)
            .build());
    return new ResponseEntity<>(body, h, HttpStatus.OK);
  }
}
