package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.privacy.PiiScan;
import io.github.drsmin.sysmri.core.security.SastText;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;

/**
 * JS·TS 플러그인의 개인정보 흐름 모양 표(D-120): JSX·Vue 출력, Express·Nest 경로 변수·req.query, 쿼리 문자열, 바깥
 * 주소(https://)로 보내는 fetch·axios, 브라우저 저장소(localStorage·sessionStorage·cookie), 파일(fs·엑셀·CSV)·메일.
 * 판정은 core {@link PiiScan}·{@code Privacy}.
 */
final class JsPrivacy {

  private static final PiiScan.Spec SPEC =
      new PiiScan.Spec(JsLinker.LANGUAGE, SastText.Style.C)
          .screen("jsx", ">\\s*\\{\\s*([\\w.?]+)\\s*\\}")
          .screen("jsx", "\\{\\s*([\\w.?]+)\\s*\\}\\s*</")
          .screen("vue", "\\{\\{\\s*([\\w.?]+)\\s*\\}\\}")
          .screen("input", "\\b(?:value|defaultValue)\\s*=\\s*\\{\\s*([\\w.?]+)\\s*\\}")
          .url("get", "\\breq\\.query\\s*(?:\\.\\s*(\\w+)|\\[\\s*[\"'](\\w+))", null, 0)
          .url("path", "[\"'`](?:/[\\w-]*)*/:(\\w+)", null, 0)
          .url("query", "[?&]([A-Za-z_]\\w*)=", null, 0)
          .externalText(
              "http",
              "\\b(?:fetch|axios(?:\\.\\w+)?|got(?:\\.\\w+)?|superagent\\.\\w+|request)\\s*\\(\\s*[`\"']https?://")
          .external(
              "storage",
              "\\b(?:localStorage|sessionStorage)\\s*\\.\\s*setItem\\s*\\(|\\bdocument\\.cookie\\s*=|\\bCookies\\.set\\s*\\(")
          .external(
              "file",
              "\\bfs\\.(?:writeFile|appendFile)\\w*\\s*\\(|\\bcreateWriteStream\\s*\\(|\\bXLSX\\.(?:writeFile|utils\\.json_to_sheet)\\s*\\("
                  + "|\\.writeRecords\\s*\\(")
          .external(
              "mail",
              "\\b(?:transporter|mailer|transport)\\s*\\.\\s*sendMail\\s*\\(|\\bsendMail\\s*\\(");

  private JsPrivacy() {}

  /** 코드 보안 점검 노드에 이어 붙인다(점검하지 않는 파일이면 null 그대로). */
  static List<CodeNode> with(List<CodeNode> sast, SourceFile file) {
    if (sast == null) {
      return null;
    }
    List<CodeNode> out = new ArrayList<>(sast);
    out.addAll(PiiScan.scan(SPEC, file.path(), file.content()));
    return out;
  }
}
