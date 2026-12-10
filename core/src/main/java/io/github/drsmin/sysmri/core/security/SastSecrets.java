package io.github.drsmin.sysmri.core.security;

import java.util.Locale;
import java.util.regex.Pattern;

/** 비밀값 소견(D-119)의 거르기와 가리기. 결과서·MCP 에 값을 그대로 싣지 않는다 — 앞 두 글자와 길이만. */
public final class SastSecrets {

  /** 이름이 비밀값처럼 보이지만 값이 아닌 것(라벨·파라미터 이름·정책·경로). */
  private static final Pattern NOT_SECRET_NAME =
      Pattern.compile(
          "(?i).*(label|msg|message|param|field|column|col|header|hint|title|placeholder|regex|pattern"
              + "|policy|url|uri|path|file|endpoint|keyname|key_name|name|type|len|length|size|min|max|count"
              + "|expire[sd]?|expiry|error|errors|prompt|reset|change|confirm|rule|format|attr|id|ids|yn|flag"
              + "|key_prefix|prefix|suffix|mode|policy|validator|encoder|class|algorithm|algo)$");

  /** 자리 표시·암호화된 값·참조. */
  private static final Pattern PLACEHOLDER =
      Pattern.compile(
          "(?i)^(\\$\\{.*|#\\{.*|%\\(.*|\\{\\{.*|ENC\\(.*|\\{cipher}.*|<.*>|@.*@|\\*+|x+|-+|\\.+|_+"
              + "|null|none|nil|undefined|true|false|yes|no|changeme_?in_?prod|your[_-].*|xxx.*|todo.*|dummy.*"
              + "|sample.*|example.*|test|secret|password|passwd|pwd|token|key)$");

  /** 저장소 키·이벤트 이름 같은 낙타 표기 낱말(숫자 없음, {@code sessionRestoreCredential}, D-124). */
  private static final Pattern CAMEL_WORDS = Pattern.compile("^[a-z]+(?:[A-Z][a-z]+)+$");

  /** fetch 의 {@code credentials} 선택지(쿠키를 보낼지) — 값이 아니라 모드다(D-124). */
  private static final Pattern FETCH_MODE = Pattern.compile("(?i)^(same-origin|include|omit)$");

  private static final Pattern MESSAGE_KEY = Pattern.compile("^[a-z0-9_]+(\\.[a-z0-9_\\-]+)+$");
  private static final Pattern WORDY = Pattern.compile(".*[\\s가-힣].*");
  private static final Pattern REFERENCE =
      Pattern.compile("(?i)^(https?:|/|\\./|classpath:|file:|jdbc:(?!.*password=)).*");

  private SastSecrets() {}

  /** 이름·값이 하드코딩 비밀값으로 볼 만한가. */
  public static boolean plausible(String name, String value) {
    String v = value.strip();
    if (v.length() < 4 || v.length() > 300) {
      return false;
    }
    String n = name.replaceAll("[^A-Za-z0-9_]", "_");
    if (NOT_SECRET_NAME.matcher(n).matches() || notValue(v)) {
      return false;
    }
    String lv = v.toLowerCase(Locale.ROOT);
    String ln = n.toLowerCase(Locale.ROOT);
    // 값이 이름 자체(파라미터 이름 "password", "user_pwd")면 비밀값이 아니다
    return !(ln.replace("_", "").contains(lv.replace("_", "").replace("-", ""))
        || lv.matches("[a-z_\\-]*(password|passwd|pwd|secret|token|apikey|api_key)[a-z_\\-]*"));
  }

  /** 자리 표시·메시지 키·문장·경로·환경 변수 참조. */
  private static boolean notValue(String v) {
    return PLACEHOLDER.matcher(v).matches()
        || FETCH_MODE.matcher(v).matches()
        || CAMEL_WORDS.matcher(v).matches()
        || MESSAGE_KEY.matcher(v).matches()
        || WORDY.matcher(v).matches()
        || REFERENCE.matcher(v).matches()
        || v.contains("${")
        || v.contains("System.getenv")
        || v.contains("os.environ")
        || v.contains("process.env");
  }

  /** 앞 두 글자와 길이만 남긴다. */
  public static String mask(String value) {
    String v = value.strip();
    if (v.length() <= 2) {
      return "***";
    }
    return v.substring(0, 2) + "***(" + v.length() + "자)";
  }
}
