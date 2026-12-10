package io.github.drsmin.sysmri.lang.js;

import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.INPUT;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.NONLITERAL;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.SECRET;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.SHAPE;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.SQL;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.WORD;
import static io.github.drsmin.sysmri.core.tuning.Certainty.INFERRED;
import static io.github.drsmin.sysmri.core.tuning.Certainty.STATEMENT;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.security.SastScan;
import io.github.drsmin.sysmri.core.security.SastSpec;
import io.github.drsmin.sysmri.core.security.SastText;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.List;

/**
 * JS·TS 플러그인의 코드 보안 점검 규칙 표(D-119). 서버(Express·Koa·Nest 요청 값)와 브라우저(DOM·location) 입력을 함께 본다. 엔진·판정은
 * core. package.json 밖 JS(예: JSP 웹앱의 jQuery 화면 스크립트)도 점검한다 — 그래프에는 안 넣지만 보안 소견은 낸다.
 */
final class JsSast {

  private static final String SECRET_NAME =
      "(?:password|passwd|pwd|passphrase|secret|api_?key|apikey|access_?key|secret_?key|private_?key"
          + "|auth_?token|access_?token|client_?secret|credential)";

  private static final String SECURITY_WORDS =
      "(?i)(token|otp|passw|pwd|salt|nonce|secret|session_?id|auth_?code|verif|temp_?pw|tmp_?pw|pin_?code"
          + "|captcha|인증|비밀|난수)";

  private static final String SENSITIVE =
      "(?i)(?<![\\w$])[\\w$]*(passw|pwd|jumin|rrn|ssn|resident_?no|card_?no|card_?num|acct_?no|acnt_?no"
          + "|account_?no|cvc|cvv|pin_?no|secret|access_?token|refresh_?token|credential|주민|계좌|카드번호|비밀)[\\w$]*";

