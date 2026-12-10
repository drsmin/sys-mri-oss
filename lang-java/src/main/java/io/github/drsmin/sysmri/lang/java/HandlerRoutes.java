package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.WebModel.ViewResolver;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 핸들러 메서드가 받는 HTTP 경로·메서드·파라미터를 모아 노드 속성 {@code http.routes}(줄마다 "메서드 경로")·{@code http.params}(쉼표)로
 * 붙인다 — 채널 업그레이드 판정에 쓰는 화면 요청 목록을 그래프에서 뽑는 재료(D-053).
 */
final class HandlerRoutes {

  private final Map<String, Set<String>> routes = new LinkedHashMap<>();
  private final Map<String, String> modules = new LinkedHashMap<>();

  void add(String module, String methodId, List<String> verbs, String path) {
    modules.putIfAbsent(methodId, module);
    for (String v : verbs) {
      routes.computeIfAbsent(methodId, k -> new LinkedHashSet<>()).add(v + " " + path);
    }
  }

  /**
   * 매핑 애노테이션 → HTTP 메서드들. {@code @GetMapping} 은 GET, {@code @RequestMapping(method=…)} 은 그 값, 없으면
   * ANY.
   */
  static List<String> verbs(Map<String, List<String>> annotations, Set<String> mappings) {
    for (String a : mappings) {
      if (annotations.containsKey(a) && !a.equals("RequestMapping")) {
        return List.of(a.substring(0, a.length() - "Mapping".length()).toUpperCase(Locale.ROOT));
      }
    }
    List<String> declared = annotations.get("RequestMapping" + Annotations.METHOD);
    return declared == null || declared.isEmpty() ? List.of("ANY") : declared;
  }

  /** 모듈 → 화면 웹 경로(연결 뒤 처음 쓸 때 만든다). */
  private Map<String, Map<String, CodeNode>> screensByModule;

  /** 리졸버가 없는 모듈의 사슬: {@code forward:}·전체 경로 뷰 이름, 끝에 Boot Thymeleaf 기본. */
  static final List<ViewResolver> DEFAULT_CHAIN =
      List.of(new ViewResolver("", "", 0), new ViewResolver("classpath:/templates/", ".html", 0));

  /**
   * 핸들러가 고르는 뷰 이름 → 같은 모듈 화면 웹 경로(D-055). 리졸버를 사슬 순서로 대 보고 화면이 있는 첫 경로를 쓴다. 화면이 없는 뷰는 빼고(JSON 뷰 이름
   * 등), 타일즈 리졸버는 정의가 있으면 그 정의가 그리는 화면 전부(템플릿·속성), 없으면 다음 리졸버로 넘긴다(D-057). 그린 화면이 넣는 조각(JSP
   * include·Thymeleaf {@code th:replace}·레이아웃)도 따라가 더한다(D-058).
   *
   * @param chains 모듈 → 리졸버 사슬(없으면 {@link #DEFAULT_CHAIN})
   */
  List<String> views(
      String methodId,
      List<String> names,
      Map<String, List<ViewResolver>> chains,
      Map<String, TilesDefs> tiles,
      List<CodeNode> nodes) {
    String module = module(methodId);
    if (names.isEmpty() || module == null) {
      return List.of();
    }
    Map<String, CodeNode> screens = screens(nodes).getOrDefault(module, Map.of());
    List<ViewResolver> rs = chains.getOrDefault(module, DEFAULT_CHAIN);
    TilesDefs defs = tiles.get(module);
    List<String> out = new ArrayList<>();
    for (String v : names) {
      List<String> d = resolve(rs, v, defs, screens.keySet());
      if (d != null) {
        d.forEach(p -> include(p, rs, screens, out));
      }
    }
    return out;
  }

  private static List<String> resolve(
      List<ViewResolver> rs, String view, TilesDefs defs, Set<String> screens) {
    for (ViewResolver r : rs) {
      List<String> drawn = drawn(r, view, defs, screens);
      if (drawn != null) {
        return drawn;
      }
    }
    return null;
  }

