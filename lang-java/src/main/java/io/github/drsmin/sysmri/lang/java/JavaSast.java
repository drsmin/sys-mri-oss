package io.github.drsmin.sysmri.lang.java;

import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.INPUT;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.NONLITERAL;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.SECRET;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.SHAPE;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.SQL;
import static io.github.drsmin.sysmri.core.security.SastSpec.Mode.WORD;
import static io.github.drsmin.sysmri.core.tuning.Certainty.INFERRED;
import static io.github.drsmin.sysmri.core.tuning.Certainty.STATEMENT;

import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.security.SastScan;
import io.github.drsmin.sysmri.core.security.SastSpec;
import io.github.drsmin.sysmri.core.security.SastText;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.List;
import java.util.Locale;

/**
 * Java 플러그인의 코드 보안 점검 규칙 표(D-119). {@code .java}·JSP(스크립틀릿·EL)·XML 설정(데이터소스 비밀번호·Spring
 * Security)·{@code .properties}/{@code .yml}·Thymeleaf 템플릿. 엔진·판정은 core {@link SastScan}. 매퍼 {@code
 * ${}} 는 그래프의 {@code sql.subst} 로 core 가 따로 잇는다.
 */
final class JavaSast {

  /** 사용자 입력 식(서블릿 요청). */
  private static final String REQUEST =
      "\\b(?:\\w*[Rr]equest|req)\\s*\\.\\s*(?:getParameter(?:Values|Map|Names)?|getHeaders?|getQueryString"
          + "|getCookies|getInputStream|getReader|getPathInfo|getRequestURI)\\s*\\(";

  /** 이스케이프·거르기 함수가 같은 문장에 있으면 XSS 소견을 내지 않는다. */
  private static final String ESCAPED =
      "(?i)escape|encodeFor|sanitiz|cleanXss|xssFilter|htmlEscape|ESAPI|Jsoup\\.clean|HtmlUtils|XssUtil"
          + "|filterXss|removeXss|replaceXss|c:out|fn:escapeXml|spring:escapeBody|\\besc\\s*\\(";

  /** 보안 값으로 쓰는 변수 이름(문자열을 가린 줄). */
  static final String SECURITY_WORDS =
      "(?i)(token|otp|passw|pwd|salt|nonce|secret|sessionid|session_id|authcode|auth_code|authno|auth_no|certno"
          + "|cert_no|verif|tmppw|temppw|temp_pw|tmp_pw|pincode|pin_no|pinno|captcha|인증|비밀|난수)";

  /** 민감값으로 보이는 변수 이름(문자열을 가린 문장). */
  static final String SENSITIVE =
      "(?i)(?<![\\w$])[\\w$]*(passw|pwd|jumin|rrn|ssn|residentno|resno|cardno|card_no|cardnum|card_num|acctno"
          + "|acct_no|acntno|acnt_no|accountno|account_no|acno|cvc|cvv|pinno|pin_no|secret|accesstoken"
          + "|access_token|refreshtoken|credential|주민|계좌|카드번호|비밀)[\\w$]*";

  /** 비밀값처럼 보이는 이름. */
  static final String SECRET_NAME =
      "(?:password|passwd|pwd|passphrase|secret|api_?key|apikey|access_?key|secret_?key|private_?key"
          + "|auth_?token|access_?token|client_?secret|credential)";

