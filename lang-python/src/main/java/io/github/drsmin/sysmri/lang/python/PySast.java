package io.github.drsmin.sysmri.lang.python;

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

/** 파이썬 플러그인의 코드 보안 점검 규칙 표(D-119). Flask·Django·FastAPI 요청 값을 입력으로 본다. 엔진·판정은 core. */
final class PySast {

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
      new SastSpec.Builder(PyLinker.LANGUAGE, SastText.Style.PY)
          .source(
              "\\brequest\\s*\\.\\s*(?:args|form|values|json|data|files|cookies|headers|GET|POST|body"
                  + "|query_params|path_params|query_string)\\b|\\brequest\\s*\\.\\s*get_json\\s*\\("
              // sys.argv·input() 은 뺀다(D-126): 명령줄 인자·콘솔 입력은 이미 셸을 가진 운영자 몫이라 원격 공격 경로가 아니다
              )
          .assign(
              "(?<![\\w.])([A-Za-z_]\\w*)\\s*(?::\\s*[\\w\\[\\]., |]+?)?\\s*\\+?=(?!=)\\s*(\\S)")
          .format("[\"']\\s*%\\s*[\\w({]|[\"']\\s*\\.\\s*format\\s*\\(")
          .interp("(?i)(?<![\\w])[rb]?f[rb]?(?:\"\"\"|'''|\"|')[^\\n]*?\\{(?!\\{)")
          .keyFormats()
          .code(
              SastRule.SQL_INJECTION,
              "dynamic",
              "\\.\\s*(?:execute|executemany|executescript|raw|extra|read_sql|read_sql_query|exec_driver_sql)\\s*\\("
                  + "|(?<![\\w.])text\\s*\\(",
              SQL,
              STATEMENT)
          .code(
              SastRule.CMD_INJECTION,
              "dynamic",
              "\\bos\\.(?:system|popen|spawn\\w*|exec\\w*)\\s*\\(|\\bcommands\\.getoutput\\s*\\("
                  + "|\\bsubprocess\\.(?:getoutput|getstatusoutput)\\s*\\(",
              NONLITERAL,
              INFERRED)
          .add(
              SastSpec.sink(
                      SastRule.CMD_INJECTION,
                      "dynamic",
                      "\\bsubprocess\\.(?:call|run|Popen|check_output|check_call)\\s*\\(",
                      false,
                      NONLITERAL,
                      INFERRED)
                  .need("shell\\s*=\\s*True", SastSpec.Scope.WINDOW))
          .code(
              SastRule.CODE_INJECTION,
              "dynamic",
              "(?<![\\w.])(?:eval|exec)\\s*\\(|\\brender_template_string\\s*\\(",
              NONLITERAL,
              INFERRED)
          .code(
              SastRule.PATH_TRAVERSAL,
              null,
              "(?<![\\w.])open\\s*\\(|\\bos\\.path\\.join\\s*\\(|(?<![\\w.])send_file\\s*\\(|\\bos\\.(?:remove|unlink|rmdir"
                  + "|makedirs|listdir)\\s*\\(|\\bshutil\\.\\w+\\s*\\(|(?<![\\w.])Path\\s*\\(|\\bFileResponse\\s*\\(",
              INPUT,
              STATEMENT)
          .code(
              SastRule.XSS,
              "template",
              "(?<![\\w.])(?:mark_safe|Markup|SafeString)\\s*\\(",
              NONLITERAL,
              STATEMENT)
          .code(
              SastRule.XSS,
              null,
              "(?<![\\w.])(?:HttpResponse|make_response|HTMLResponse)\\s*\\(",
              INPUT,
              STATEMENT)
          .code(
              SastRule.OPEN_REDIRECT,
              null,
              "(?<![\\w.])redirect\\s*\\(|\\bHttpResponseRedirect\\s*\\(|\\bRedirectResponse\\s*\\(",
              INPUT,
              STATEMENT)
          .code(
              SastRule.SSRF,
              null,
              "\\brequests\\.(?:get|post|put|delete|patch|head|request)\\s*\\(|\\burlopen\\s*\\("
                  + "|\\bhttpx\\.(?:get|post|put|delete|request|stream)\\s*\\(|\\burllib\\.request\\.Request\\s*\\(",
              INPUT,
              STATEMENT)
          .text(
              SastRule.SECRET,
              "name",
              "(?i)(?<![\\w.])([A-Za-z_]\\w*"
                  + SECRET_NAME
                  + "\\w*|"
                  + SECRET_NAME
                  + "\\w*)\\s*(?::\\s*\\w+\\s*)?=\\s*[rbu]?(\"[^\"\\n]*\"|'[^'\\n]*')",
              SECRET,
              INFERRED)
          .text(
              SastRule.SECRET,
              "name",
              "(?i)[\"']([\\w.\\-]*(?:password|passwd|pwd|secret|api_?key|apikey|token)[\\w.\\-]*)[\"']\\s*:\\s*(\"[^\"\\n]*\"|'[^'\\n]*')",
              SECRET,
              INFERRED)
          .add(
              SastSpec.sink(
                      SastRule.CRYPTO_WEAK,
                      "hash",
                      "\\bhashlib\\.(?:md5|sha1|md4)\\s*\\(|hashlib\\.new\\s*\\(\\s*[\"'](?i:md5|sha1|md4)[\"']"
                          + "|\\b(?:MD5|SHA|SHA1)\\.new\\s*\\(",
                      true,
                      SHAPE,
                      STATEMENT)
                  .unless("usedforsecurity\\s*=\\s*False"))
          .code(
              SastRule.CRYPTO_WEAK,
              "cipher",
              "\\b(?:DES3?|ARC4|Blowfish)\\.new\\s*\\(|\\bMODE_ECB\\b|algorithms\\.(?:TripleDES|ARC4|Blowfish|IDEA|CAST5)\\s*\\("
                  + "|modes\\.ECB\\s*\\(",
              SHAPE,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.RANDOM_WEAK,
                      null,
                      "\\brandom\\.(?:random|randint|choice|choices|randrange|getrandbits|sample|uniform)\\s*\\(",
                      false,
                      WORD,
                      INFERRED)
                  .need(SECURITY_WORDS, SastSpec.Scope.LINE))
          .code(
              SastRule.DESERIALIZE,
              null,
              "\\b(?:c?[Pp]ickle|dill|cloudpickle)\\.loads?\\s*\\(|\\bmarshal\\.loads?\\s*\\(|\\bshelve\\.open\\s*\\("
                  + "|\\bjsonpickle\\.decode\\s*\\(|\\byaml\\.unsafe_load(?:_all)?\\s*\\(|\\bpd\\.read_pickle\\s*\\(",
              SHAPE,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.DESERIALIZE,
                      null,
                      "\\byaml\\.load(?:_all)?\\s*\\(",
                      false,
                      SHAPE,
                      STATEMENT)
                  .unless("SafeLoader|CSafeLoader|BaseLoader"))
          .code(
              SastRule.TLS_INSECURE,
              null,
              "\\bverify\\s*=\\s*False\\b|ssl\\._create_unverified_context|\\bCERT_NONE\\b|check_hostname\\s*=\\s*False",
              SHAPE,
              STATEMENT)
          .code(
              SastRule.XXE,
              null,
              "XMLParser\\s*\\([^)]*resolve_entities\\s*=\\s*True",
              SHAPE,
              STATEMENT)
          .add(
              SastSpec.sink(
                      SastRule.LOG_SENSITIVE,
                      null,
                      "\\b(?:logging|logger|log|_logger|LOGGER)\\s*\\.\\s*(?:debug|info|warning|warn|error|exception|critical)\\s*\\("
                          + "|(?<![\\w.])print\\s*\\(",
                      false,
                      WORD,
                      INFERRED)
                  .need(SENSITIVE, SastSpec.Scope.WINDOW))
          .code(
              SastRule.CSRF_OFF,
              null,
              "@csrf_exempt\\b|\\bWTF_CSRF_ENABLED\\s*=\\s*False",
              SHAPE,
              STATEMENT)
          .text(
              SastRule.CORS_ANY,
              null,
              "\\bCORS\\s*\\(\\s*app\\s*\\)|allow_origins\\s*=\\s*\\[\\s*[\"']\\*[\"']|CORS_ORIGIN_ALLOW_ALL\\s*=\\s*True"
                  + "|CORS_ALLOW_ALL_ORIGINS\\s*=\\s*True|\\borigins\\s*=\\s*[\"']\\*[\"']",
              SHAPE,
              STATEMENT)
          .code(
              SastRule.DEBUG_ON,
              null,
              "\\.run\\s*\\([^)]*debug\\s*=\\s*True|^\\s*DEBUG\\s*=\\s*True\\b",
              SHAPE,
              STATEMENT)
          .build();

  private PySast() {}

  /** .py 파일이면 점검 노드(소견 없으면 빈 목록), 아니면 null. */
  static List<CodeNode> scan(SourceFile file) {
    if (!file.path().endsWith(".py") || SastScan.skipped(file.path())) {
      return null;
    }
    return SastScan.nodes(PyLinker.LANGUAGE, file.path(), SastScan.scan(SPEC, file.content()));
  }
}
