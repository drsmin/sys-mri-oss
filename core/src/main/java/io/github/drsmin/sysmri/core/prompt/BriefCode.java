package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 현대화 브리프(D-156)의 "후" 코드 틀: 이 거래의 이름(클래스·메서드·입력 키·SQL)으로 채운 Java 21 · Spring Boot 3 코드. 자동 변환 결과가
 * 아니라 사람·코드 에이전트가 따라 쓸 본보기다 — 업무 본문은 원본을 줄 단위로 옮기라는 주석으로 남긴다. 코드 글은 {@link Tr} 를 지나지 않는다(따옴표·괄호),
 * 주석 문장만 감싼다.
 */
final class BriefCode {

  /** 대상 판. */
  static final String TARGET = "Java 21 · Spring Boot 3.5 (jakarta.*)";

  private static final Pattern HASH = Pattern.compile("#(\\w+)(?:[:,][^#]*)?#");
  private static final Pattern HASH_BRACE = Pattern.compile("#\\{\\s*(\\w+)[^}]*}");
  private static final Pattern DOLLAR = Pattern.compile("\\$(\\w+)\\$|\\$\\{\\s*(\\w+)\\s*}");
  private static final Pattern DYNAMIC =
      Pattern.compile(
          "<(isNotEmpty|isEmpty|isNull|isNotNull|isEqual|isNotEqual|isGreaterThan|isLessThan"
              + "|dynamic|iterate|if|choose|when|foreach|where|trim|set)\\b");
  private static final Pattern ALIAS = Pattern.compile("(?i)\\bAS\\s+\"?([A-Za-z_]\\w*)\"?");
  private static final Pattern GET = Pattern.compile("\\.get(?:Parameter)?\\(\"(\\w+)\"\\)");
  private static final Pattern SIGNATURE =
      Pattern.compile(
          "(?:public|protected)\\s+(?:static\\s+)?([\\w.<>\\[\\], ?]+?)\\s+(\\w+)\\s*\\(");

  private BriefCode() {}

  /** 새 코드 이름들. */
  record Names(String pkg, String domain, String method, String request, String response) {
    String service() {
      return domain + "Service";
    }

    String repository() {
      return domain + "Repository";
    }

    String mapper() {
      return domain + "Mapper";
    }

    String controller() {
      return domain + "Controller";
    }

    String row() {
      return domain + "Row";
    }

    String folder() {
      return pkg.replace('.', '/');
    }
  }

  /**
   * 이름 짓기: 패키지 = 원본 최상위 두 단계 + {@code .modern.} + 거래 대표 코드(현대화 에이전트 D-026 과 같은 규칙), 업무 이름 = 서비스
   * 클래스에서 Impl·Service 를 뗀 것.
   */
  static Names names(String serviceOwner, String method, String key) {
    String simple = serviceOwner.substring(serviceOwner.lastIndexOf('.') + 1);
    String domain =
        simple
            .replaceFirst("Impl$", "")
            .replaceFirst("(Service|Biz|Facade|Manager|Bo|Dao|DAO|Mapper)$", "");
    String tail = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    if (domain.isEmpty()) {
      domain = cap(tail.isEmpty() ? "tx" : tail);
    }
    String[] parts = serviceOwner.contains(".") ? serviceOwner.split("\\.") : new String[0];
    String head = parts.length >= 3 ? parts[0] + "." + parts[1] : "app";
    if (tail.isEmpty() || !Character.isLetter(tail.charAt(0))) {
      tail = "tx" + tail;
    }
    String m = method.isEmpty() ? "handle" : method;
    return new Names(head + ".modern." + tail, domain, m, cap(m) + "Request", cap(m) + "Response");
  }

  // ── SQL ──────────────────────────────────────────────

  /** 동적 태그(iBATIS isNotEmpty·iterate, MyBatis if·foreach 등)가 있나. */
  static boolean dynamic(String body) {
    return DYNAMIC.matcher(body).find();
  }

  /** 문자열 치환({@code $x$}·{@code ${x}}) 자리 — 바인딩이 아니라 SQL 주입 자리다. */
  static List<String> substitutions(String body) {
    Set<String> out = new LinkedHashSet<>();
    Matcher m = DOLLAR.matcher(body);
    while (m.find()) {
      out.add(m.group(1) != null ? m.group(1) : m.group(2));
    }
    return List.copyOf(out);
  }

