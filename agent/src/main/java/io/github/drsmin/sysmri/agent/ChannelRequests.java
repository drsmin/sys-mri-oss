package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 채널 업그레이드 판정(D-047·052)에 쓰는 화면 요청 목록을 분석 그래프에서 뽑는다(D-053). 손으로 적던 요청 목록이 화면·핸들러를 빠뜨리지 않게 한다.
 *
 * <ul>
 *   <li>핸들러 메서드 노드의 {@code http.routes}(매핑 애노테이션·XML URL 매핑) — 경로 하나에 요청 하나. 메서드가 ANY 면 그 핸들러로 들어오는
 *       화면 엣지(ROUTES_TO)의 {@code route.method}(폼·Ajax·서브미션), 없으면 GET
 *   <li>파라미터는 핸들러 {@code http.params}({@code @RequestParam}·{@code getParameter}·폼 객체 setter 속성
 *       D-057), 값은 값 표(이름 → 값). 값 표에 없으면 빈 값으로 두고 알림
 *   <li>웹앱 루트에 바로 놓인 화면(XML 화면 정의·JSP)은 GET 그 경로, 화면이 읽는 정적 자원({@code web.resources})도 GET
 *   <li>없는 경로 하나(핸들러가 가장 많이 쓰는 확장자) — 404 가 같은지
 * </ul>
 *
 * <p>{@code WEB-INF} 아래 화면은 핸들러가 고르는 뷰로만 닿는다. 핸들러 노드의 {@code web.views}(뷰 리졸버로 푼 화면, D-055)로 어느 요청이
 * 그 화면을 그리는지 잇는다 — 요청 목록에 들어간 핸들러가 고르는 화면은 판정이 덮고({@link Result#views}), 건너뛴 핸들러만 고르는 화면·어떤 핸들러도
 * 고르지 않는 화면은 알림으로 남긴다.
 */
public final class ChannelRequests {

  /**
   * 요청 하나.
   *
   * @param name 판정 줄에 찍는 이름(경로에서, 겹치면 메서드를 붙임)
   * @param method GET·POST 등
   * @param path 앱 기준 경로(GET 이면 쿼리까지)
   * @param body POST 본문(form-urlencoded, 없으면 빈 값)
   * @param source 근거(노드 id 또는 화면 경로)
   */
  public record Request(String name, String method, String path, String body, String source) {}

  /**
   * @param requests 요청(핸들러 → 공개 화면 → 정적 자원 → 없는 경로 순)
   * @param notes 사람이 볼 것(값 없는 파라미터·건너뛴 경로·덮지 못한 뷰 화면)
   * @param views 뷰로만 닿는 화면 웹 경로 → 그 화면을 그리는 요청 이름(덮인 것만, 경로 순)
   */
  public record Result(
      List<Request> requests, List<String> notes, Map<String, List<String>> views) {}

  private ChannelRequests() {}

  /**
   * @param module 모듈 경로 접두(노드 위치가 이것으로 시작하는 것만, 빈 값이면 전부)
   * @param values 파라미터 이름 → 값(경로 변수 {@code {x}} 도 이 표에서)
   * @param charset 파라미터 인코딩(원본 채널이 읽는 인코딩)
   */
  public static Result of(
      CodeGraph graph, String module, Map<String, String> values, Charset charset) {
    String prefix = module == null || module.isBlank() ? "" : module.replaceAll("/+$", "") + "/";
    Collector c = new Collector(values, charset);
    Map<String, List<CodeEdge>> incoming = new HashMap<>();
    for (CodeEdge e : graph.edges()) {
      if (e.kind() == EdgeKind.ROUTES_TO) {
        incoming.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e);
      }
    }
    List<CodeNode> handlers =
        graph.nodes().values().stream()
            .filter(n -> n.attributes().containsKey("http.routes") && in(n, prefix))
            .sorted(Comparator.comparing(CodeNode::id))
            .toList();
    for (CodeNode h : handlers) {
      for (String route : split(h.attributes().get("http.routes"), "\n")) {
        c.handler(h, route, incoming.getOrDefault(h.id(), List.of()));
      }
    }
    c.out.sort(Comparator.comparing(Request::path).thenComparing(Request::method));
    c.out.forEach(r -> c.seen.add(r.method() + " " + r.path()));
    List<CodeNode> screens =
        graph.nodes().values().stream()
            .filter(n -> n.kind() == NodeKind.ENTRYPOINT && in(n, prefix))
            .filter(n -> n.attributes().containsKey("web.path"))
            .sorted(Comparator.comparing(n -> n.attributes().get("web.path")))
            .toList();
    screens.forEach(c::screen);
    for (CodeNode s : screens) {
      split(s.attributes().get("web.resources"), "\n").forEach(r -> c.get(r, s.id()));
    }
    c.out.add(new Request("not-found", "GET", "/sysmri-not-found" + c.ext(), "", "(없는 경로)"));
    List<Request> named = names(c.out);
    Map<String, List<String>> views = c.views(named);
    c.finish(handlers.isEmpty(), prefix, views.keySet());
    return new Result(named, c.notes, views);
  }

  /** 요청·알림을 모은다. */
  private static final class Collector {
    final Map<String, String> values;
    final Charset charset;
    final List<Request> out = new ArrayList<>();
    final List<String> notes = new ArrayList<>();
    final Set<String> missing = new TreeSet<>();
    final Map<String, Integer> exts = new LinkedHashMap<>();
    final Set<String> seen = new LinkedHashSet<>();
    final List<String> viewOnly = new ArrayList<>();
    final Map<String, List<String>> renders = new HashMap<>();
    final Set<String> skippedViews = new TreeSet<>();

    Collector(Map<String, String> values, Charset charset) {
      this.values = values;
      this.charset = charset;
    }

    void handler(CodeNode h, String route, List<CodeEdge> in) {
      String verb = route.substring(0, route.indexOf(' '));
      String pattern = route.substring(route.indexOf(' ') + 1);
      List<String> views = split(h.attributes().get("web.views"), "\n");
      if (pattern.contains("*")) {
        notes.add("와일드카드 경로는 건너뜀: " + route + " (" + h.id() + ")");
        skippedViews.addAll(views);
        return;
      }
      String path = pathVars(pattern, values);
      if (path == null) {
        notes.add("경로 변수 값이 값 표에 없어 건너뜀: " + route + " (" + h.id() + ")");
        skippedViews.addAll(views);
        return;
      }
      renders.put(h.id(), views);
      int dot = pattern.lastIndexOf('.');
      if (dot > pattern.lastIndexOf('/')) {
        exts.merge(pattern.substring(dot), 1, Integer::sum);
      }
      List<String> params = split(h.attributes().get("http.params"), ",");
      for (String m : verbs(verb, pattern, in)) {
        String query = form(params, values, charset, missing);
        boolean get = m.equals("GET") || m.equals("DELETE");
        String full = get && !query.isEmpty() ? path + "?" + query : path;
        out.add(new Request(null, m, full, get ? "" : query, h.id()));
      }
    }

    /** 웹 루트에 바로 놓인 화면은 GET 그 경로, WEB-INF·클래스패스 템플릿(D-057)은 뷰로만 닿는다(알림). */
    void screen(CodeNode s) {
      String web = s.attributes().get("web.path");
      if (web.startsWith("/WEB-INF/")
          || web.startsWith("/META-INF/")
          || web.startsWith("classpath:")) {
        viewOnly.add(web);
      } else {
        get(web, s.id());
      }
    }

    void get(String path, String source) {
      if (seen.add("GET " + path)) {
        out.add(new Request(null, "GET", path, "", source));
      }
    }

    String ext() {
      return exts.entrySet().stream()
          .max(Map.Entry.comparingByValue())
          .map(Map.Entry::getKey)
          .orElse("");
    }

    /** 뷰 화면 → 그 화면을 그리는 요청 이름(요청 근거 노드의 {@code web.views}). */
    Map<String, List<String>> views(List<Request> named) {
      Map<String, List<String>> out = new java.util.TreeMap<>();
      for (Request r : named) {
        for (String v : renders.getOrDefault(r.source(), List.of())) {
          if (viewOnly.contains(v)) {
            out.computeIfAbsent(v, k -> new ArrayList<>()).add(r.name());
          }
        }
      }
      return out;
    }

    void finish(boolean noHandlers, String prefix, Set<String> covered) {
      if (!missing.isEmpty()) {
        notes.add("값 표에 없어 빈 값으로 보낸 파라미터: " + String.join(", ", missing));
      }
      List<String> skipped = new ArrayList<>();
      List<String> orphan = new ArrayList<>();
      for (String v : viewOnly) {
        if (!covered.contains(v)) {
          (skippedViews.contains(v) ? skipped : orphan).add(v);
        }
      }
      if (!skipped.isEmpty()) {
        notes.add("그리는 핸들러를 건너뛰어 판정이 덮지 못한 뷰 화면(값 표에 경로 변수를 더한다): " + String.join(", ", skipped));
      }
      if (!orphan.isEmpty()) {
        notes.add(
            "어떤 핸들러도 뷰로 고르지 않는 WEB-INF 화면(직접 닿지 않음 — 죽은 화면이거나 include·동적 뷰 이름, 사람이 본다): "
                + String.join(", ", orphan));
      }
      if (noHandlers) {
        notes.add(
            "모듈 " + (prefix.isEmpty() ? "(전체)" : prefix) + " 에 HTTP 핸들러가 없다 — 분석 루트·모듈 경로를 확인");
      }
    }
  }

  /** 판정 스크립트가 읽는 TSV(이름·메서드·경로·본문). 머리 주석에 알림. */
  public static String tsv(Result r) {
    StringBuilder sb = new StringBuilder();
    sb.append("# sysmri channel-requests (D-053) — 이름\t메서드\t경로\t본문\n");
    r.notes().forEach(n -> sb.append("# ").append(n.replace('\n', ' ')).append('\n'));
    r.views()
        .forEach(
            (v, names) ->
                sb.append("# 뷰 ")
                    .append(v)
                    .append(" ← ")
                    .append(String.join(", ", names))
                    .append('\n'));
    for (Request q : r.requests()) {
      sb.append(q.name())
          .append('\t')
          .append(q.method())
          .append('\t')
          .append(q.path())
          .append('\t')
          .append(q.body())
          .append('\n');
    }
    return sb.toString();
  }

  private static boolean in(CodeNode n, String prefix) {
    return prefix.isEmpty() || (n.location() != null && n.location().startsWith(prefix));
  }

  /** ANY 면 이 경로로 들어오는 화면 엣지의 메서드들(없으면 GET). */
  private static List<String> verbs(String verb, String pattern, List<CodeEdge> in) {
    if (!verb.equals("ANY")) {
      return List.of(verb);
    }
    Set<String> m = new TreeSet<>();
    for (CodeEdge e : in) {
      String url = e.attributes().get("route.url");
      String method = e.attributes().get("route.method");
      if (method != null && (url == null || sameRoute(url, pattern))) {
        m.add(method);
      }
    }
    return m.isEmpty() ? List.of("GET") : List.copyOf(m);
  }

  private static boolean sameRoute(String url, String pattern) {
    return url.equals(pattern)
        || url.replaceFirst("\\.[A-Za-z0-9]+$", "").equals(pattern)
        || pattern.contains("{")
        || !url.startsWith("/") && pattern.endsWith("/" + url);
  }

  private static String pathVars(String pattern, Map<String, String> values) {
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile("\\{([^}/:]+)[^}]*}").matcher(pattern);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String v = values.get(m.group(1));
      if (v == null) {
        return null;
      }
      m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(v));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  private static String form(
      List<String> params, Map<String, String> values, Charset cs, Set<String> missing) {
    List<String> parts = new ArrayList<>();
    for (String p : params) {
      String v = values.get(p);
      if (v == null) {
        missing.add(p);
        v = "";
      }
      parts.add(URLEncoder.encode(p, cs) + "=" + URLEncoder.encode(v, cs));
    }
    return String.join("&", parts);
  }

  /** 경로 → 이름({@code /account/list.do} → {@code account-list}). 겹치면 메서드를 붙인다. */
  private static List<Request> names(List<Request> in) {
    Map<String, Integer> count = new HashMap<>();
    in.forEach(r -> count.merge(base(r), 1, Integer::sum));
    List<Request> out = new ArrayList<>();
    for (Request r : in) {
      String n = r.name() != null ? r.name() : base(r);
      if (r.name() == null && count.get(n) > 1) {
        n = n + "-" + r.method().toLowerCase(Locale.ROOT);
      }
      out.add(new Request(n, r.method(), r.path(), r.body(), r.source()));
    }
    return out;
  }

  private static String base(Request r) {
    if (r.name() != null) {
      return r.name();
    }
    String p = r.path();
    int q = p.indexOf('?');
    p = q < 0 ? p : p.substring(0, q);
    p = p.replaceFirst("\\.do$", "").replaceAll("^/+", "").replace('/', '-');
    return p.isEmpty() ? "root" : p;
  }

  private static List<String> split(String s, String sep) {
    if (s == null || s.isBlank()) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (String x : s.split(java.util.regex.Pattern.quote(sep))) {
      if (!x.isBlank()) {
        out.add(x.trim());
      }
    }
    return out;
  }
}
