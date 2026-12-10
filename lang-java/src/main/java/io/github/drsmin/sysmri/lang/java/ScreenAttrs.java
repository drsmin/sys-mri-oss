package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.lang.java.WebModel.Literal;
import io.github.drsmin.sysmri.lang.java.WebModel.UrlRef;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 화면 노드(JSP·XML 화면·Thymeleaf 템플릿) 속성. */
final class ScreenAttrs {

  private ScreenAttrs() {}

  /** 검색 문자열 {@code text.literals}, 정적 자원 {@code web.resources}({@code <script src>}, D-053). */
  static Map<String, String> of(List<UrlRef> urls, List<Literal> literals, List<String> resources) {
    Map<String, String> attrs = new TreeMap<>();
    String text = searchText(urls, literals);
    if (!text.isEmpty()) {
      attrs.put("text.literals", text);
    }
    if (!resources.isEmpty()) {
      attrs.put("web.resources", String.join("\n", resources));
    }
    return attrs;
  }

  /**
   * JSP·템플릿: 넣는 화면은 {@code web.includes}(JSP 웹 경로)·{@code web.fragments}(Thymeleaf 템플릿 이름, D-058).
   */
  static Map<String, String> of(
      List<UrlRef> urls,
      List<Literal> literals,
      List<String> resources,
      String engine,
      List<String> includes) {
    Map<String, String> attrs = of(urls, literals, resources);
    if (!includes.isEmpty()) {
      attrs.put(
          engine.equals("thymeleaf") ? "web.fragments" : "web.includes",
          String.join("\n", includes));
    }
    return attrs;
  }

  private static String searchText(List<UrlRef> urls, List<Literal> literals) {
    Set<String> values = new LinkedHashSet<>();
    urls.forEach(u -> values.add(u.url()));
    literals.forEach(l -> values.add(l.value()));
    return String.join("\n", values);
  }
}
