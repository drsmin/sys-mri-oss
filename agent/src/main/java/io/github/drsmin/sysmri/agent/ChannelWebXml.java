package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * 채널 web.xml 에서 Boot 로 옮길 것(D-049): 루트·DispatcherServlet XML, 매핑, 그 밖의 서블릿·필터·리스너, 데이터소스
 * resource-ref, 인코딩 필터. 옮기지 못하는 항목은 {@link #skipped()}. 이름공간(javaee·jakartaee)은 가리지 않는다.
 */
final class ChannelWebXml {

  static final String DISPATCHER = "org.springframework.web.servlet.DispatcherServlet";
  private static final String ROOT_LISTENER =
      "org.springframework.web.context.ContextLoaderListener";
  private static final String ENCODING_FILTER =
      "org.springframework.web.filter.CharacterEncodingFilter";
  private static final Set<String> KNOWN =
      Set.of(
          "display-name",
          "description",
          "context-param",
          "listener",
          "servlet",
          "servlet-mapping",
          "filter",
          "filter-mapping",
          "resource-ref");

  record Servlet(
      String name, String cls, Map<String, String> params, List<String> urls, int load) {}

  record Filter(String name, String cls, Map<String, String> params, List<String> urls) {}

  private final List<String> rootXml = new ArrayList<>();
  private final List<String> dispatcherXml = new ArrayList<>();
  private final List<String> mappings = new ArrayList<>();
  private final List<Servlet> servlets = new ArrayList<>();
  private final List<Filter> filters = new ArrayList<>();
  private final List<String> listeners = new ArrayList<>();
  private final List<String> dataSources = new ArrayList<>();
  private final List<String> skipped = new ArrayList<>();
  private String dispatcherName;
  private String encoding;
  private boolean forceEncoding;

  private ChannelWebXml() {}

  static ChannelWebXml read(Path file) throws IOException {
    Element root;
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setNamespaceAware(true);
      f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
      f.setExpandEntityReferences(false);
      root = f.newDocumentBuilder().parse(file.toFile()).getDocumentElement();
    } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException e) {
      throw new IllegalArgumentException("web.xml 을 읽지 못했다: " + e.getMessage(), e);
    }
    ChannelWebXml w = new ChannelWebXml();
    w.rootContext(root);
    w.servlets(root);
    w.filters(root);
    w.resources(root);
    for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e && !KNOWN.contains(e.getLocalName())) {
        w.skipped.add(
            "web.xml <"
                + e.getLocalName()
                + "> 는 옮기지 않았다 — Boot 설정(server.servlet.*·ErrorPage 빈 등)으로 사람이 옮긴다");
      }
    }
    return w;
  }

  private void rootContext(Element root) {
    boolean rootListener = false;
    for (Element l : children(root, "listener")) {
      String c = text(l, "listener-class");
      if (ROOT_LISTENER.equals(c)) {
        rootListener = true;
      } else {
        listeners.add(c);
      }
    }
    if (!rootListener) {
      return;
    }
    for (Element p : children(root, "context-param")) {
      if ("contextConfigLocation".equals(text(p, "param-name"))) {
        rootXml.addAll(locations(text(p, "param-value")));
      }
    }
    if (rootXml.isEmpty()) {
      rootXml.add("/WEB-INF/applicationContext.xml");
    }
  }

  private void servlets(Element root) {
    Map<String, List<String>> urls = new LinkedHashMap<>();
    for (Element m : children(root, "servlet-mapping")) {
      urls.computeIfAbsent(text(m, "servlet-name"), k -> new ArrayList<>())
          .addAll(texts(m, "url-pattern"));
    }
    for (Element s : children(root, "servlet")) {
      String name = text(s, "servlet-name");
      String c = text(s, "servlet-class");
      Map<String, String> params = params(s);
      List<String> mine = urls.getOrDefault(name, List.of());
      if (DISPATCHER.equals(c) && dispatcherName == null) {
        dispatcherName = name;
        String loc = params.get("contextConfigLocation");
        dispatcherXml.addAll(
            loc == null ? List.of("/WEB-INF/" + name + "-servlet.xml") : locations(loc));
        mappings.addAll(mine);
      } else if (c == null) {
        skipped.add("web.xml servlet " + name + " (servlet-class 없음 — JSP 파일 서블릿 등)은 옮기지 않았다");
      } else {
        String load = text(s, "load-on-startup");
        if (DISPATCHER.equals(c)) {
          skipped.add(
              "web.xml 둘째 DispatcherServlet " + name + " 은 자기 XML 컨텍스트 없이 일반 서블릿으로 옮겼다 — 확인 필요");
        }
        servlets.add(
            new Servlet(name, c, params, mine, load == null ? -1 : Integer.parseInt(load.trim())));
      }
    }
  }

  private void filters(Element root) {
    Map<String, List<String>> urls = new LinkedHashMap<>();
    for (Element m : children(root, "filter-mapping")) {
      if (!texts(m, "servlet-name").isEmpty()) {
        skipped.add(
            "web.xml filter-mapping "
                + text(m, "filter-name")
                + " 의 servlet-name 매핑은 옮기지 않았다(url-pattern 만)");
      }
      urls.computeIfAbsent(text(m, "filter-name"), k -> new ArrayList<>())
          .addAll(texts(m, "url-pattern"));
    }
    for (Element f : children(root, "filter")) {
      String name = text(f, "filter-name");
      String c = text(f, "filter-class");
      Map<String, String> params = params(f);
      List<String> mine = urls.getOrDefault(name, List.of());
      if (ENCODING_FILTER.equals(c) && mine.contains("/*")) {
        encoding = params.getOrDefault("encoding", "UTF-8");
        forceEncoding = Boolean.parseBoolean(params.getOrDefault("forceEncoding", "false"));
      } else {
        filters.add(new Filter(name, c, params, mine));
      }
    }
  }

  private void resources(Element root) {
    for (Element r : children(root, "resource-ref")) {
      String type = text(r, "res-type");
      if ("javax.sql.DataSource".equals(type) || "jakarta.sql.DataSource".equals(type)) {
        dataSources.add(text(r, "res-ref-name"));
      } else {
        skipped.add("web.xml resource-ref " + text(r, "res-ref-name") + " (" + type + ")는 옮기지 않았다");
      }
    }
  }

  List<String> rootXml() {
    return List.copyOf(rootXml);
  }

  /** DispatcherServlet 이름. 없으면 null. */
  String dispatcherName() {
    return dispatcherName;
  }

  List<String> dispatcherXml() {
    return List.copyOf(dispatcherXml);
  }

  List<String> mappings() {
    return List.copyOf(mappings);
  }

  List<Servlet> servlets() {
    return List.copyOf(servlets);
  }

  List<Filter> filters() {
    return List.copyOf(filters);
  }

  List<String> listeners() {
    return List.copyOf(listeners);
  }

  List<String> dataSources() {
    return List.copyOf(dataSources);
  }

  /** {@code /*} 에 걸린 CharacterEncodingFilter 의 인코딩. 없으면 null. */
  String encoding() {
    return encoding;
  }

  boolean forceEncoding() {
    return forceEncoding;
  }

  List<String> skipped() {
    return List.copyOf(skipped);
  }

  private static List<String> locations(String v) {
    List<String> out = new ArrayList<>();
    for (String s : v.split("[,;\\s]+")) {
      if (!s.isBlank()) {
        out.add(s.strip());
      }
    }
    return out;
  }

  private static List<Element> children(Element parent, String local) {
    List<Element> out = new ArrayList<>();
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e && local.equals(e.getLocalName())) {
        out.add(e);
      }
    }
    return out;
  }

  private static String text(Element parent, String local) {
    List<Element> c = children(parent, local);
    return c.isEmpty() ? null : c.get(0).getTextContent().strip();
  }

  private static List<String> texts(Element parent, String local) {
    return children(parent, local).stream().map(e -> e.getTextContent().strip()).toList();
  }

  private static Map<String, String> params(Element parent) {
    Map<String, String> m = new LinkedHashMap<>();
    for (Element p : children(parent, "init-param")) {
      m.put(text(p, "param-name"), text(p, "param-value"));
    }
    return m;
  }
}
