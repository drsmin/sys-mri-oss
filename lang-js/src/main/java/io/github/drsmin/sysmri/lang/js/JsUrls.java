package io.github.drsmin.sysmri.lang.js;

import java.util.Locale;
import java.util.regex.Pattern;

/** URL·SQL 문자열 판정과 다듬기(D-111). 모르는 조각은 {@code {}}. */
final class JsUrls {

  /** 감싼 함수의 URL 인자 자리(D-124). 경로로 내보낼 때는 {@code {}}. */
  static final String SLOT = "{#}";

  private static final Pattern SQL =
      Pattern.compile(
          "^\\s*\\(?\\s*(select|insert|update|delete|merge|with|create|alter|drop|replace|upsert"
              + "|truncate|call)\\b[\\s\\S]*",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern SQL_BODY =
      Pattern.compile(
          "\\b(from|into|set|table|values|where|join|index|view|as)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern ASSET =
      Pattern.compile(
          "(?i).*\\.(png|jpe?g|gif|svg|ico|webp|css|scss|js|mjs|map|woff2?|ttf|eot|mp4|mp3|pdf|html?)$");
  private static final Pattern ABS = Pattern.compile("^(?i)(https?:)?//[^/]*");

  private JsUrls() {}

  /**
   * 백엔드 경로로 보이면 다듬은 경로({@code /api/v1/items/{}}), 아니면 null. 앞의 모르는 조각(기본 URL 변수)과 {@code
   * http://호스트:포트} 는 떼고, 질의 문자열·조각은 버린다. {@code api/x} 처럼 빗금 없이 시작하면 붙인다.
   */
  static String path(String text) {
    if (text == null) {
      return null;
    }
    String s = bare(fill(text));
    if (s.isEmpty() || s.contains(" ") || s.contains("\n")) {
      return null;
    }
    if (!s.startsWith("/")) {
      if (!s.matches("(?i)(api|v\\d+|rest|graphql|auth|backend)(/.*|$)")) {
        return null;
      }
      s = "/" + s;
    }
    s = s.replaceAll("/{2,}", "/");
    return asset(s) ? null : s;
  }

  /** 인자 자리 → 모르는 조각. */
  static String fill(String text) {
    return text.replace(SLOT, "{}");
  }

  /**
   * 인자 자리가 경로 끝 조각인 URL 틀인가({@code `${BASE}/api/${path}`}, D-124). 그러면 부르는 쪽 글자로 채운다 — 질의 문자열 값이나
   * 가운데 조각({@code /polls/${id}/votes})이면 URL 은 이미 정해진 것이다.
   */
  static boolean tailSlot(String text) {
    int q = text.indexOf('?');
    String s = q >= 0 ? text.substring(0, q) : text;
    return s.endsWith("/" + SLOT) && path(blank(s)) != null;
  }

  /** 앞 기본 URL 자리·호스트·질의 문자열·조각을 뗀 글자. */
  private static String bare(String text) {
    String s = text.strip();
    while (s.startsWith("{}")) {
      s = s.substring(2);
    }
    s = ABS.matcher(s).replaceFirst("");
    int q = s.indexOf('?');
    s = q >= 0 ? s.substring(0, q) : s;
    int h = s.indexOf('#');
    return h >= 0 ? s.substring(0, h) : s;
  }

  /** 백엔드가 아닌 것: 글자 없는 경로·정적 파일·Next.js 내부. */
  private static boolean asset(String s) {
    return s.length() < 2
        || !s.matches(".*[A-Za-z].*")
        || ASSET.matcher(s).matches()
        || s.startsWith("/_next")
        || s.startsWith("/static/");
  }

  /** SQL 문장처럼 보이나. */
  static boolean looksLikeSql(String s) {
    if (s == null || s.length() < 10 || !SQL.matcher(s).matches()) {
      return false;
    }
    return SQL_BODY.matcher(s.strip().toLowerCase(Locale.ROOT)).find();
  }

  /** 분석용 SQL: 모르는 조각 {@code {}}·{@code {=이름}}·{@code $1} → {@code :p}. */
  static String sqlText(String s) {
    return s.replaceAll("\\{[^{}]*\\}", ":p").replaceAll("\\$\\d+", ":p").strip();
  }

  /** 아직 못 푼 이름 자리 {@code {=이름}} → {@code {}}. */
  static String blank(String s) {
    return s == null ? null : s.replaceAll("\\{=[^{}]*\\}", "{}");
  }
}
