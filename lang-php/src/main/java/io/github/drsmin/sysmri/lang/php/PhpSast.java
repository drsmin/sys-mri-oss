package io.github.drsmin.sysmri.lang.php;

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
 * PHP 플러그인의 코드 보안 점검 규칙 표(D-142). 슈퍼전역({@code $_GET}·{@code $_POST}…)과 Laravel·Symfony 요청 값을 입력으로
 * 보고, 이어 붙이기({@code .})·큰따옴표 보간으로 만든 SQL·명령·경로를 찾는다. 엔진·판정은 core.
 */
final class PhpSast {

  private static final String SECRET_NAME =
      "(?:password|passwd|pwd|passphrase|secret|api_?key|apikey|access_?key|secret_?key|private_?key"
          + "|auth_?token|access_?token|client_?secret|credential)";

  private static final String SECURITY_WORDS =
      "(?i)(token|otp|passw|pwd|salt|nonce|secret|session_?id|auth_?code|verif|temp_?pw|tmp_?pw|pin_?code"
          + "|captcha|인증|비밀|난수)";

  private static final String SENSITIVE =
      "(?i)(?<![\\w])\\w*(passw|pwd|jumin|rrn|ssn|resident_?no|card_?no|card_?num|acct_?no|acnt_?no"
          + "|account_?no|cvc|cvv|pin_?no|secret|access_?token|refresh_?token|credential|주민|계좌|카드번호|비밀)\\w*";

