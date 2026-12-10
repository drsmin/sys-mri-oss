package io.github.drsmin.sysmri.core.mri;

/**
 * 결과서 인쇄 스타일(D-063). PDF 렌더러(CSS 2.1 + 쪽 매체)와 브라우저 인쇄가 함께 읽는다 — flex·grid 는 쓰지 않고 표·블록만. {@code
 * $HEADER}·{@code $SYSTEM}·{@code $FONT} 는 {@link MriHtml} 이 채운다.
 */
final class MriCss {

  private MriCss() {}

  static final String PAGE =
      "@page{size:A4;margin:22mm 16mm 18mm 16mm;"
          + "@top-left{content:'$HEADER';font-family:'$FONT',sans-serif;font-size:8pt;color:#6b7584;}"
          + "@top-right{content:'$SYSTEM';font-family:'$FONT',sans-serif;font-size:8pt;color:#6b7584;}"
          + "@bottom-center{content:counter(page) ' / ' counter(pages);font-family:'$FONT',sans-serif;"
          + "font-size:8pt;color:#6b7584;}}"
          + "@page cover{margin:0;@top-left{content:none;}@top-right{content:none;}"
          + "@bottom-center{content:none;}}";

  static final String BODY =
      "html,body{margin:0;padding:0;background:#fff;}"
          + "body{font-family:'$FONT','Malgun Gothic','맑은 고딕','Apple SD Gothic Neo','Noto Sans KR',sans-serif;"
          + "font-size:9.5pt;line-height:1.55;color:#1d2430;}"
          + "p{margin:0 0 6pt 0;}"
          // 표지
          + ".cover{page:cover;height:297mm;position:relative;page-break-after:always;}"
          + ".cover-band{position:absolute;left:0;top:0;width:210mm;height:92mm;background:#1f3a6b;}"
          + ".cover-kicker{position:absolute;left:22mm;top:38mm;width:170mm;white-space:nowrap;color:#b9c8e6;font-size:10pt;letter-spacing:1pt;}"
          + ".cover-title{position:absolute;left:22mm;top:50mm;margin:0;color:#fff;font-size:28pt;"
          + "font-weight:bold;}"
          + ".cover-system{position:absolute;left:22mm;top:108mm;margin:0;font-size:18pt;font-weight:bold;"
          + "color:#1f3a6b;}"
          + ".cover-meta{position:absolute;left:22mm;top:126mm;width:166mm;border-collapse:collapse;"
          + "font-size:10pt;}"
          + ".cover-meta th{width:38mm;text-align:left;color:#5b6576;font-weight:normal;padding:5pt 0;"
          + "border-bottom:0.5pt solid #d4d9e2;vertical-align:top;}"
          + ".cover-meta td{padding:5pt 0;border-bottom:0.5pt solid #d4d9e2;word-wrap:break-word;}"
          + ".cover-foot{position:absolute;left:22mm;bottom:22mm;width:166mm;color:#8a93a3;font-size:8pt;}"
          // 목차
          + ".toc{page-break-after:always;}"
          + ".toc-title{font-size:18pt;color:#1f3a6b;margin:0 0 14pt 0;border-bottom:1.5pt solid #1f3a6b;"
          + "padding-bottom:6pt;}"
          + ".toc-list{width:100%;border-collapse:collapse;font-size:11pt;}"
          + ".toc-list td{padding:6pt 0;border-bottom:0.5pt dotted #b8c0cc;}"
          + ".toc-no{width:10mm;color:#3b6fd8;font-weight:bold;}"
          + ".toc-page{width:16mm;text-align:right;color:#5b6576;}"
          + ".toc a{color:#1d2430;text-decoration:none;}"
          + "a.pn::after{content:target-counter(attr(href),page);}"
          // 장·절
          + ".chapter{page-break-before:always;}"
          + ".toc+.chapter{page-break-before:auto;}"
          + ".ch-title{font-size:16pt;color:#1f3a6b;margin:0 0 10pt 0;padding-bottom:5pt;"
          + "border-bottom:1.5pt solid #1f3a6b;}"
          + ".ch-no{display:inline-block;min-width:9mm;color:#3b6fd8;}"
          + "h2{font-size:11.5pt;color:#1f3a6b;margin:14pt 0 6pt 0;padding-left:6pt;"
          + "border-left:3pt solid #3b6fd8;page-break-after:avoid;}"
          + ".caption{font-weight:bold;font-size:9pt;color:#3a4352;margin:10pt 0 3pt 0;page-break-after:avoid;}"
          + ".note{font-size:8pt;color:#6b7584;margin:0 0 3pt 0;page-break-after:avoid;}"
          + ".empty{color:#8a93a3;font-size:9pt;}"
          // 표
          + "table.grid{width:100%;border-collapse:collapse;font-size:8pt;-fs-table-paginate:paginate;"
          + "margin-bottom:8pt;}"
          + "table.grid th{background:#eef2f8;color:#1f3a6b;font-weight:bold;text-align:left;"
          + "border:0.5pt solid #c9d1de;padding:3pt 4pt;}"
          + "table.grid td{border:0.5pt solid #d4d9e2;padding:3pt 4pt;vertical-align:top;"
          + "word-wrap:break-word;word-break:break-all;}"
          + "table.grid tr{page-break-inside:avoid;}"
          + "table.grid .nw{white-space:nowrap;word-break:normal;}"
          + "td.tone{font-weight:bold;text-align:center;}"
          + "td.high{background:#fde2e1;color:#a1231b;}"
          + "td.mid{background:#fff1d6;color:#8a5a00;}"
          + "td.low{background:#e4f2e4;color:#2f6b2f;}"
          // 지표 카드
          + "table.cards{width:100%;border-collapse:separate;border-spacing:4pt;margin:0 -4pt 6pt -4pt;}"
          + "td.card{border:0.5pt solid #d4d9e2;border-top:3pt solid #8a93a3;padding:6pt 8pt;"
          + "vertical-align:top;background:#fafbfd;}"
          + "td.card.high{border-top-color:#c0392b;}"
          + "td.card.mid{border-top-color:#d68910;}"
          + "td.card.low{border-top-color:#2e8b57;}"
          + "td.card.base{border-top-color:#3b6fd8;}"
          + ".card-label{font-size:8pt;color:#5b6576;}"
          + ".card-value{font-size:17pt;font-weight:bold;color:#1d2430;line-height:1.3;}"
          + ".card-note{font-size:7.5pt;color:#8a93a3;}"
          // 막대
          + "table.bars{width:100%;border-collapse:collapse;font-size:8.5pt;margin-bottom:6pt;}"
          + "table.bars td{padding:2.5pt 4pt;vertical-align:middle;}"
          + "td.bar-label{width:42%;}"
          + "td.bar-note{width:22%;color:#5b6576;}"
          + ".track{height:9pt;background:#edf0f5;}"
          + ".fill{height:9pt;}"
          + ".fill.base{background:#3b6fd8;}"
          + ".fill.high{background:#d9534f;}"
          + ".fill.mid{background:#f0ad4e;}"
          + ".fill.low{background:#5cb85c;}"
          // 흐름
          + ".flow{border:0.5pt solid #d4d9e2;padding:5pt 7pt;margin-bottom:6pt;page-break-inside:avoid;}"
          + ".flow-title{font-weight:bold;margin:0 0 4pt 0;color:#1f3a6b;}"
          + ".flow-sub{font-weight:normal;color:#6b7584;font-size:8pt;}"
          + ".steps{line-height:2.6;}"
          + ".step{display:inline-block;border:0.5pt solid #9fb3d9;background:#f2f6fc;padding:1pt 4pt;"
          + "line-height:1.25;vertical-align:middle;}"
          + ".step-stage{display:block;font-size:6.5pt;color:#3b6fd8;}"
          + ".step-name{display:block;font-size:7.5pt;}"
          + ".arrow{color:#8a93a3;padding:0 2pt;vertical-align:middle;}"
          // 그림(D-073)
          + ".figure{page-break-inside:avoid;margin:4pt 0 10pt 0;}"
          + ".fig-body{border:0.5pt solid #d4d9e2;padding:4pt;background:#fff;}"
          + ".fig-body svg{display:block;margin:0 auto;}"
          + ".fig-note{margin-top:3pt;}"
          // 화면(인쇄 전 미리보기)
          + "@media screen{body{background:#e9ecf1;}"
          + ".cover,.toc,.chapter{width:178mm;margin:12px auto;background:#fff;padding:16mm;"
          + "box-shadow:0 1px 4px rgba(0,0,0,.15);}"
          + ".cover{width:210mm;padding:0;}}"
          + "@media print{body{background:#fff;}}";
}