  static final SastSpec SPEC =
      new SastSpec.Builder(JsLinker.LANGUAGE, SastText.Style.C)
          .source(
              "\\b(?:req|request|ctx\\.request|ctx)\\s*\\.\\s*(?:query|body|params|headers|cookies|files|originalUrl)\\b"
                  + "|\\bsearchParams\\s*\\.\\s*get\\s*\\(|\\blocation\\s*\\.\\s*(?:search|hash)\\b"
                  + "|\\bdocument\\s*\\.\\s*(?:cookie|referrer|URL)\\b|\\bwindow\\s*\\.\\s*name\\b"
                  + "|\\buseSearchParams\\s*\\(")
          .destructure("(?:const|let|var)\\s*\\{([^}]*)}\\s*=\\s*(\\S)")
          .assign("(?<![\\w.$])([A-Za-z_$][\\w$]*)\\s*\\+?=(?![=>])\\s*(\\S)")
          .interp("`[^`]*\\$\\{")
          .keyFormats()
          .code(
              SastRule.SQL_INJECTION,
              "dynamic",
              "\\.\\s*(?:query|execute|raw|whereRaw|orderByRaw|havingRaw|joinRaw|unsafe)\\s*\\(",
              SQL,
              STATEMENT)
          .code(
              SastRule.SQL_INJECTION,
              "dynamic",
              "\\$(?:queryRawUnsafe|executeRawUnsafe)\\s*\\(",
              NONLITERAL,
              INFERRED)
          .add(
              SastSpec.sink(
                      SastRule.CMD_INJECTION,
                      "dynamic",
                      "(?<![\\w$.])(?:exec|execSync)\\s*\\(|\\b(?:child_process|childProcess|cp|shell)\\s*\\.\\s*(?:exec|execSync)\\s*\\(",
                      false,
                      NONLITERAL,
                      INFERRED)
                  .fileNeed("child_process|shelljs"))
          .add(
              SastSpec.sink(
                      SastRule.CMD_INJECTION,
                      "dynamic",
                      "(?<![\\w$.])(?:spawn|spawnSync)\\s*\\(|\\.\\s*(?:spawn|spawnSync)\\s*\\(",
                      false,
                      NONLITERAL,
                      INFERRED)
                  .fileNeed("child_process")
                  .need("shell\\s*:\\s*true", SastSpec.Scope.WINDOW))
          .code(
              SastRule.CODE_INJECTION,
              "dynamic",
              "(?<![\\w$.])eval\\s*\\(|\\bnew\\s+Function\\s*\\(|\\bvm\\s*\\.\\s*(?:runInNewContext|runInThisContext"
                  + "|runInContext|compileFunction)\\s*\\(",
              NONLITERAL,
              INFERRED)
          .code(
              SastRule.PATH_TRAVERSAL,
              null,
              "\\bfs\\s*\\.\\s*(?:readFile|readFileSync|createReadStream|writeFile|writeFileSync|createWriteStream|unlink"
                  + "|unlinkSync|readdir|readdirSync|appendFile|rm|rmSync)\\s*\\(|\\bres\\s*\\.\\s*(?:sendFile|download)\\s*\\("
                  + "|\\bpath\\s*\\.\\s*(?:join|resolve)\\s*\\(",
              INPUT,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.XSS,
                      "dom",
                      "\\bdangerouslySetInnerHTML\\s*=|\\.\\s*(?:innerHTML|outerHTML)\\s*\\+?=(?!=)"
                          + "|\\.\\s*insertAdjacentHTML\\s*\\(|\\bdocument\\s*\\.\\s*write(?:ln)?\\s*\\(|\\bv-html\\s*="
                          + "|\\.\\s*html\\s*\\(\\s*[A-Za-z_$`]",
                      false,
                      NONLITERAL,
                      STATEMENT)
                  .unless("(?i)DOMPurify|sanitiz|xss\\(|escapeHtml|purify"))
          .add(
              SastSpec.sink(
                      SastRule.XSS,
                      null,
                      "\\bres\\s*\\.\\s*(?:send|write|end)\\s*\\(",
                      false,
                      INPUT,
                      STATEMENT)
                  .unless("(?i)escape|sanitiz|DOMPurify"))
          .code(
              SastRule.OPEN_REDIRECT,
              null,
              "\\b(?:res|ctx)\\s*\\.\\s*redirect\\s*\\(|\\blocation\\s*(?:\\.\\s*href)?\\s*=(?!=)"
                  + "|\\blocation\\s*\\.\\s*(?:assign|replace)\\s*\\(|(?<![\\w$.])redirect\\s*\\(",
              INPUT,
              STATEMENT)
          .code(
              SastRule.SSRF,
              null,
              "(?<![\\w$.])fetch\\s*\\(|\\baxios(?:\\s*\\.\\s*(?:get|post|put|delete|patch|request))?\\s*\\("
                  + "|\\bhttps?\\s*\\.\\s*(?:get|request)\\s*\\(|\\bgot\\s*(?:\\.\\s*\\w+)?\\s*\\(",
              INPUT,
              STATEMENT)
          .text(
              SastRule.SECRET,
              "name",
              "(?i)(?<![\\w$.])[\"']?([A-Za-z_$][\\w$]*"
                  + SECRET_NAME
                  + "[\\w$]*|"
                  + SECRET_NAME
                  + "[\\w$]*)[\"']?\\s*[:=]\\s*(\"[^\"\\n]*\"|'[^'\\n]*')",
              SECRET,
              INFERRED)
          .text(
              SastRule.CRYPTO_WEAK,
              "hash",
              "createHash\\s*\\(\\s*[\"'](?i:md5|sha1|md4)[\"']|\\bCryptoJS\\s*\\.\\s*(?:MD5|SHA1)\\s*\\(",
              SHAPE,
              STATEMENT)
          .text(
              SastRule.CRYPTO_WEAK,
              "cipher",
              "createCipheriv\\s*\\(\\s*[\"'](?i:des[^\"']*|rc4|bf[^\"']*|blowfish|[^\"']*-ecb)[\"']|\\bcreateCipher\\s*\\("
                  + "|CryptoJS\\s*\\.\\s*(?:DES|TripleDES|RC4|Rabbit)\\b|CryptoJS\\s*\\.\\s*mode\\s*\\.\\s*ECB",
              SHAPE,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.RANDOM_WEAK,
                      null,
                      "\\bMath\\s*\\.\\s*random\\s*\\(",
                      false,
                      WORD,
                      INFERRED)
                  .need(SECURITY_WORDS, SastSpec.Scope.LINE))
          .add(
              SastSpec.sink(
                      SastRule.DESERIALIZE,
                      null,
                      "(?<![\\w$.])unserialize\\s*\\(|\\.\\s*unserialize\\s*\\(",
                      false,
                      SHAPE,
                      STATEMENT)
                  .fileNeed("node-serialize|funcster|cryo"))
          .code(
              SastRule.TLS_INSECURE,
              null,
              "rejectUnauthorized\\s*:\\s*false|strictSSL\\s*:\\s*false",
              SHAPE,
              STATEMENT)
          .text(
              SastRule.TLS_INSECURE,
              null,
              "NODE_TLS_REJECT_UNAUTHORIZED[\"']?\\]?\\s*=\\s*[\"']?0",
              SHAPE,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.LOG_SENSITIVE,
                      null,
                      "\\bconsole\\s*\\.\\s*(?:log|info|warn|error|debug|trace)\\s*\\("
                          + "|\\b(?:logger|log)\\s*\\.\\s*(?:info|warn|error|debug|trace|fatal)\\s*\\(",
                      false,
                      WORD,
                      INFERRED)
                  .need(SENSITIVE, SastSpec.Scope.WINDOW))
          .add(
              SastSpec.sink(
                      SastRule.CORS_ANY,
                      null,
                      "\\bcors\\s*\\(\\s*\\)|\\borigin\\s*:\\s*(?:[\"']\\*[\"']|true)\\b"
                          + "|[\"']Access-Control-Allow-Origin[\"']\\s*,\\s*[\"']\\*[\"']",
                      true,
                      SHAPE,
                      STATEMENT)
                  .fileNeed("cors|Access-Control"))
          .build();

  private JsSast() {}

  /** 점검할 소스면 노드(소견 없으면 빈 목록), 아니면 null. */
  static List<CodeNode> scan(SourceFile file) {
    if (SastScan.skipped(file.path())) {
      return null;
    }
    return SastScan.nodes(JsLinker.LANGUAGE, file.path(), SastScan.scan(SPEC, file.content()));
  }
}