  static final SastSpec SPEC =
      new SastSpec.Builder(PhpLinker.LANGUAGE, SastText.Style.PHP)
          .source(
              "\\$_(?:GET|POST|REQUEST|COOKIE|FILES|SERVER\\s*\\[\\s*['\"](?:QUERY_STRING|REQUEST_URI|HTTP_\\w+|PHP_SELF)['\"])"
                  + "|\\$request\\s*->\\s*(?:input|get|query|post|all|cookie|header|json|route|string|integer|only)\\s*\\("
                  + "|\\$request\\s*->\\s*(?:query|request|cookies|headers|files|attributes)\\s*->\\s*(?:get|all)\\s*\\("
                  + "|\\brequest\\s*\\(\\s*\\)\\s*->|\\brequest\\s*\\(\\s*['\"]|\\bInput::(?:get|all)\\s*\\("
                  + "|\\bfilter_input\\s*\\(\\s*INPUT_(?:GET|POST|COOKIE)")
          .assign("(?<![\\w$>:])(\\$[A-Za-z_]\\w*)\\s*\\.?=(?![=>])\\s*(\\S)")
          .format("[\"']\\s*\\.(?!=)\\s*[$\\w(]|[$\\w)\\]]\\s*\\.(?!=)\\s*[\"']|\\bsprintf\\s*\\(")
          .interp("\"[^\"\\n]*(?<!\\\\)(?:\\$[A-Za-z_{]|\\{\\$)")
          .keyFormats()
          .code(
              SastRule.SQL_INJECTION,
              "dynamic",
              "->\\s*(?:query|exec|prepare|select|statement|unprepared|get_results|get_row|get_var|get_col"
                  + "|executeQuery|executeStatement|fetchAll\\w*|fetchOne|fetchAssociative|whereRaw|orderByRaw"
                  + "|havingRaw|selectRaw|createNativeQuery)\\s*\\(|\\bDB::(?:select|insert|update|delete|statement"
                  + "|unprepared|raw)\\s*\\(|\\b(?:mysqli?_query|mysqli_prepare|pg_query|sqlsrv_query|oci_parse)\\s*\\(",
              SQL,
              STATEMENT)
          .code(
              SastRule.CMD_INJECTION,
              "dynamic",
              "(?<![\\w>$:])(?:exec|shell_exec|system|passthru|popen|proc_open|pcntl_exec)\\s*\\(|`[^`]*\\$",
              NONLITERAL,
              INFERRED)
          .code(
              SastRule.CODE_INJECTION,
              "dynamic",
              "(?<![\\w>$:])(?:eval|assert|create_function)\\s*\\(",
              NONLITERAL,
              INFERRED)
          .code(
              SastRule.PATH_TRAVERSAL,
              null,
              "(?<![\\w>$:])(?:include|include_once|require|require_once)\\b|(?<![\\w>$:])(?:file_get_contents|fopen|readfile"
                  + "|file|unlink|file_put_contents|copy|rename|move_uploaded_file|opendir|scandir)\\s*\\("
                  + "|->\\s*download\\s*\\(|\\bStorage::(?:get|download|delete|put)\\s*\\(",
              INPUT,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.XSS,
                      null,
                      "\\b(?:echo|print)\\b|<\\?=|\\{!!",
                      true,
                      INPUT,
                      STATEMENT)
                  .unless(
                      "(?i)htmlspecialchars|htmlentities|strip_tags|e\\(|escape|purif|intval|\\(int\\)|json_encode"))
          .code(
              SastRule.OPEN_REDIRECT,
              null,
              "\\bheader\\s*\\(\\s*['\"]Location\\s*:|\\bredirect\\s*\\(|->\\s*(?:redirect|away|redirectTo)\\s*\\(|\\bnew\\s+RedirectResponse\\s*\\(",
              INPUT,
              STATEMENT)
          .code(
              SastRule.SSRF,
              null,
              "\\bcurl_init\\s*\\(|\\bCURLOPT_URL\\b|\\bfile_get_contents\\s*\\(\\s*\\$|\\bHttp::(?:get|post|put|send)\\s*\\("
                  + "|->\\s*request\\s*\\(\\s*['\"](?:GET|POST)['\"]\\s*,",
              INPUT,
              STATEMENT)
          .text(
              SastRule.SECRET,
              "name",
              "(?i)(?<![\\w>])[\"'$]?([A-Za-z_][\\w]*"
                  + SECRET_NAME
                  + "[\\w]*|"
                  + SECRET_NAME
                  + "[\\w]*)[\"']?\\s*(?:=>|=)\\s*(\"[^\"\\n]*\"|'[^'\\n]*')",
              SECRET,
              INFERRED)
          .text(
              SastRule.CRYPTO_WEAK,
              "hash",
              "(?<![\\w>$:])(?:md5|sha1|crc32)\\s*\\(|\\bhash\\s*\\(\\s*['\"](?i:md5|sha1|md4)['\"]",
              SHAPE,
              STATEMENT)
          .text(
              SastRule.CRYPTO_WEAK,
              "cipher",
              "\\bmcrypt_\\w+\\s*\\(|openssl_encrypt\\s*\\([^)]*['\"](?i:des[^'\"]*|rc4|bf[^'\"]*|[^'\"]*-ecb)['\"]",
              SHAPE,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.RANDOM_WEAK,
                      null,
                      "(?<![\\w>$:])(?:rand|mt_rand|uniqid|lcg_value|str_shuffle)\\s*\\(",
                      false,
                      WORD,
                      INFERRED)
                  .need(SECURITY_WORDS, SastSpec.Scope.LINE))
          .code(SastRule.DESERIALIZE, null, "(?<![\\w>$:])unserialize\\s*\\(", INPUT, STATEMENT)
          .code(
              SastRule.TLS_INSECURE,
              null,
              "CURLOPT_SSL_VERIFYPEER\\s*,\\s*(?:false|0)\\b|CURLOPT_SSL_VERIFYHOST\\s*,\\s*(?:false|0)\\b|['\"]verify['\"]\\s*=>\\s*false",
              SHAPE,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.LOG_SENSITIVE,
                      null,
                      "\\b(?:Log|logger)\\s*(?:::|->)\\s*(?:info|warning|error|debug|notice|critical)\\s*\\(|\\berror_log\\s*\\("
                          + "|->\\s*(?:info|warning|error|debug)\\s*\\(",
                      false,
                      WORD,
                      INFERRED)
                  .need(SENSITIVE, SastSpec.Scope.WINDOW))
          .add(
              SastSpec.sink(
                  SastRule.CORS_ANY,
                  null,
                  "Access-Control-Allow-Origin\\s*:\\s*\\*|['\"]allowed_origins['\"]\\s*=>\\s*\\[\\s*['\"]\\*['\"]",
                  true,
                  SHAPE,
                  STATEMENT))
          .build();

  /** Laravel·Symfony 번역 파일 폴더. */
  private static final java.util.regex.Pattern TRANSLATIONS =
      java.util.regex.Pattern.compile("/(?:lang|locale|locales|translations|i18n)/[\\w-]+/");

  private PhpSast() {}

  /** 점검할 소스면 노드(소견 없으면 빈 목록), 아니면 null. */
  static List<CodeNode> scan(SourceFile file) {
    if (SastScan.skipped(file.path())) {
      return null;
    }
    if (TRANSLATIONS.matcher("/" + file.path()).find()) {
      return List.of(); // 번역 문자열 배열('password' => '비밀번호')은 비밀값이 아니다
    }
    return SastScan.nodes(PhpLinker.LANGUAGE, file.path(), SastScan.scan(SPEC, file.content()));
  }
}
