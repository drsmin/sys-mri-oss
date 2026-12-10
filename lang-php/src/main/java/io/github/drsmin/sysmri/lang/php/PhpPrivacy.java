package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.privacy.PiiScan;
import io.github.drsmin.sysmri.core.security.SastText;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;

/**
 * PHP 플러그인의 개인정보 흐름 모양 표(D-142): 화면 출력({@code echo}·{@code <?=}·Blade {@code {{ }}}), 라우트 경로
 * 변수·{@code $_GET}·쿼리 문자열, 바깥 HTTP(curl·Guzzle·{@code Http::})·파일(fputcsv·엑셀)·메일. 판정은 core {@link
 * PiiScan}·{@code Privacy}.
 */
final class PhpPrivacy {

  private static final PiiScan.Spec SPEC =
      new PiiScan.Spec(PhpLinker.LANGUAGE, SastText.Style.PHP)
          .screen("echo", "\\b(?:echo|print)\\s+\\$([\\w>\\-\\['\"\\]]+)")
          .screen("echo", "<\\?=\\s*\\$([\\w>\\-\\['\"\\]]+)")
          .screen("blade", "\\{\\{\\s*\\$([\\w>\\-\\['\"\\]]+)\\s*}}")
          .url("get", "\\$_(?:GET|REQUEST)\\s*\\[\\s*[\"'](\\w+)", null, 0)
          .url("get", "->query\\s*\\(\\s*[\"'](\\w+)", null, 0)
          .url("path", "[\"'](?:/[\\w.-]*)*/\\{(\\w+)\\??}", null, 0)
          .url("query", "[?&]([A-Za-z_]\\w*)=", null, 0)
          .external(
              "http",
              "\\bcurl_(?:init|setopt)\\s*\\(|\\bHttp::(?:post|put|patch|get|send)\\s*\\(|->(?:post|put|patch|request|send)Async?\\s*\\(")
          .external(
              "file",
              "\\bfputcsv\\s*\\(|\\bExcel::(?:store|download)\\s*\\(|\\bfile_put_contents\\s*\\(|->save\\s*\\(\\s*['\"][^'\"]*\\.(?:csv|xlsx?)")
          .external(
              "mail",
              "\\bmail\\s*\\(|\\bMail::(?:to|send|raw)\\s*\\(|->(?:send|addAddress)\\s*\\(");

  private PhpPrivacy() {}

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
