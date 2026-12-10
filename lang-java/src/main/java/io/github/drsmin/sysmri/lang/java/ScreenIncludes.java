package io.github.drsmin.sysmri.lang.java;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 화면이 넣는 다른 화면(D-058). JSP 는 {@code <%@ include file>}·{@code <jsp:include page>}·{@code <c:import
 * url>} 을 웹 경로로(상대 경로는 이 화면 폴더 기준), Thymeleaf 는 {@code th:replace}·{@code th:insert}·{@code
 * th:include}·레이아웃 방언 {@code layout:decorate} 의 템플릿 이름을 그대로 남긴다 — 템플릿 이름은 뷰 이름처럼 리졸버로 풀어야 화면이 된다.
 * 식({@code ${…}}·덧셈)으로 정한 이름은 모른다.
 */
final class ScreenIncludes {

  private static final String Q = "(?:\"([^\"]*)\"|'([^']*)')";
  private static final Pattern JSP =
      Pattern.compile(
          "<%@\\s*include\\s+file\\s*=\\s*"
              + Q
              + "|<jsp:(?:include\\s+page|directive\\.include\\s+file)\\s*=\\s*"
              + Q
              + "|<c:import\\s+url\\s*=\\s*"
              + Q,
          Pattern.CASE_INSENSITIVE);
  private static final Pattern COMMENT = Pattern.compile("<%--.*?--%>|<!--.*?-->", Pattern.DOTALL);
  private static final Pattern TH =
      Pattern.compile(
          "\\s(?:data-)?(?:th[:-](?:replace|insert|include|substituteby)"
              + "|layout[:-](?:decorate|decorator|replace|insert|include))\\s*=\\s*"
              + Q);

  private static final Pattern LITERAL_SUM = Pattern.compile("'([^']*)'\\s*(?:\\+\\s*|$)");

  private ScreenIncludes() {}

  /** 엔진에 맞춰: JSP 는 웹 경로, Thymeleaf 는 템플릿 이름. */
  static List<String> of(String engine, String text, String webPath) {
    return engine.equals("thymeleaf") ? thymeleaf(text) : jsp(text, webPath);
  }

  /** JSP 가 넣는 화면의 웹 경로(원문 순서, 중복 없음). */
  static List<String> jsp(String text, String webPath) {
    List<String> out = new ArrayList<>();
    Matcher m = JSP.matcher(JspParser.mask(text, COMMENT));
    while (m.find()) {
      String v = first(m);
      if (v == null || v.contains("${") || v.contains("<%") || v.contains("://")) {
        continue;
      }
      int q = v.indexOf('?');
      String path = (q < 0 ? v : v.substring(0, q)).strip();
      if (path.isEmpty()) {
        continue;
      }
      if (!path.startsWith("/")) {
        path = webPath.substring(0, webPath.lastIndexOf('/') + 1) + path;
      }
      path = normalize(path);
      if (!out.contains(path)) {
        out.add(path);
      }
    }
    return out;
  }

  /**
   * Thymeleaf 가 넣는 템플릿 이름(원문 순서, 중복 없음). 같은 파일 조각({@code ~{:: x}}·{@code this})은 뺀다. 식은 판정 가능한
   * 것만(D-059): 조각 식 여럿(삼항 두 갈래 {@code ${c} ? ~{a} : ~{b}}), 템플릿 이름 자리의 리터럴 덧셈 {@code 'fragments/' +
   * 'nav'}·리터럴 치환 {@code |fragments/nav|}·두 갈래가 리터럴인 삼항. 변수가 끼면 모른다.
   */
  static List<String> thymeleaf(String text) {
    List<String> out = new ArrayList<>();
    Matcher m = TH.matcher(JspParser.mask(text, COMMENT));
    while (m.find()) {
      String v = first(m);
      List<String> exprs = fragmentExprs(v);
      if (exprs.isEmpty() && !v.contains("${") && !v.contains("?")) {
        exprs.add(v);
      }
      for (String x : exprs) {
        for (String name : templateNames(x)) {
          if (!out.contains(name)) {
            out.add(name);
          }
        }
      }
    }
    return out;
  }

  /** {@code ~{…}} 안쪽들(중괄호 짝을 맞춘다 — {@code ~{${c} ? 'a' : 'b'}} 의 {@code ${c}}). */
  private static List<String> fragmentExprs(String v) {
    List<String> out = new ArrayList<>();
    for (int i = v.indexOf("~{"); i >= 0; i = v.indexOf("~{", i + 1)) {
      int depth = 0;
      for (int j = i + 1; j < v.length(); j++) {
        char c = v.charAt(j);
        depth += c == '{' ? 1 : c == '}' ? -1 : 0;
        if (depth == 0) {
          out.add(v.substring(i + 2, j).strip());
          i = j;
          break;
        }
      }
    }
    return out;
  }

  /** {@code fragments/header :: nav} → {@code fragments/header}. 같은 파일·변수가 낀 식이면 빈 목록. */
  private static List<String> templateNames(String expr) {
    int sep = expr.indexOf("::");
    String name = (sep < 0 ? expr : expr.substring(0, sep)).strip();
    int q = outsideQuotes(name, '?');
    int colon = q < 0 ? -1 : outsideQuotes(name.substring(q + 1), ':');
    List<String> alts =
        colon < 0
            ? List.of(name)
            : List.of(name.substring(q + 1, q + 1 + colon), name.substring(q + 2 + colon));
    List<String> out = new ArrayList<>();
    for (String alt : alts) {
      String folded = fold(alt.strip(), colon >= 0);
      if (folded == null) {
        return List.of();
      }
      out.add(folded);
    }
    return out;
  }

  /** 템플릿 이름 하나: 리터럴 덧셈·리터럴 치환·맨 이름(삼항 갈래는 리터럴만). 식·같은 파일이면 null. */
  private static String fold(String name, boolean quotedOnly) {
    if (name.length() >= 2 && name.startsWith("|") && name.endsWith("|")) {
      name = name.substring(1, name.length() - 1);
      return name.contains("${") || name.contains("*{") ? null : plain(name);
    }
    if (name.startsWith("'")) {
      StringBuilder b = new StringBuilder();
      Matcher lit = LITERAL_SUM.matcher(name);
      int at = 0;
      while (lit.find() && lit.start() == at) {
        b.append(lit.group(1));
        at = lit.end();
      }
      return at == name.length() ? plain(b.toString()) : null;
    }
    return quotedOnly ? null : plain(name);
  }

  private static String plain(String name) {
    if (name.isEmpty() || name.equals("this") || name.matches(".*[\\s+$*#@{}()'\"?|].*")) {
      return null;
    }
    return name;
  }

  private static int outsideQuotes(String s, char target) {
    boolean quoted = false;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\'') {
        quoted = !quoted;
      } else if (c == target && !quoted) {
        return i;
      }
    }
    return -1;
  }

  private static String first(Matcher m) {
    for (int g = 1; g <= m.groupCount(); g++) {
      if (m.group(g) != null) {
        return m.group(g);
      }
    }
    return null;
  }

  /** {@code /a/b/../c.jsp} → {@code /a/c.jsp}. */
  private static String normalize(String path) {
    List<String> parts = new ArrayList<>();
    for (String p : path.split("/")) {
      if (p.isEmpty() || p.equals(".")) {
        continue;
      }
      if (p.equals("..")) {
        if (!parts.isEmpty()) {
          parts.remove(parts.size() - 1);
        }
      } else {
        parts.add(p);
      }
    }
    return "/" + String.join("/", parts);
  }
}