  /** 바인딩 이름(나온 순서). */
  static List<String> params(String body) {
    Set<String> out = new LinkedHashSet<>();
    for (Pattern p : List.of(HASH, HASH_BRACE)) {
      Matcher m = p.matcher(body);
      while (m.find()) {
        out.add(m.group(1));
      }
    }
    return List.copyOf(out);
  }

  /** SELECT 별칭(→ 결과 record 구성 요소). */
  static List<String> aliases(String body) {
    Set<String> out = new LinkedHashSet<>();
    Matcher m = ALIAS.matcher(body);
    while (m.find()) {
      out.add(m.group(1));
    }
    return List.copyOf(out);
  }

  /** iBATIS·MyBatis 문장 → JdbcClient 이름 바인딩 SQL(엔티티 풀고 들여쓰기 맞춤). */
  static String named(String body) {
    String s = unescape(body);
    s = HASH.matcher(s).replaceAll(":$1");
    s = HASH_BRACE.matcher(s).replaceAll(":$1");
    return dedent(s);
  }

  /** iBATIS 2 동적 태그 → MyBatis 3(문장은 그대로, 바인딩 {@code #x#} → {@code #{x}}). */
  static String mybatis(String body) {
    String s = body.replace("<![CDATA[", "").replace("]]>", "");
    s = cond(s, "isNotEmpty", "{0} != null and {0} != ''");
    s = cond(s, "isEmpty", "{0} == null or {0} == ''");
    s = cond(s, "isNotNull", "{0} != null");
    s = cond(s, "isNull", "{0} == null");
    s = cond(s, "isEqual", "{0} == '{1}'");
    s = cond(s, "isNotEqual", "{0} != '{1}'");
    s = s.replaceAll("</(isNotEmpty|isEmpty|isNotNull|isNull|isEqual|isNotEqual)>", "</if>");
    s = s.replaceAll("<dynamic\\s+prepend\\s*=\\s*\"\\s*WHERE\\s*\"\\s*>", "<where>");
    s = s.replaceAll("<dynamic[^>]*>", "<trim prefixOverrides=\"AND |OR \">");
    s = s.replace("</dynamic>", s.contains("<where>") ? "</where>" : "</trim>");
    Matcher it = Pattern.compile("<iterate([^>]*)>").matcher(s);
    StringBuilder sb = new StringBuilder();
    while (it.find()) {
      String a = it.group(1);
      String rep =
          "<foreach collection=\""
              + attr(a, "property", "list")
              + "\" item=\"item\" open=\""
              + attr(a, "open", "")
              + "\" separator=\""
              + attr(a, "conjunction", ",")
              + "\" close=\""
              + attr(a, "close", "")
              + "\">";
      it.appendReplacement(sb, Matcher.quoteReplacement(rep));
    }
    it.appendTail(sb);
    s = sb.toString().replace("</iterate>", "</foreach>");
    s = s.replaceAll("#\\w+\\[\\]#", "#{item}");
    s = HASH.matcher(s).replaceAll("#{$1}");
    s = s.replaceAll("\\$(\\w+)\\$", "\\${$1}");
    return dedent(s);
  }

