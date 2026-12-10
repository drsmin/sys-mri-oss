package io.github.drsmin.sysmri.core.privacy;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 개인정보 이름·주석 사전(D-120). 기본 사전({@link PiiKind}) 위에 기준 파일 {@code privacy.name.<종류>}(이름 정규식, 낱말 경계로
 * 건다)를 더한다. 언어 플러그인은 원문을 훑을 때 기본 사전({@link #DEFAULT})만 쓴다 — 기준 파일은 분석 뒤 판정에서 컬럼·DDL 에 걸린다.
 */
public final class PiiDict {

  /** 기본 사전. */
  public static final PiiDict DEFAULT = new PiiDict(Map.of());

  private static final Pattern CAMEL =
      Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])");
  private static final Pattern NON_WORD = Pattern.compile("[^A-Za-z0-9]+");
  private static final Pattern ACCESSOR = Pattern.compile("^(?:get|set|is)_");
  private static final Pattern ENCRYPTED =
      Pattern.compile(
          "(?:^|_)(?:enc|encr?|encrypt(?:ed)?|crypt|crypto|cipher|cphr|hash|hashed|sha\\d*|secure|scrty)(?:_|$)");

  private final Map<PiiKind, Pattern> extra;

  /**
   * @param extra 종류 → 더할 이름 정규식(비면 없음)
   */
  public PiiDict(Map<PiiKind, String> extra) {
    Map<PiiKind, Pattern> m = new EnumMap<>(PiiKind.class);
    extra.forEach(
        (k, v) -> {
          if (v != null && !v.isBlank()) {
            m.put(k, PiiKind.word(v.trim().toLowerCase(Locale.ROOT)));
          }
        });
    this.extra = m;
  }

  /**
   * 이름 → {@code _} 로 가른 소문자 낱말 줄. 점·괄호로 이어진 식이면 마지막 이름만, 접근자 머리({@code get}·{@code set}·{@code
   * is})는 뗀다: {@code vo.getCustJuminNo()} → {@code cust_jumin_no}.
   */
  public static String words(String name) {
    if (name == null) {
      return "";
    }
    String s = name.replaceAll("\\(\\s*\\)", "").trim();
    String[] parts = s.split("[.\\[\\]'\"?!]+");
    String last = "";
    for (int i = parts.length - 1; i >= 0; i--) {
      if (!parts[i].isBlank()) {
        last = parts[i];
        break;
      }
    }
    String w = CAMEL.matcher(last).replaceAll("_");
    w = NON_WORD.matcher(w).replaceAll("_").toLowerCase(Locale.ROOT);
    w = w.replaceAll("_+", "_").replaceAll("^_|_$", "");
    return ACCESSOR.matcher(w).replaceFirst("");
  }

  /** 이름의 개인정보 종류(아니면 null). */
  public PiiKind kind(String name) {
    String w = words(name);
    if (w.isEmpty() || PiiKind.NOT_VALUE.matcher(w).find()) {
      return null;
    }
    for (Map.Entry<PiiKind, Pattern> e : extra.entrySet()) {
      if (e.getValue().matcher(w).find()) {
        return e.getKey();
      }
    }
    for (PiiKind k : PiiKind.values()) {
      if (k.namePattern().matcher(w).find()
          && !(k == PiiKind.ADDRESS && NOT_ADDRESS.matcher(w).find())
          && !(k == PiiKind.PHONE && NOT_PHONE.matcher(w).find())) {
        return k;
      }
    }
    return null;
  }

  /** 사람 주소가 아닌 주소(IP·MAC·메일·URL·서버). */
  private static final Pattern NOT_ADDRESS =
      Pattern.compile(
          "(?:^|_)(?:ip|ipv[46]|mac|e_?mail|mail|eml|url|uri|web|site|server|svr|host|wallet|contract|mem|memory|net|link|redirect|callback|return|from|to|reply|cc|bcc"
              + "|inet|inet[46]|socket|sock|remote|local|bind|proxy|peer|gateway|gw)_");

  /** 전화번호가 아닌 tel(OpenTelemetry {@code OTel} → {@code o_tel}, D-134). */
  private static final Pattern NOT_PHONE =
      Pattern.compile("(?:^|_)(?:o_tel|otel|open_?tel\\w*)(?:_|$)");

  /** DDL 컬럼 주석의 개인정보 종류(아니면 null). */
  public PiiKind kindOfComment(String comment) {
    if (comment == null || comment.isBlank()) {
      return null;
    }
    if (PiiKind.NOT_VALUE_COMMENT.matcher(comment).find()) {
      return null;
    }
    for (PiiKind k : PiiKind.values()) {
      if (k.commentPattern().matcher(comment).find()) {
        return k;
      }
    }
    return null;
  }

  /** 이름이 암호문·해시를 담는다고 말하는가({@code jumin_no_enc}). */
  public static boolean encryptedName(String name) {
    return ENCRYPTED.matcher(words(name)).find();
  }

  /** 글 안의 낱말(식별자) 중 개인정보 이름 — 처음 나온 순서, 같은 이름은 하나. */
  public List<Named> find(String text) {
    List<Named> out = new ArrayList<>();
    java.util.Set<String> seen = new java.util.HashSet<>();
    java.util.regex.Matcher m = IDENT.matcher(text);
    while (m.find()) {
      String id = m.group();
      if (id.length() < 3 || !seen.add(id)) {
        continue;
      }
      PiiKind k = kind(id);
      if (k != null) {
        out.add(new Named(id, k));
      }
    }
    return out;
  }

  private static final Pattern IDENT = Pattern.compile("[A-Za-z_$][\\w$]*");

  /** 찾은 이름과 종류. */
  public record Named(String name, PiiKind kind) {}
}