  private static final SastSpec JAVA = java(SastText.Style.C).build();
  private static final SastSpec JSP =
      java(SastText.Style.MARKUP)
          .source("\\$\\{\\s*(?:param|paramValues|header|headerValues|cookie)\\s*[.\\[]")
          .add(SastSpec.sink(SastRule.XSS, null, "<%=", false, INPUT, STATEMENT).unless(ESCAPED))
          .add(
              SastSpec.sink(
                      SastRule.XSS,
                      null,
                      "(?<!test=[\"'])(?<!items=[\"'])\\$\\{\\s*(?:param|paramValues|header|headerValues|cookie)\\s*[.\\[]",
                      true,
                      INPUT,
                      STATEMENT)
                  .unless(ESCAPED))
          .text(SastRule.XSS, "template", "escapeXml\\s*=\\s*[\"']false[\"']", SHAPE, STATEMENT)
          .build();
  private static final SastSpec XML =
      new SastSpec.Builder(JavaLinker.LANGUAGE, SastText.Style.MARKUP)
          .keyFormats()
          .text(
              SastRule.SECRET,
              "config",
              "(?i)<property\\s+name\\s*=\\s*\"([\\w.]*"
                  + SECRET_NAME
                  + "[\\w.]*)\"\\s+value\\s*=\\s*\"([^\"]*)\"",
              SECRET,
              STATEMENT)
          .text(
              SastRule.SECRET,
              "config",
              "(?i)<([\\w.:-]*" + SECRET_NAME + "[\\w.-]*)>([^<]+)</",
              SECRET,
              STATEMENT)
          .text(
              SastRule.SECRET,
              "config",
              "(?i)\\s(password|passwd|pwd|secret)\\s*=\\s*\"([^\"]*)\"",
              SECRET,
              STATEMENT)
          .text(
              SastRule.SECRET,
              "config",
              "(?i)jdbc:[^\"<\\s]*[?;&:](password|pwd)=([^&;\"<\\s]+)",
              SECRET,
              STATEMENT)
          .text(
              SastRule.CSRF_OFF,
              null,
              "<(?:\\w+:)?csrf\\s+disabled\\s*=\\s*\"true\"",
              SHAPE,
              STATEMENT)
          .build();
  private static final SastSpec PROPS =
      new SastSpec.Builder(JavaLinker.LANGUAGE, SastText.Style.PROPS)
          .keyFormats()
          .text(
              SastRule.SECRET,
              "config",
              "(?i)^\\s*([\\w.\\-\\[\\]]*"
                  + "(?:password|passwd|pwd|passphrase|secret|api-?key|api_key|apikey|access-?key|secret-?key"
                  + "|private-?key|client-?secret|token|credential)[\\w.\\-\\[\\]]*)\\s*[:=]\\s*(\\S.*?)\\s*$",
              SECRET,
              STATEMENT)
          .text(
              SastRule.SECRET,
              "config",
              "(?i)jdbc:[^\\s]*[?;&:](password|pwd)=([^&;\\s]+)",
              SECRET,
              STATEMENT)
          .text(
              SastRule.DEBUG_ON,
              null,
              "(?i)^\\s*(?:server\\.error\\.)?include-stacktrace\\s*[:=]\\s*always\\b|^\\s*debug\\s*[:=]\\s*true\\s*$"
                  + "|^\\s*spring\\.h2\\.console\\.enabled\\s*[:=]\\s*true"
                  + "|^\\s*management\\.endpoints\\.web\\.exposure\\.include\\s*[:=]\\s*[\"']?\\*",
              SHAPE,
              STATEMENT)
          .text(
              SastRule.CORS_ANY,
              null,
              "(?i)allowed-?origins\\s*[:=]\\s*[\"']?\\*",
              SHAPE,
              STATEMENT)
          .build();
  private static final SastSpec HTML =
      new SastSpec.Builder(JavaLinker.LANGUAGE, SastText.Style.MARKUP)
          .text(SastRule.XSS, "template", "\\bth:utext\\s*=", SHAPE, STATEMENT)
          .build();

  private JavaSast() {}

