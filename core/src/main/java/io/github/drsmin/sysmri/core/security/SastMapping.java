package io.github.drsmin.sysmri.core.security;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 외부 도구 결과 → sys-mri 보안 규칙(D-144). CWE 번호가 먼저, 없으면 도구 규칙 id·이름의 낱말(FindSecBugs 패턴 이름·SonarQube 규칙
 * 번호·핫스폿 분류·Semgrep 규칙 이름)로 맞춘다. 못 맞추면 {@link SastRule#EXTERNAL}.
 */
public final class SastMapping {

  private static final Map<Integer, SastRule> BY_CWE = new LinkedHashMap<>();

  /** 낱말 → 규칙(앞에 둔 것이 먼저). 낱말은 대문자로 바꾼 규칙 id·이름에 든 것을 본다. */
  private static final Map<String, SastRule> BY_WORD = new LinkedHashMap<>();

  static {
    cwe(SastRule.SQL_INJECTION, 89, 564, 943);
    cwe(SastRule.CMD_INJECTION, 77, 78, 88);
    cwe(SastRule.CODE_INJECTION, 94, 95, 917, 1336);
    cwe(SastRule.PATH_TRAVERSAL, 22, 23, 36, 73);
    cwe(SastRule.XSS, 79, 80, 83);
    cwe(SastRule.OPEN_REDIRECT, 601);
    cwe(SastRule.SSRF, 918);
    cwe(SastRule.SECRET, 259, 321, 547, 798);
    cwe(SastRule.CRYPTO_WEAK, 326, 327, 328, 759, 760, 780, 916);
    cwe(SastRule.RANDOM_WEAK, 330, 338);
    cwe(SastRule.DESERIALIZE, 502);
    cwe(SastRule.TLS_INSECURE, 295, 297);
    cwe(SastRule.XXE, 611, 776, 827);
    cwe(SastRule.LOG_SENSITIVE, 532);
    cwe(SastRule.CSRF_OFF, 352);
    cwe(SastRule.CORS_ANY, 942);
    cwe(SastRule.DEBUG_ON, 11, 209, 215, 489);

    word(SastRule.SQL_INJECTION, "SQL_INJECTION", "SQL-INJECTION", "SQLI", "S3649", "S2077");
    word(SastRule.CMD_INJECTION, "COMMAND_INJECTION", "COMMAND-INJECTION", "S2076", "S4721");
    word(
        SastRule.CODE_INJECTION,
        "SCRIPT_ENGINE_INJECTION",
        "SPEL_INJECTION",
        "EL_INJECTION",
        "OGNL_INJECTION",
        "TEMPLATE_INJECTION",
        "CODE-INJECTION",
        "S1523",
        "RCE");
    word(SastRule.PATH_TRAVERSAL, "PATH_TRAVERSAL", "PATH-TRAVERSAL", "S2083", "S6096");
    word(SastRule.XSS, "XSS", "S5131", "S5247");
    word(SastRule.OPEN_REDIRECT, "UNVALIDATED_REDIRECT", "OPEN-REDIRECT", "OPEN_REDIRECT", "S5146");
    word(SastRule.SSRF, "SSRF", "S5144");
    word(
        SastRule.SECRET,
        "HARD_CODE_PASSWORD",
        "HARD_CODE_KEY",
        "HARDCODED",
        "HARD-CODED",
        "S2068",
        "S6437",
        "S6418");
    word(
        SastRule.CRYPTO_WEAK,
        "WEAK_MESSAGE_DIGEST",
        "DES_USAGE",
        "TDES_USAGE",
        "ECB_MODE",
        "CIPHER_INTEGRITY",
        "STATIC_IV",
        "WEAK-CRYPTOGRAPHY",
        "S4790",
        "S5547",
        "S5542",
        "S4426");
    word(SastRule.RANDOM_WEAK, "PREDICTABLE_RANDOM", "S2245");
    word(
        SastRule.DESERIALIZE,
        "OBJECT_DESERIALIZATION",
        "DESERIALIZATION",
        "OBJECT-INJECTION",
        "S5135");
    word(SastRule.TLS_INSECURE, "WEAK_TRUST_MANAGER", "WEAK_HOSTNAME_VERIFIER", "S4830", "S5527");
    word(SastRule.XXE, "XXE", "S2755");
    word(SastRule.CSRF_OFF, "SPRING_CSRF", "CSRF", "S4502");
    word(SastRule.CORS_ANY, "PERMISSIVE_CORS", "CORS", "S5122");
    word(SastRule.DEBUG_ON, "INFORMATION_EXPOSURE_THROUGH_AN_ERROR", "S4507");
  }

  private SastMapping() {}

  private static void cwe(SastRule r, int... ids) {
    for (int id : ids) {
      BY_CWE.put(id, r);
    }
  }

  private static void word(SastRule r, String... words) {
    for (String w : words) {
      BY_WORD.put(w, r);
    }
  }

  /**
   * 맞는 규칙.
   *
   * @param cwe "CWE-89" 꼴(비면 낱말로)
   * @param ruleId 도구 규칙 id
   * @param name 도구 규칙 이름·짧은 설명
   * @param category 분류(SonarQube 핫스폿 분류 등)
   */
  public static SastRule rule(String cwe, String ruleId, String name, String category) {
    String c = SastImport.cweOf(cwe);
    if (!c.isEmpty()) {
      SastRule r = BY_CWE.get(Integer.parseInt(c.substring(4)));
      // 도구가 CWE 를 밝혔는데 대응 규칙이 없으면 이름 낱말로 억지로 맞추지 않는다(Semgrep no-scriptlets 는 CWE-116 인데 이름에 xss)
      return r != null ? r : SastRule.EXTERNAL;
    }
    String text =
        String.join(" ", ruleId, name, category).toUpperCase(Locale.ROOT).replace(' ', '_');
    for (Map.Entry<String, SastRule> e : BY_WORD.entrySet()) {
      if (matches(text, e.getKey())) {
        return e.getValue();
      }
    }
    return SastRule.EXTERNAL;
  }

  /** 낱말이 경계(영숫자가 아닌 글자) 사이에 있는가 — "S2068" 이 "S20681" 에 걸리지 않게. */
  private static boolean matches(String text, String word) {
    int from = 0;
    while (true) {
      int i = text.indexOf(word, from);
      if (i < 0) {
        return false;
      }
      int end = i + word.length();
      boolean left = i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1));
      boolean right = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
      if (left && right) {
        return true;
      }
      from = i + 1;
    }
  }

  /** 대응 표(결과서·도움말용): 규칙 → CWE 번호들. */
  public static Map<SastRule, List<Integer>> cweTable() {
    Map<SastRule, List<Integer>> m = new LinkedHashMap<>();
    BY_CWE.forEach(
        (k, v) ->
            m.merge(
                v,
                List.of(k),
                (a, b) -> java.util.stream.Stream.concat(a.stream(), b.stream()).toList()));
    return m;
  }
}
