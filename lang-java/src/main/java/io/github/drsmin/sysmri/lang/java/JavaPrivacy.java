package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.privacy.PiiScan;
import io.github.drsmin.sysmri.core.security.SastText;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.List;
import java.util.Locale;

/**
 * Java 플러그인의 개인정보 흐름 모양 표(D-120): {@code .java}(GET 매개변수·경로 변수·외부 HTTP·파일·엑셀·메일), JSP·Thymeleaf(EL·
 * 스크립틀릿·th:text 출력, 숨은 입력값, 링크 쿼리 문자열). 마스킹·암호화 호출과 판정은 core {@link PiiScan}·{@code Privacy}.
 */
final class JavaPrivacy {

  /** 문자열 안 쿼리 문자열의 매개변수 이름. */
  static final String QUERY = "[?&]([A-Za-z_]\\w*)=";

  private static final PiiScan.Spec JAVA =
      new PiiScan.Spec(JavaLinker.LANGUAGE, SastText.Style.C)
          .url(
              "path",
              "@PathVariable(?:\\s*\\([^)]*\\))?\\s+(?:final\\s+)?[\\w<>.]+\\s+(\\w+)",
              null,
              0)
          .url(
              "get",
              "@RequestParam(?:\\s*\\([^)]*\\))?\\s+(?:final\\s+)?[\\w<>.]+\\s+(\\w+)",
              "@GetMapping|RequestMethod\\.GET",
              8)
          .url("query", QUERY, null, 0)
          .external(
              "http",
              "\\b(?:restTemplate|webClient|httpClient|okHttpClient|client|template)\\s*\\.\\s*(?:postFor\\w*|exchange|put|patch"
                  + "|getFor\\w*|send(?:Async)?|execute|post|newCall)\\s*\\(|\\.openConnection\\s*\\(")
          .external(
              "file",
              "new\\s+(?:FileWriter|FileOutputStream|PrintWriter|BufferedWriter|CSVWriter)\\s*\\(|\\bFiles\\.write\\w*\\s*\\("
                  + "|\\.setCellValue\\s*\\(")
          .external(
              "mail",
              "\\b(?:mailSender|javaMailSender|Transport|smsSender|smsService|kakaoService|alimtalk\\w*)\\s*\\.\\s*send\\w*\\s*\\("
                  + "|new\\s+MimeMessageHelper\\s*\\(");

  /** EL·스크립틀릿 출력(무리 1 = 식). 조건·반복·변수 속성 안 식은 출력이 아니다. */
  private static final String EL =
      "(?<!test=[\"'])(?<!items=[\"'])(?<!var=[\"'])\\$\\{\\s*([\\w.\\[\\]'\"]+)\\s*\\}";

  private static final PiiScan.Spec JSP =
      new PiiScan.Spec(JavaLinker.LANGUAGE, SastText.Style.MARKUP)
          .screen(
              "hidden",
              "type\\s*=\\s*[\"']hidden[\"'][^>]*value\\s*=\\s*[\"']\\$\\{\\s*([\\w.\\[\\]'\"]+)\\s*\\}")
          .screen("el", EL, "^\\s*<%@|<c:if\\b|<c:when\\b")
          .screen("scriptlet", "<%=\\s*([\\w.]+(?:\\(\\s*\\))?)\\s*%>")
          .url("query", QUERY, null, 0);

  private static final PiiScan.Spec TEMPLATE =
      new PiiScan.Spec(JavaLinker.LANGUAGE, SastText.Style.MARKUP)
          .screen(
              "hidden",
              "type\\s*=\\s*[\"']hidden[\"'][^>]*th:value\\s*=\\s*[\"']\\$\\{\\s*([\\w.\\[\\]]+)\\s*\\}")
          .screen("thymeleaf", "th:(?:u?text|value)\\s*=\\s*[\"'][$*]\\{\\s*([\\w.\\[\\]]+)\\s*\\}")
          .screen("thymeleaf", "\\[\\[\\$\\{\\s*([\\w.\\[\\]]+)\\s*\\}\\]\\]")
          .url("query", QUERY, null, 0);

  private JavaPrivacy() {}

  /** 개인정보 흐름 사실 노드(볼 파일이 아니거나 없으면 빈 목록). */
  static List<CodeNode> scan(SourceFile file, JavaSourceKind kind) {
    String name = file.path().substring(file.path().lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    PiiScan.Spec spec =
        switch (kind) {
          case JAVA -> JAVA;
          case JSP -> JSP;
          case STACK -> name.endsWith(".html") || name.endsWith(".htm") ? TEMPLATE : null;
          default -> null;
        };
    return spec == null ? List.of() : PiiScan.scan(spec, file.path(), file.content());
  }
}
