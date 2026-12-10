package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.java.WebModel.JspPage;
import io.github.drsmin.sysmri.lang.java.WebModel.Literal;
import io.github.drsmin.sysmri.lang.java.WebModel.Query;
import io.github.drsmin.sysmri.lang.java.WebModel.TableRef;
import io.github.drsmin.sysmri.lang.java.WebModel.UrlRef;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JSP 하나 → 화면(ENTRYPOINT) 재료(D-017): 폼 action·링크·jQuery Ajax URL, 스크립트·스크립틀릿 안 문자열 리터럴(거래코드 후보),
 * 스크립틀릿 JDBC SQL. 정규식으로 읽는다 — JSP 는 XML 이 아니고, 태그 속성 안에 {@code <c:url>} 이 들어간다.
 */
final class JspParser {

  private static final int F = Pattern.CASE_INSENSITIVE | Pattern.DOTALL;
  private static final Pattern SCRIPT = Pattern.compile("<script\\b[^>]*>(.*?)</script\\s*>", F);
  private static final Pattern SCRIPTLET = Pattern.compile("<%(?![@-])(.*?)%>", Pattern.DOTALL);
  private static final Pattern HIDDEN =
      Pattern.compile("<%--.*?--%>|<!--.*?-->|<%@.*?%>", Pattern.DOTALL);
  private static final Pattern TITLE = Pattern.compile("<title\\b[^>]*>(.*?)</title", F);
  private static final Pattern TAG = Pattern.compile("<([A-Za-z][\\w-]*)(?=[\\s/>])");
  private static final Set<String> NOT_ENTRY_TAGS = Set.of("script", "style", "link", "meta");
  private static final String Q = "(?:\"([^\"]*)\"|'([^']*)')";
  private static final List<Pattern> URLS =
      List.of(
          Pattern.compile("\\b(?:action|href)\\s*=\\s*" + Q, Pattern.CASE_INSENSITIVE),
          Pattern.compile("\\burl\\s*:\\s*" + Q),
          Pattern.compile("\\$\\.(?:post|get|getJSON|ajax)\\s*\\(\\s*" + Q),
          Pattern.compile("\\.load\\s*\\(\\s*" + Q),
          Pattern.compile("location\\.href\\s*=\\s*" + Q),
          Pattern.compile("window\\.open\\s*\\(\\s*" + Q));
  private static final Pattern SCRIPT_SRC =
      Pattern.compile("<script\\b[^>]*?\\bsrc\\s*=\\s*" + Q, Pattern.CASE_INSENSITIVE);
  private static final Pattern FORM_METHOD =
      Pattern.compile("\\bmethod\\s*=\\s*" + Q, Pattern.CASE_INSENSITIVE);
  private static final Pattern AJAX_TYPE =
      Pattern.compile("\\b(?:type|method)\\s*:\\s*" + Q, Pattern.CASE_INSENSITIVE);
  private static final Pattern C_URL = Pattern.compile("<c:url\\s+value\\s*=\\s*" + Q);
  private static final Pattern CONTEXT = Pattern.compile("^(?:\\$\\{[^}]*}|<%=.*?%>)");
  private static final Pattern QUOTED =
      Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"|'((?:[^'\\\\\\n]|\\\\.)*)'");
  private static final Pattern JDBC =
      Pattern.compile(
          "\\b(?:prepareStatement|prepareCall|executeQuery|executeUpdate|execute|addBatch)\\s*\\(\\s*\"");

  private JspParser() {}

  static JspPage parse(SourceFile file) {
    return parse(file, "jsp");
  }

  /** Thymeleaf 인라인 URL(대괄호 둘 안의 링크 식, 주석으로 감싼 것 포함) — 같은 길이의 따옴표 문자열로 바꿔 URL 패턴이 읽게 한다. */
  private static final Pattern TH_INLINE =
      Pattern.compile("(/\\*)?\\[\\[\\s*(@\\{[^}\\]\\n]*})\\s*]](\\*/)?");

  private static final String CLASSPATH_ROOT = "src/main/resources/";

  /**
   * Thymeleaf 템플릿인가(D-057): {@code .html} 중 {@code src/main/resources/templates/} 아래이거나 {@code th:}
   * 속성을 쓰는 것.
   */
  static boolean isThymeleaf(SourceFile file) {
    String path = file.path().toLowerCase(java.util.Locale.ROOT);
    if (!path.endsWith(".html") && !path.endsWith(".htm")) {
      return false;
    }
    return path.contains(CLASSPATH_ROOT + "templates/")
        || file.content().contains("xmlns:th=")
        || Pattern.compile("\\sth:[a-z]+\\s*=").matcher(file.content()).find();
  }

  /** Thymeleaf 템플릿. 클래스패스 아래면 웹 경로 대신 {@code classpath:/templates/…}(뷰 리졸버가 이 모양으로 푼다). */
  static JspPage parseTemplate(SourceFile file) {
    return parse(file, "thymeleaf");
  }

  private static JspPage parse(SourceFile file, String engine) {
    boolean tpl = engine.equals("thymeleaf");
    String text = tpl ? inlineUrls(file.content()) : file.content();
    int[] lines = XmlLite.lineStarts(text);
    String webPath = WebPaths.webPath(file.path());
    int cp = file.path().indexOf(CLASSPATH_ROOT);
    if (webPath == null && tpl && cp >= 0) {
      webPath = "classpath:/" + file.path().substring(cp + CLASSPATH_ROOT.length());
    }
    if (webPath == null) {
      webPath = "/" + file.path().substring(WebPaths.module(file.path()).length());
    }
    String visible = mask(text, HIDDEN);
    List<UrlRef> urls = urls(visible, lines);
    List<String> resources = resources(visible);
    urls.sort((a, b) -> Integer.compare(a.line(), b.line()));
    List<Literal> literals = new ArrayList<>();
    List<int[]> codeBlocks = blocks(visible, SCRIPT);
    codeBlocks.addAll(blocks(visible, SCRIPTLET));
    for (int[] b : codeBlocks) {
      Matcher m = QUOTED.matcher(visible).region(b[0], b[1]);
      while (m.find()) {
        literals.add(
            new Literal(
                m.group(1) != null ? m.group(1) : m.group(2), XmlLite.lineOf(lines, m.start())));
      }
    }
    literals.sort((a, b) -> Integer.compare(a.line(), b.line()));
    String body = mask(mask(visible, SCRIPT), SCRIPTLET);
    int entry = 1;
    String title = file.path().substring(file.path().lastIndexOf('/') + 1);
    Matcher t = TITLE.matcher(body);
    if (t.find()) {
      entry = XmlLite.lineOf(lines, t.start());
      title = text.substring(t.start(1), t.end(1)).trim();
    } else {
      Matcher tag = TAG.matcher(body);
      while (tag.find()) {
        if (!NOT_ENTRY_TAGS.contains(tag.group(1).toLowerCase(java.util.Locale.ROOT))) {
          entry = XmlLite.lineOf(lines, tag.start());
          break;
        }
      }
    }
    return new JspPage(
        file.path(),
        webPath,
        entry,
        title,
        urls,
        literals,
        queries(visible, lines, webPath),
        List.copyOf(resources),
        engine,
        ScreenIncludes.of(engine, text, webPath));
  }

  private static String inlineUrls(String text) {
    Matcher m = TH_INLINE.matcher(text);
    StringBuilder sb = new StringBuilder();
    int last = 0;
    while (m.find()) {
      sb.append(text, last, m.start());
      int open = m.start(2) - m.start();
      int close = m.end() - m.end(2);
      sb.append('"').append(" ".repeat(open - 1)).append(m.group(2));
      sb.append('"').append(" ".repeat(close - 1));
      last = m.end();
    }
    return sb.append(text.substring(last)).toString();
  }

  private static List<UrlRef> urls(String visible, int[] lines) {
    List<UrlRef> urls = new ArrayList<>();
    for (int i = 0; i < URLS.size(); i++) {
      Matcher m = URLS.get(i).matcher(visible);
      while (m.find()) {
        String url = normalize(m.group(1) != null ? m.group(1) : m.group(2));
        if (url != null) {
          urls.add(new UrlRef(url, XmlLite.lineOf(lines, m.start()), method(visible, i, m)));
        }
      }
    }
    return urls;
  }

  /** {@code <script src>} 중 앱 기준 경로({@code /} 로 시작, 컨텍스트 벗김) — 화면 요청 목록 재료(D-053). */
  private static List<String> resources(String visible) {
    List<String> resources = new ArrayList<>();
    Matcher src = SCRIPT_SRC.matcher(visible);
    while (src.find()) {
      String url = normalize(src.group(1) != null ? src.group(1) : src.group(2));
      if (url != null && url.startsWith("/") && !resources.contains(url)) {
        resources.add(url);
      }
    }
    return resources;
  }

  /**
   * URL 을 부르는 HTTP 메서드(대문자). 폼 action 은 그 {@code <form>} 태그의 {@code method}(없으면 GET), 링크·이동은 GET,
   * {@code $.post} 는 POST, {@code $.ajax}·{@code url:} 은 뒤따르는 {@code type}/{@code method}(없으면 GET).
   * 폼이 아닌 태그의 action 은 모른다(null).
   */
  private static String method(String text, int pattern, Matcher m) {
    String head = m.group().toLowerCase(java.util.Locale.ROOT);
    return switch (pattern) {
      case 0 -> head.startsWith("href") ? "GET" : formMethod(text, m);
      case 1 -> ajaxType(text, m);
      case 2 -> head.contains("post") ? "POST" : head.contains("ajax") ? null : "GET";
      default -> "GET";
    };
  }

  /** action 이 든 태그가 {@code <form>} 이면 그 {@code method}(없으면 GET), 아니면 모른다(null). */
  private static String formMethod(String text, Matcher m) {
    int open = text.lastIndexOf('<', m.start());
    if (open < 0 || !text.regionMatches(true, open, "<form", 0, 5)) {
      return null;
    }
    int close = text.indexOf('>', m.end());
    Matcher f = FORM_METHOD.matcher(text).region(open, close < 0 ? text.length() : close);
    return f.find() ? upper(f.group(1) != null ? f.group(1) : f.group(2)) : "GET";
  }

  /** {@code url:} 뒤 같은 객체 안의 {@code type}/{@code method}(없으면 jQuery 기본 GET). */
  private static String ajaxType(String text, Matcher m) {
    int end = Math.min(text.length(), m.end() + 400);
    int brace = text.indexOf('}', m.end());
    Matcher t = AJAX_TYPE.matcher(text).region(m.end(), brace < 0 ? end : Math.min(end, brace));
    return t.find() ? upper(t.group(1) != null ? t.group(1) : t.group(2)) : "GET";
  }

  private static String upper(String s) {
    return s.trim().toUpperCase(java.util.Locale.ROOT);
  }

  /** 스크립틀릿 JDBC 호출의 SQL 문자열(리터럴 이어 붙이기). 변수가 끼면 {@code ?} 로 둔다. */
  private static List<Query> queries(String visible, int[] lines, String webPath) {
    List<Query> out = new ArrayList<>();
    for (int[] b : blocks(visible, SCRIPTLET)) {
      Matcher m = JDBC.matcher(visible).region(b[0], b[1]);
      while (m.find()) {
        int quote = m.end() - 1;
        StringBuilder sql = new StringBuilder();
        int end = concat(visible, quote, b[1], sql);
        String text = sql.toString().replaceAll("\\s+", " ").trim();
        if (!looksLikeSql(text)) {
          continue;
        }
        SqlTables.Analysis a = SqlTables.analyze(text);
        String region = visible.substring(quote, end);
        List<TableRef> tables = new ArrayList<>();
        for (String t : a.reads()) {
          tables.add(table(a, t, false, tableLine(t, region, quote, lines, m)));
        }
        for (String t : a.writes()) {
          tables.add(table(a, t, true, tableLine(t, region, quote, lines, m)));
        }
        tables.sort(Comparator.comparingInt(TableRef::line));
        int n = out.size() + 1;
        out.add(
            new Query(
                "jspsql:" + webPath + "#" + n,
                null,
                XmlLite.lineOf(lines, lineStartOfCall(visible, m.start())),
                a.type(),
                text,
                a.parser(),
                tables,
                0,
                null,
                List.of(),
                List.of()));
      }
    }
    return out;
  }

  /** 테이블 이름이 SQL 문자열 안에서 처음 나오는 줄. 못 찾으면 호출 줄. */
  private static int tableLine(String name, String region, int base, int[] lines, Matcher call) {
    int at = SqlTables.find(region, name);
    return XmlLite.lineOf(lines, at < 0 ? call.start() : base + at);
  }

  private static TableRef table(SqlTables.Analysis a, String name, boolean write, int line) {
    return new TableRef(
        name,
        write ? EdgeKind.WRITES : EdgeKind.READS,
        line,
        SqlTables.crud(a.type(), write),
        a.columnsOf(name));
  }

  /** 호출 식이 시작하는 곳({@code conn.prepareStatement} 의 {@code conn}). 줄 계산에만 쓴다. */
  private static int lineStartOfCall(String text, int at) {
    int i = at;
    while (i > 0
        && (Character.isJavaIdentifierPart(text.charAt(i - 1)) || text.charAt(i - 1) == '.')) {
      i--;
    }
    return i;
  }

  /** {@code "a" + "b" + x + "c"} 를 읽어 붙인다. 끝 오프셋을 돌려준다. */
  private static int concat(String s, int i, int limit, StringBuilder out) {
    while (i < limit) {
      i = s.charAt(i) == '"' ? literal(s, i, limit, out) : expression(s, i, limit, out);
      int k = skipSpace(s, i, limit);
      if (k >= limit || s.charAt(k) != '+') {
        return i;
      }
      i = skipSpace(s, k + 1, limit);
    }
    return i;
  }

  /** {@code "..."} 하나를 읽어 붙인다(이스케이프는 다음 글자를 그대로). */
  private static int literal(String s, int quote, int limit, StringBuilder out) {
    int j = quote + 1;
    while (j < limit && s.charAt(j) != '"') {
      if (s.charAt(j) == '\\' && j + 1 < limit) {
        j++;
      }
      out.append(s.charAt(j));
      j++;
    }
    return j + 1;
  }

  /** 리터럴이 아닌 조각(변수·호출)은 {@code ?} 로 둔다. */
  private static int expression(String s, int i, int limit, StringBuilder out) {
    int j = i;
    while (j < limit && "+),".indexOf(s.charAt(j)) < 0) {
      j++;
    }
    if (!s.substring(i, j).isBlank()) {
      out.append(" ? ");
    }
    return j;
  }

  private static int skipSpace(String s, int i, int limit) {
    while (i < limit && Character.isWhitespace(s.charAt(i))) {
      i++;
    }
    return i;
  }

  private static boolean looksLikeSql(String text) {
    return text.matches(
        "(?is)^\\s*\\(?\\s*(select|insert|update|delete|merge|with|call|\\{\\s*call)\\b.*");
  }

  /** 컨텍스트 경로·{@code <c:url>} 를 벗긴 앱 기준 URL. 바깥 주소·동적 조합·빈 값이면 null. */
  static String normalize(String raw) {
    if (raw == null) {
      return null;
    }
    String url = thymeleafLink(raw.trim());
    Matcher c = C_URL.matcher(url);
    if (c.find()) {
      url = c.group(1) != null ? c.group(1) : c.group(2);
    }
    Matcher ctx = CONTEXT.matcher(url);
    while (ctx.find()) {
      url = url.substring(ctx.end());
      ctx = CONTEXT.matcher(url);
    }
    int cut = indexOfAny(url, "?#;");
    if (cut >= 0) {
      url = url.substring(0, cut);
    }
    if (url.isEmpty()
        || url.contains("${")
        || url.contains("<%")
        || url.contains("://")
        || url.startsWith("//")
        || url.toLowerCase(java.util.Locale.ROOT).startsWith("javascript:")) {
      return null;
    }
    return url;
  }

  /** Thymeleaf 링크 식 {@code @{/x(a=${b})}} → {@code /x}(D-057). 링크 식이 아니면 그대로. */
  private static String thymeleafLink(String url) {
    if (!url.startsWith("@{") || !url.endsWith("}")) {
      return url;
    }
    String inner = url.substring(2, url.length() - 1).trim();
    int args = inner.indexOf('(');
    inner = args >= 0 ? inner.substring(0, args) : inner;
    return inner.startsWith("~/") ? inner.substring(1) : inner;
  }

  private static int indexOfAny(String s, String chars) {
    for (int i = 0; i < s.length(); i++) {
      if (chars.indexOf(s.charAt(i)) >= 0) {
        return i;
      }
    }
    return -1;
  }

  private static List<int[]> blocks(String text, Pattern p) {
    List<int[]> out = new ArrayList<>();
    Matcher m = p.matcher(text);
    while (m.find()) {
      out.add(new int[] {m.start(1), m.end(1)});
    }
    return out;
  }

  /** 맞은 부분을 같은 길이 공백으로(줄바꿈은 남긴다). */
  static String mask(String text, Pattern p) {
    char[] chars = text.toCharArray();
    Matcher m = p.matcher(text);
    while (m.find()) {
      XmlFileParser.blank(chars, m.start(), m.end());
    }
    return new String(chars);
  }
}
