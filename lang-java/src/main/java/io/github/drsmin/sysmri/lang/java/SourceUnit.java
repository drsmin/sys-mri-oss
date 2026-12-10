package io.github.drsmin.sysmri.lang.java;

/**
 * 파일 하나를 해석한 중간 결과(불변). Java 소스는 {@link JavaModel.ParsedFile}, 나머지(JSP·화면 XML·SQL 매퍼·Spring XML·거래
 * 표·DDL)는 {@link WebModel} 의 레코드다. link 단계에서 종류별로 나눠 잇는다(D-017).
 */
sealed interface SourceUnit
    permits JavaModel.ParsedFile,
        WebModel.JspPage,
        WebModel.ScreenPage,
        WebModel.SqlMapFile,
        WebModel.BeansFile,
        WebModel.TilesFile,
        WebModel.AppProps,
        WebModel.RouteTable,
        WebModel.TelegramLayout,
        WebModel.DdlScript,
        WebModel.Ignored {

  /** 루트 기준 경로. */
  String path();
}
