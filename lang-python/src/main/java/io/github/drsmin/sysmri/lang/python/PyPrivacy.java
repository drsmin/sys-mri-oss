package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.privacy.PiiScan;
import io.github.drsmin.sysmri.core.security.SastText;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;

/**
 * 파이썬 플러그인의 개인정보 흐름 모양 표(D-120): 경로 변수(FastAPI·Flask·Django)·GET 매개변수·쿼리 문자열, 외부
 * HTTP(requests·httpx· urllib)·파일(CSV·엑셀·open 쓰기)·메일. 판정은 core {@link PiiScan}·{@code Privacy}.
 */
final class PyPrivacy {

  private static final PiiScan.Spec SPEC =
      new PiiScan.Spec(PyLinker.LANGUAGE, SastText.Style.PY)
          .url(
              "path",
              "@\\w+(?:\\.\\w+)*\\.(?:get|route|api_route)\\s*\\(\\s*[\"'][^\"']*[{<](?:\\w+:)?(\\w+)[}>]",
              null,
              0)
          .url("path", "\\b(?:re_)?path\\s*\\(\\s*[\"'][^\"']*<(?:\\w+:)?(\\w+)>", null, 0)
          .url(
              "get",
              "request\\.(?:args|GET|query_params)\\s*(?:\\.get\\s*\\(|\\[)\\s*[\"'](\\w+)",
              null,
              0)
          .url("get", "\\b(\\w+)\\s*:\\s*[\\w\\[\\]|]+\\s*=\\s*Query\\s*\\(", null, 0)
          .url("query", "[?&]([A-Za-z_]\\w*)=", null, 0)
          .external(
              "http",
              "\\b(?:requests|httpx|session|client|aiohttp)\\s*\\.\\s*(?:post|put|patch|get|request|send)\\s*\\(|\\burlopen\\s*\\(")
          .externalText(
              "file",
              "\\.to_csv\\s*\\(|\\.to_excel\\s*\\(|\\bcsv\\.(?:writer|DictWriter)\\s*\\(|\\.writerows?\\s*\\("
                  + "|\\bopen\\s*\\([^)]*,\\s*[\"'][wa]")
          .external("mail", "\\bsmtplib\\.|\\.sendmail\\s*\\(|\\bsend_mail\\s*\\(");

  private PyPrivacy() {}

  /** .py 이면 사실 노드(없으면 빈 목록). */
  static List<CodeNode> scan(SourceFile file) {
    if (!file.path().endsWith(".py")) {
      return List.of();
    }
    return PiiScan.scan(SPEC, file.path(), file.content());
  }

  /** 코드 보안 점검 노드에 이어 붙인다(점검하지 않는 파일이면 null 그대로). */
  static List<CodeNode> with(List<CodeNode> sast, SourceFile file) {
    if (sast == null) {
      return null;
    }
    List<CodeNode> out = new ArrayList<>(sast);
    out.addAll(scan(file));
    return out;
  }
}