  private static String cond(String s, String tag, String test) {
    Matcher m = Pattern.compile("<" + tag + "\\b([^>]*)>").matcher(s);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String a = m.group(1);
      String t =
          test.replace("{0}", attr(a, "property", "value"))
              .replace("{1}", attr(a, "compareValue", ""));
      String prepend = attr(a, "prepend", "");
      m.appendReplacement(
          sb,
          Matcher.quoteReplacement(
              "<if test=\"" + t + "\">" + (prepend.isEmpty() ? "" : " " + prepend)));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  private static String attr(String attrs, String name, String dflt) {
    Matcher m = Pattern.compile("\\b" + name + "\\s*=\\s*\"([^\"]*)\"").matcher(attrs);
    return m.find() ? m.group(1) : dflt;
  }

  static String unescape(String s) {
    String out = s.replace("<![CDATA[", "").replace("]]>", "");
    for (Map.Entry<String, String> e : BriefSource.unescape().entrySet()) {
      out = out.replace(e.getKey(), e.getValue());
    }
    return out;
  }

  /** 앞뒤 빈 줄을 떼고 공통 들여쓰기를 뺀다. */
  static String dedent(String s) {
    List<String> lines = new ArrayList<>(List.of(s.split("\n", -1)));
    while (!lines.isEmpty() && lines.get(0).isBlank()) {
      lines.remove(0);
    }
    while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
      lines.remove(lines.size() - 1);
    }
    int min = Integer.MAX_VALUE;
    for (String l : lines) {
      if (!l.isBlank()) {
        min = Math.min(min, l.length() - l.stripLeading().length());
      }
    }
    int cut = min == Integer.MAX_VALUE ? 0 : min;
    List<String> out = new ArrayList<>();
    for (String l : lines) {
      out.add(l.isBlank() ? "" : l.substring(Math.min(cut, l.length())).stripTrailing());
    }
    return String.join("\n", out);
  }

  // ── 자바 원문 읽기 ──────────────────────────────────────────────

  /** 메서드 본문의 입력 키({@code input.get("x")}·{@code getParameter("x")}). */
  static List<String> inputKeys(String method) {
    Set<String> out = new LinkedHashSet<>();
    Matcher m = GET.matcher(method);
    while (m.find()) {
      out.add(m.group(1));
    }
    return List.copyOf(out);
  }

  /** 첫 줄 선언의 반환 타입(못 찾으면 빈 값). */
  static String returnType(String method) {
    Matcher m = SIGNATURE.matcher(method);
    return m.find() ? m.group(1).strip() : "";
  }

  /** 돌려주는 Map 변수에 넣은 키({@code return r;} 의 {@code r.put("x", …)}). */
  static List<String> resultKeys(String method) {
    Matcher ret = Pattern.compile("return\\s+(\\w+)\\s*;").matcher(method);
    String var = "";
    while (ret.find()) {
      var = ret.group(1);
    }
    if (var.isEmpty()) {
      return List.of();
    }
    Set<String> out = new LinkedHashSet<>();
    Matcher m = Pattern.compile("\\b" + Pattern.quote(var) + "\\.put\\(\"(\\w+)\"").matcher(method);
    while (m.find()) {
      out.add(m.group(1));
    }
    return List.copyOf(out);
  }

  /** 설정자 주입 협력 객체(타입·이름) — 클래스 원문의 {@code public void setX(T x)}. */
  static List<String[]> setters(List<String> classLines) {
    List<String[]> out = new ArrayList<>();
    Pattern p = Pattern.compile("public\\s+void\\s+set\\w+\\s*\\(\\s*(\\w+)\\s+(\\w+)\\s*\\)");
    for (String l : classLines) {
      Matcher m = p.matcher(l);
      if (m.find()) {
        out.add(new String[] {m.group(1), m.group(2)});
      }
    }
    return out;
  }

  static boolean daoType(String type) {
    return type.matches(".*(Dao|DAO|Mapper|Repository|SqlMapClient\\w*)$");
  }

  /** 구성 요소 타입 짐작(금액·건수·일련번호는 long, 나머지 String) — 원본 VO·컬럼 타입으로 확정한다. */
  static String fieldType(String name) {
    return name.matches("(?i).*(amt|amount|balance|fee|cnt|count|seq|qty)$") ? "long" : "String";
  }

  /** 새 반환 타입: List → List&lt;행&gt;, Map → 응답 record, 원시·문자열은 그대로, VO 는 같은 이름 record. */
  static String newReturn(String old, Names n) {
    String raw = old.replaceAll("<.*", "");
    return switch (raw) {
      case "List", "ArrayList", "Collection" -> "List<" + n.row() + ">";
      case "Map", "HashMap", "LinkedHashMap" -> n.response();
      case "", "void" -> "void";
      case "String", "int", "long", "boolean", "Integer", "Long", "Boolean", "BigDecimal" -> raw;
      default -> raw.replaceFirst("(VO|Vo|DTO|Dto)$", "");
    };
  }

  static String cap(String s) {
    return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  static String low(String s) {
    return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
  }

  static String comment(String ko) {
    return "// " + Tr.t(ko);
  }
}