  /** 점검할 파일이면 소견 후보, 아니면 null(점검 파일 수에도 넣지 않는다). */
  static List<SastScan.Hit> scan(SourceFile file, JavaSourceKind kind) {
    if (SastScan.skipped(file.path())) {
      return null;
    }
    String name = file.path().substring(file.path().lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    SastSpec spec = spec(kind, name);
    return spec == null ? null : SastScan.scan(spec, file.content());
  }

  private static SastSpec spec(JavaSourceKind kind, String name) {
    return switch (kind) {
      case JAVA -> JAVA;
      case JSP -> JSP;
      case XML -> name.equals("pom.xml") ? null : XML;
      case STACK -> stackSpec(name);
      default -> null;
    };
  }

  private static SastSpec stackSpec(String name) {
    if (name.endsWith(".properties") || name.endsWith(".yml") || name.endsWith(".yaml")) {
      return PROPS;
    }
    return name.endsWith(".html") || name.endsWith(".htm") ? HTML : null;
  }

  /** .java·JSP 공용(JSP 는 스크립틀릿 안 Java). */
  private static SastSpec.Builder java(SastText.Style style) {
    SastSpec.Builder b =
        new SastSpec.Builder(JavaLinker.LANGUAGE, style)
            .source(REQUEST)
            .param(
                "@(?:RequestParam|PathVariable|RequestBody|RequestHeader|ModelAttribute|CookieValue|RequestPart)\\b"
                    + "(?:\\s*\\([^)]*\\))?\\s+(?:final\\s+)?[\\w.<>\\[\\], ?]+?\\s+([A-Za-z_$][\\w$]*)\\s*[,)]")
            .assign("(?<![\\w.$])([A-Za-z_$][\\w$]*)\\s*\\+?=(?!=)\\s*(\\S)")
            .append("(?<![\\w.$])([A-Za-z_$][\\w$]*)\\s*\\.\\s*append\\s*\\(")
            .format(
                "String\\.format\\s*\\(|\\.formatted\\s*\\(|MessageFormat\\.format\\s*\\("
                    + "|\\.replace(?:All|First)?\\s*\\(\\s*\"\\s*\"\\s*,\\s*[a-z_$]")
            .keyFormats();
    return hygiene(platform(secrets(web(injection(b)))));
  }

  /** SQL·명령·코드 주입. */
  private static SastSpec.Builder injection(SastSpec.Builder b) {
    return b
        // SQL 인젝션: SQL 낱말 문자열을 조합해 실행
        .code(
            SastRule.SQL_INJECTION,
            "dynamic",
            "\\.\\s*(?:executeQuery|executeUpdate|executeLargeUpdate|execute|prepareStatement|prepareCall|addBatch"
                + "|createQuery|createNativeQuery|createSQLQuery|queryForObject|queryForList|queryForMap"
                + "|queryForRowSet|queryForStream|queryForLong|queryForInt|query|update|batchUpdate)\\s*\\(",
            SQL,
            STATEMENT)
        // OS 명령
        .add(
            SastSpec.sink(
                    SastRule.CMD_INJECTION,
                    "dynamic",
                    "\\.\\s*exec\\s*\\(|new\\s+ProcessBuilder\\s*\\(|\\.\\s*command\\s*\\(",
                    false,
                    NONLITERAL,
                    INFERRED)
                .fileNeed("Runtime|ProcessBuilder"))
        // 코드·식 주입
        .add(
            SastSpec.sink(
                    SastRule.CODE_INJECTION,
                    "dynamic",
                    "\\.\\s*eval\\s*\\(",
                    false,
                    NONLITERAL,
                    INFERRED)
                .fileNeed("ScriptEngine|GroovyShell|bsh\\.Interpreter"))
        .code(
            SastRule.CODE_INJECTION,
            null,
            "\\.\\s*parseExpression\\s*\\(|Ognl\\.(?:getValue|parseExpression)\\s*\\(|MVEL\\.eval\\s*\\(",
            INPUT,
            STATEMENT);
  }

  /** 경로 조작·XSS·리다이렉트·SSRF. */
  private static SastSpec.Builder web(SastSpec.Builder b) {
    return b
        // 경로 조작
        .code(
            SastRule.PATH_TRAVERSAL,
            null,
            "new\\s+(?:File|FileInputStream|FileOutputStream|FileReader|FileWriter|RandomAccessFile"
                + "|FileSystemResource)\\s*\\(|\\b(?:Paths\\.get|Path\\.of|Files\\.(?:newInputStream|newOutputStream"
                + "|newBufferedReader|newBufferedWriter|readAllBytes|readAllLines|readString|write|writeString|copy"
                + "|move|delete|deleteIfExists|lines))\\s*\\(|\\.\\s*getRealPath\\s*\\(",
            INPUT,
            STATEMENT)
        // XSS: 응답에 직접 쓰기
        .add(
            SastSpec.sink(
                    SastRule.XSS,
                    null,
                    "\\.\\s*getWriter\\s*\\(\\s*\\)\\s*\\.\\s*(?:print|println|write|append)\\s*\\("
                        + "|\\bout\\s*\\.\\s*(?:print|println|write)\\s*\\(",
                    false,
                    INPUT,
                    STATEMENT)
                .unless(ESCAPED))
        // 열린 리다이렉트
        .code(
            SastRule.OPEN_REDIRECT,
            null,
            "\\.\\s*sendRedirect\\s*\\(|new\\s+RedirectView\\s*\\(",
            INPUT,
            STATEMENT)
        .text(
            SastRule.OPEN_REDIRECT,
            null,
            "\"redirect:\"\\s*\\+|\"Location\"\\s*,",
            INPUT,
            STATEMENT)
        // SSRF
        .code(
            SastRule.SSRF,
            null,
            "new\\s+URL\\s*\\(|URI\\.create\\s*\\(|new\\s+URI\\s*\\(|new\\s+Http(?:Get|Post|Put|Delete)\\s*\\("
                + "|\\.\\s*(?:getForObject|getForEntity|postForObject|postForEntity|exchange)\\s*\\(",
            INPUT,
            STATEMENT);
  }

  /** 비밀값·약한 암호·난수. */
  private static SastSpec.Builder secrets(SastSpec.Builder b) {
    return b
        // 비밀값
        .text(
            SastRule.SECRET,
            "name",
            "(?i)\\b([\\w$]*" + SECRET_NAME + "[\\w$]*)\\s*=\\s*(\"[^\"]*\")",
            SECRET,
            INFERRED)
        .text(
            SastRule.SECRET,
            "name",
            "\\.\\s*(set(?:Password|Passwd|Secret|ApiKey|AccessKey|SecretKey|ClientSecret|Credentials?))\\s*\\(\\s*(\"[^\"]*\")\\s*\\)",
            SECRET,
            INFERRED)
        .text(
            SastRule.SECRET,
            "name",
            "(?i)\\.\\s*(?:put|setProperty)\\s*\\(\\s*\"([\\w.\\-]*(?:password|passwd|pwd|secret|apikey|api_key|api-key)[\\w.\\-]*)\"\\s*,\\s*(\"[^\"]*\")",
            SECRET,
            INFERRED)
        // 약한 암호·해시
        .text(
            SastRule.CRYPTO_WEAK,
            "hash",
            "MessageDigest\\.getInstance\\s*\\(\\s*\"(?i:MD5|MD4|MD2|SHA-?1|SHA)\"|DigestUtils\\.(?:md5|sha1|sha)(?:Hex)?\\s*\\("
                + "|Hashing\\.(?:md5|sha1)\\s*\\(|new\\s+(?:Md5PasswordEncoder|ShaPasswordEncoder|LdapShaPasswordEncoder)\\s*\\("
                + "|NoOpPasswordEncoder\\.getInstance",
            SHAPE,
            STATEMENT)
        .text(
            SastRule.CRYPTO_WEAK,
            "cipher",
            "Cipher\\.getInstance\\s*\\(\\s*\"(?i:(?:DES|DESede|TripleDES|RC4|RC2|ARCFOUR|Blowfish)(?:/[^\"]*)?|[^\"]*/ECB/[^\"]*)\""
                + "|SecretKeySpec\\s*\\([^;]*\"(?i:DES|DESede|RC4|RC2|Blowfish)\"",
            SHAPE,
            STATEMENT)
        .text(
            SastRule.CRYPTO_WEAK,
            "aes",
            "Cipher\\.getInstance\\s*\\(\\s*\"AES\"\\s*\\)",
            SHAPE,
            STATEMENT)
        // 예측 가능한 난수
        .add(
            SastSpec.sink(
                    SastRule.RANDOM_WEAK,
                    null,
                    "new\\s+(?:java\\.util\\.)?Random\\s*\\(|Math\\.random\\s*\\(|RandomStringUtils\\.random\\w*\\s*\\("
                        + "|ThreadLocalRandom\\.current\\s*\\(",
                    false,
                    WORD,
                    INFERRED)
                .need(SECURITY_WORDS, SastSpec.Scope.LINE));
  }

  /** 역직렬화·인증서 검증. */
  private static SastSpec.Builder platform(SastSpec.Builder b) {
    return b
        // 역직렬화
        .code(
            SastRule.DESERIALIZE,
            null,
            "new\\s+ObjectInputStream\\s*\\(|new\\s+XMLDecoder\\s*\\(|enableDefaultTyping\\s*\\(|activateDefaultTyping\\s*\\("
                + "|SerializationUtils\\.deserialize\\s*\\(|JsonTypeInfo\\.Id\\.CLASS",
            SHAPE,
            STATEMENT)
        .add(
            SastSpec.sink(
                    SastRule.DESERIALIZE, null, "\\.\\s*fromXML\\s*\\(", false, SHAPE, STATEMENT)
                .fileNeed("XStream"))
        // 인증서 검증 끔
        .code(
            SastRule.TLS_INSECURE,
            null,
            "ALLOW_ALL_HOSTNAME_VERIFIER|NoopHostnameVerifier|TrustAllStrategy|TrustSelfSignedStrategy"
                + "|InsecureTrustManagerFactory",
            SHAPE,
            STATEMENT)
        .add(
            SastSpec.sink(
                    SastRule.TLS_INSECURE,
                    null,
                    "checkServerTrusted\\s*\\(",
                    false,
                    WORD,
                    STATEMENT)
                .need(
                    "checkServerTrusted\\s*\\([^)]*\\)\\s*(?:throws[\\w\\s.,]+)?\\{\\s*(?:return\\s*;\\s*)?}",
                    SastSpec.Scope.AHEAD))
        .add(
            SastSpec.sink(
                    SastRule.TLS_INSECURE,
                    null,
                    "\\bverify\\s*\\(\\s*(?:final\\s+)?String\\b",
                    false,
                    WORD,
                    STATEMENT)
                .need("verify\\s*\\([^)]*\\)\\s*\\{\\s*return\\s+true\\s*;", SastSpec.Scope.AHEAD))
        .add(
            SastSpec.sink(
                    SastRule.TLS_INSECURE,
                    null,
                    "[Hh]ostnameVerifier\\s*\\(",
                    false,
                    WORD,
                    STATEMENT)
                .need("->\\s*true\\b", SastSpec.Scope.WINDOW));
  }

  /** XXE·로그·CSRF·CORS. */
  private static SastSpec.Builder hygiene(SastSpec.Builder b) {
    return b
        // XXE
        .add(
            SastSpec.sink(
                    SastRule.XXE,
                    null,
                    "(?:DocumentBuilderFactory|SAXParserFactory|XMLInputFactory|TransformerFactory|SchemaFactory)"
                        + "\\.new(?:Instance|Factory|DefaultFactory)\\s*\\(|new\\s+SAXReader\\s*\\(|new\\s+SAXBuilder\\s*\\(",
                    false,
                    SHAPE,
                    INFERRED)
                .fileUnless(
                    "disallow-doctype-decl|FEATURE_SECURE_PROCESSING|ACCESS_EXTERNAL_DTD|SUPPORT_DTD"
                        + "|external-general-entities|setExpandEntityReferences\\s*\\(\\s*false|load-external-dtd"))
        // 로그에 민감값
        .add(
            SastSpec.sink(
                    SastRule.LOG_SENSITIVE,
                    null,
                    "\\b(?:log|logger|LOG|LOGGER|Log|Logger|logging)\\s*\\.\\s*(?:trace|debug|info|warn|error|fatal)\\s*\\("
                        + "|System\\.(?:out|err)\\.print(?:ln|f)?\\s*\\(",
                    false,
                    WORD,
                    INFERRED)
                .need(SENSITIVE, SastSpec.Scope.WINDOW))
        // CSRF·CORS
        .code(
            SastRule.CSRF_OFF,
            null,
            "csrf\\s*\\(\\s*\\)\\s*\\.\\s*disable\\s*\\(|csrf\\s*\\(\\s*(?:AbstractHttpConfigurer::disable"
                + "|\\w+\\s*->\\s*\\w+\\s*\\.\\s*disable\\s*\\(\\s*\\))",
            SHAPE,
            STATEMENT)
        .text(
            SastRule.CORS_ANY,
            null,
            "(?:allowedOrigins|addAllowedOrigin|allowedOriginPatterns|setAllowedOrigins)\\s*\\([^)]*\"\\*\""
                + "|@CrossOrigin\\s*(?:\\(\\s*\\)|$|\\(\\s*(?:origins\\s*=\\s*|value\\s*=\\s*)?\\{?\\s*\"\\*\")"
                + "|\"Access-Control-Allow-Origin\"\\s*,\\s*\"\\*\"",
            SHAPE,
            STATEMENT);
  }

  /** link 에서: 후보 → 노드 + 점검 파일 수 노드. */
  static List<io.github.drsmin.sysmri.core.model.CodeNode> nodes(List<JavaAnalyzer.Parsed> files) {
    List<io.github.drsmin.sysmri.core.model.CodeNode> out = new java.util.ArrayList<>();
    int scanned = 0;
    for (JavaAnalyzer.Parsed p : files) {
      if (p.sast() == null) {
        continue;
      }
      scanned++;
      out.addAll(SastScan.nodes(JavaLinker.LANGUAGE, p.unit().path(), p.sast()));
    }
    if (scanned > 0) {
      out.add(SastScan.marker(JavaLinker.LANGUAGE, scanned));
    }
    return out;
  }
}