  /** 화면 하나와 그 화면이 넣는 조각(재귀, 한 번씩). JSP 는 웹 경로 그대로, Thymeleaf 조각은 템플릿 이름이라 같은 사슬로 푼다. */
  private static void include(
      String path, List<ViewResolver> rs, Map<String, CodeNode> screens, List<String> out) {
    if (out.contains(path)) {
      return;
    }
    out.add(path);
    CodeNode n = screens.get(path);
    for (String inc : lines(n, "web.includes")) {
      if (screens.containsKey(inc)) {
        include(inc, rs, screens, out);
      }
    }
    for (String frag : lines(n, "web.fragments")) {
      List<String> d = resolve(rs, frag, null, screens.keySet());
      if (d != null) {
        d.forEach(p -> include(p, rs, screens, out));
      }
    }
  }

  private static List<String> lines(CodeNode n, String key) {
    String v = n == null ? null : n.attributes().get(key);
    return v == null || v.isEmpty() ? List.of() : List.of(v.split("\n"));
  }

  /** 리졸버 하나가 뷰를 맡으면 그리는 화면(맡지 않으면 null — 다음 리졸버). */
  private static List<String> drawn(
      ViewResolver r, String view, TilesDefs defs, Set<String> screens) {
    if (r.tiles()) {
      List<String> d = defs == null || view.startsWith("forward:") ? null : defs.resolve(view);
      return d == null ? null : d.stream().filter(screens::contains).toList();
    }
    String path = r.resolve(view);
    return screens.contains(path) ? List.of(path) : null;
  }

  private Map<String, Map<String, CodeNode>> screens(List<CodeNode> nodes) {
    if (screensByModule == null) {
      screensByModule = new HashMap<>();
      for (CodeNode n : nodes) {
        String web = n.attributes().get("web.path");
        if (web != null && n.location() != null) {
          screensByModule
              .computeIfAbsent(WebPaths.module(n.location()), k -> new HashMap<>())
              .putIfAbsent(web, n);
        }
      }
    }
    return screensByModule;
  }

  /** 거래 표 한 줄 → 노드 속성 {@code gateway.routes} 한 줄("tx.code=AC0101", 키 순, D-055). */
  static String routeLine(String attribute, String key, Map<String, String> extra) {
    Map<String, String> line = new TreeMap<>(extra);
    line.put(attribute, key);
    StringBuilder text = new StringBuilder();
    line.forEach((k, v) -> text.append(text.isEmpty() ? "" : " ").append(k).append('=').append(v));
    return text.toString();
  }

  /** 핸들러 메서드의 모듈(핸들러가 아니면 null). */
  String module(String methodId) {
    return modules.get(methodId);
  }

  /**
   * 핸들러면 속성을 더한 노드, 아니면 그대로.
   *
   * @param views 뷰 리졸버로 푼 화면 웹 경로({@code web.views}, 줄마다 하나, D-055)
   * @param forms 폼 객체 타입 → 바인딩 파라미터({@code http.params} 뒤에 붙이고 {@code http.forms} 로도 남긴다, D-057)
   * @param args 커스텀 인자 리졸버가 읽는 요청 값({@code http.params} 에 더한다)·리졸버({@code http.resolvers}, D-059)
   */
  CodeNode with(
      CodeNode n,
      MethodDecl m,
      List<String> views,
      Map<String, List<String>> forms,
      ArgResolvers.Applied args) {
    Set<String> r = routes.get(n.id());
    if (r == null) {
      return n;
    }
    Map<String, String> attrs = new TreeMap<>(n.attributes());
    attrs.put("http.routes", String.join("\n", r));
    Set<String> params = new LinkedHashSet<>(m == null ? List.of() : m.httpParams());
    params.addAll(args.params());
    forms.values().forEach(params::addAll);
    if (!args.resolvers().isEmpty()) {
      attrs.put("http.resolvers", String.join(",", args.resolvers()));
    }
    if (!params.isEmpty()) {
      attrs.put("http.params", String.join(",", params));
    }
    if (!forms.isEmpty()) {
      attrs.put("http.forms", String.join("\n", FormParams.lines(forms)));
    }
    if (!views.isEmpty()) {
      attrs.put("web.views", String.join("\n", views));
    }
    return new CodeNode(n.id(), n.kind(), n.language(), n.name(), n.location(), attrs);
  }
}
