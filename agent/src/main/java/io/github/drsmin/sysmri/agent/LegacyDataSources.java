package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * 원본 모듈 Spring XML 의 데이터소스 빈을 읽는다(D-065): commons-dbcp·dbcp2(톰캣 내장판 포함) 빈의 속성(원문·자리표시자 푼 값), 그 밖의
 * 데이터소스 빈 클래스, JNDI 조회 이름. 자리표시자는 원본의 property-placeholder 가 가리키는 classpath 속성 파일로 푼다 — 못 풀면 값이
 * null 이다(추측하지 않는다).
 */
final class LegacyDataSources {

  static final Set<String> DBCP =
      Set.of(
          "org.apache.commons.dbcp.BasicDataSource",
          "org.apache.commons.dbcp2.BasicDataSource",
          "org.apache.tomcat.dbcp.dbcp.BasicDataSource",
          "org.apache.tomcat.dbcp.dbcp2.BasicDataSource");

  private static final String P_NS = "http://www.springframework.org/schema/p";
  private static final Pattern HOLDER = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}");

  /**
   * 원본 속성 하나.
   *
   * @param raw XML 에 적힌 그대로(자리표시자 포함)
   * @param value 자리표시자를 푼 값. 못 풀었으면 null
   * @param unresolved 못 푼 자리표시자 이름(풀었으면 빈 문자열)
   */
  record Prop(String raw, String value, String unresolved) {}

  /**
   * dbcp 빈 하나.
   *
   * @param file 모듈 리소스 폴더 기준 XML 경로
   * @param id 빈 id(없으면 빈 문자열)
   */
  record Bean(String file, String id, String type, Map<String, Prop> props) {

    String label() {
      String what = tomcat() ? " 자원 " : LegacyWas.isWas(type) ? " 데이터소스 " : " 빈 ";
      return file + what + (id.isEmpty() ? "(id 없음)" : id) + " (" + type + ")";
    }

    /** Tomcat context.xml·server.xml 자원(속성 이름이 dbcp 와 같다, {@code ${…}} 는 시스템 속성). */
    boolean tomcat() {
      return file.endsWith("context.xml") || file.endsWith("server.xml");
    }
  }

  /**
   * 데이터소스 JNDI 조회 하나(D-067): {@code jee:jndi-lookup}·{@code JndiObjectFactoryBean}.
   *
   * @param kind 조회 방식(예 {@code jee:jndi-lookup})
   * @param name jndi-name(원문·푼 값)
   * @param resourceRef 이름 앞에 {@code java:comp/env/} 를 붙여 찾는지(jee 기본 true, 팩터리 빈 기본 false)
   */
  record Jndi(String file, String id, String kind, Prop name, boolean resourceRef) {

    String label() {
      if (code()) {
        return file + " " + kind;
      }
      return file + " " + kind + " " + (id.isEmpty() ? "(id 없음)" : id);
    }

    /** 자바 코드가 직접 찾는지(D-071) — file 이 {@code …java:줄}. */
    boolean code() {
      return file.contains(".java:");
    }

    /** Spring 이 실제로 찾던 이름(resource-ref 면 {@code java:comp/env/} 를 붙인다). 못 풀었으면 null. */
    String lookupName() {
      String n = name.value() == null ? null : name.value().trim();
      if (n == null || n.isEmpty()) {
        return null;
      }
      return resourceRef && !n.contains(":") ? "java:comp/env/" + n : n;
    }
  }

  /**
   * @param dbcp commons-dbcp 계열 빈
   * @param others 그 밖의 데이터소스 빈 "파일 빈 id (클래스)"
   * @param jndi 데이터소스 JNDI 조회
   * @param resourceRefs web.xml {@code resource-ref} 데이터소스 이름(D-067)
   * @param container 원본 {@code META-INF/context.xml} 데이터소스 자원 — 빈 id 자리가 자원 이름, 속성은 풀 속성(D-067)
   * @param was JEUS·WebLogic 데이터소스 설정과 웹 모듈 이름 대응(D-071)
   */
  record Found(
      List<Bean> dbcp,
      List<String> others,
      List<Jndi> jndi,
      List<String> resourceRefs,
      List<Bean> container,
      LegacyWas.Read was) {

    Found(List<Bean> dbcp, List<String> others, List<Jndi> jndi) {
      this(dbcp, others, jndi, new ArrayList<>(), new ArrayList<>(), LegacyWas.Read.none());
    }
  }

  /** context.xml Resource 에서 풀 속성이 아닌 것. */
  private static final Set<String> RESOURCE_META =
      Set.of("name", "auth", "type", "factory", "description", "singleton", "closeMethod", "scope");

  private LegacyDataSources() {}

  /** 원본 모듈({@code src/main/resources} 아래 Spring XML)을 읽는다. 모듈이 없으면 빈 결과. */
  static Found read(Path legacyModule) throws IOException {
    return read(legacyModule, List.of());
  }

  /**
   * @param was 모듈 밖 WAS 설정 파일·폴더(D-072)
   */
  static Found read(Path legacyModule, List<Path> was) throws IOException {
    List<Bean> dbcp = new ArrayList<>();
    List<String> others = new ArrayList<>();
    List<Jndi> jndi = new ArrayList<>();
    if (legacyModule == null) {
      return new Found(dbcp, others, jndi);
    }
    Path res = legacyModule.resolve("src/main/resources").toAbsolutePath().normalize();
    List<Map.Entry<String, Element>> docs = new ArrayList<>();
    for (Path p : xml(res)) {
      Element root = parse(p);
      if (root != null && "beans".equals(local(root))) {
        docs.add(Map.entry(res.relativize(p).toString().replace('\\', '/'), root));
      }
    }
    Properties placeholders = new Properties();
    for (Map.Entry<String, Element> d : docs) {
      for (String loc : locations(d.getValue())) {
        load(res, loc, placeholders);
      }
    }
    Path webapp = legacyModule.resolve("src/main/webapp").toAbsolutePath().normalize();
    Found f =
        new Found(
            dbcp,
            others,
            jndi,
            new ArrayList<>(),
            new ArrayList<>(),
            LegacyWas.read(legacyModule, webapp, was));
    for (Map.Entry<String, Element> d : docs) {
      for (Element e : elements(d.getValue())) {
        classify(d.getKey(), e, placeholders, f);
      }
    }
    LegacyCodeJndi.read(legacyModule, f.jndi());
    webapp(webapp, f);
    return f;
  }

  /**
   * web.xml resource-ref 와 META-INF/context.xml 데이터소스 자원(D-067). 자원 값의 {@code ${…}} 는 WAS 시스템 속성이라
   * 풀지 않는다.
   */
  private static void webapp(Path webapp, Found into) {
    Element web = parse(webapp.resolve("WEB-INF/web.xml"));
    if (web != null) {
      for (Element ref : elements(web)) {
        if ("resource-ref".equals(local(ref)) && dataSourceType(text(ref, "res-type"))) {
          into.resourceRefs().add(text(ref, "res-ref-name"));
        }
      }
    }
    Element ctx = parse(webapp.resolve("META-INF/context.xml"));
    if (ctx == null) {
      return;
    }
    for (Element r : elements(ctx)) {
      if (!"Resource".equals(local(r)) || !dataSourceType(r.getAttribute("type"))) {
        continue;
      }
      into.container().add(resource("META-INF/context.xml", r));
    }
  }

  /** Tomcat {@code Resource} 하나를 풀 속성 빈으로(데이터소스가 아니면 null). 접속 값도 담지만 옮기지 않는다(LegacyPool). */
  static Bean resource(String file, Element r) {
    if (!dataSourceType(r.getAttribute("type"))) {
      return null;
    }
    Map<String, Prop> props = new LinkedHashMap<>();
    NamedNodeMap attrs = r.getAttributes();
    for (int i = 0; i < attrs.getLength(); i++) {
      Node a = attrs.item(i);
      if (!RESOURCE_META.contains(local(a))) {
        props.put(local(a), resolve(a.getNodeValue(), new Properties()));
      }
    }
    String factory = r.getAttribute("factory");
    return new Bean(
        file, r.getAttribute("name"), factory.isEmpty() ? "Tomcat 기본 풀" : factory, props);
  }

  private static boolean dataSourceType(String type) {
    return type.trim().endsWith("sql.DataSource");
  }

  static String text(Element parent, String child) {
    List<Element> c = children(parent, child);
    return c.isEmpty() ? "" : c.get(0).getTextContent().trim();
  }

  /** 요소 하나가 데이터소스면 종류대로 담는다. */
  private static void classify(String file, Element e, Properties placeholders, Found into) {
    String cls = e.getAttribute("class");
    String id = e.getAttribute("id");
    if ("jndi-lookup".equals(local(e))) {
      // jee 네임스페이스 resource-ref 기본값은 true
      Jndi j =
          new Jndi(
              file,
              id,
              "jee:jndi-lookup",
              resolve(e.getAttribute("jndi-name"), placeholders),
              !"false".equals(e.getAttribute("resource-ref").trim()));
      if (dataSource(j, e.getAttribute("expected-type") + e.getAttribute("proxy-interface"))) {
        into.jndi().add(j);
      }
    } else if (!"bean".equals(local(e)) || cls.isEmpty()) {
      return;
    } else if (DBCP.contains(cls)) {
      into.dbcp().add(new Bean(file, id, cls, props(e, placeholders)));
    } else if (cls.endsWith("JndiObjectFactoryBean")) {
      Map<String, Prop> p = props(e, placeholders);
      Prop name = p.getOrDefault("jndiName", new Prop("", "", ""));
      Jndi j =
          new Jndi(
              file, id, "JndiObjectFactoryBean", name, "true".equals(value(p.get("resourceRef"))));
      if (dataSource(j, value(p.get("expectedType")) + value(p.get("proxyInterface")))) {
        into.jndi().add(j);
      }
    } else if (cls.endsWith("DataSource") && !cls.contains("Transaction")) {
      into.others().add(file + " 빈 " + id + " (" + cls + ")");
    }
  }

  private static String value(Prop p) {
    return p == null || p.value() == null ? "" : p.value().trim();
  }

  /**
   * JNDI 조회가 데이터소스인지: 기대 타입이 DataSource 거나, 타입이 없으면 이름·id 로(jdbc/…, …DataSource, …DS). JMS 등은 뺀다.
   */
  static boolean dataSource(Jndi j, String expectedType) {
    if (!expectedType.isBlank()) {
      return expectedType.contains("DataSource");
    }
    return j.name().raw().contains("jdbc")
        || j.id().toLowerCase(java.util.Locale.ROOT).contains("datasource")
        || j.id().endsWith("DS")
        || j.name().raw().endsWith("DS");
  }

  /**
   * 빈의 {@code <property>}·{@code p:} 속성. 값은 value 속성, {@code <value>} 하나, 또는 {@code <list>} 의
   * 값들(줄바꿈으로 잇는다).
   */
  private static Map<String, Prop> props(Element bean, Properties placeholders) {
    Map<String, Prop> out = new LinkedHashMap<>();
    NamedNodeMap attrs = bean.getAttributes();
    for (int i = 0; i < attrs.getLength(); i++) {
      Node a = attrs.item(i);
      if (P_NS.equals(a.getNamespaceURI()) && !a.getLocalName().endsWith("-ref")) {
        out.put(a.getLocalName(), resolve(a.getNodeValue(), placeholders));
      }
    }
    for (Element p : children(bean, "property")) {
      String raw = p.hasAttribute("value") ? p.getAttribute("value") : nested(p);
      if (raw != null) {
        out.put(p.getAttribute("name"), resolve(raw, placeholders));
      }
    }
    return out;
  }

  private static String nested(Element property) {
    List<Element> value = children(property, "value");
    if (!value.isEmpty()) {
      return value.get(0).getTextContent().trim();
    }
    for (Element list : children(property, "list")) {
      List<String> vs =
          children(list, "value").stream().map(v -> v.getTextContent().trim()).toList();
      return String.join("\n", vs);
    }
    return null;
  }

  static Prop resolve(String raw, Properties placeholders) {
    String s = raw;
    for (int depth = 0; depth < 10; depth++) {
      Matcher m = HOLDER.matcher(s);
      if (!m.find()) {
        return new Prop(raw, s, "");
      }
      String v = placeholders.getProperty(m.group(1).trim(), m.group(2));
      if (v == null) {
        return new Prop(raw, null, m.group(1).trim());
      }
      s = s.substring(0, m.start()) + v + s.substring(m.end());
    }
    return new Prop(raw, null, raw);
  }

  /** property-placeholder·PlaceholderConfigurer 빈이 가리키는 속성 파일 위치. */
  private static List<String> locations(Element root) {
    List<String> out = new ArrayList<>();
    for (Element e : elements(root)) {
      if ("property-placeholder".equals(local(e))) {
        out.addAll(split(e.getAttribute("location")));
      } else if ("bean".equals(local(e))
          && e.getAttribute("class").endsWith("PlaceholderConfigurer")) {
        for (Element p : children(e, "property")) {
          String n = p.getAttribute("name");
          if (n.equals("location") || n.equals("locations")) {
            String v = p.hasAttribute("value") ? p.getAttribute("value") : nested(p);
            out.addAll(split(v == null ? "" : v));
          }
        }
      }
    }
    return out;
  }

  private static List<String> split(String s) {
    return Stream.of(s.split("[,\\n]")).map(String::trim).filter(x -> !x.isEmpty()).toList();
  }

  /** classpath(·classpath*·접두사 없음) 위치만 모듈 리소스에서 읽는다. file: 등은 배포 환경 것이라 읽지 않는다. */
  private static void load(Path res, String location, Properties into) throws IOException {
    String loc = location.replaceFirst("^classpath\\*?:", "");
    if (loc.contains(":") || loc.contains("${")) {
      return;
    }
    Path f = res.resolve(loc.startsWith("/") ? loc.substring(1) : loc).normalize();
    if (!f.startsWith(res) || !Files.isRegularFile(f)) {
      return;
    }
    Properties p = new Properties();
    try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
      p.load(r);
    } catch (java.nio.charset.MalformedInputException e) {
      try (Reader r = Files.newBufferedReader(f, StandardCharsets.ISO_8859_1)) {
        p.load(r);
      }
    }
    for (String k : p.stringPropertyNames()) {
      into.putIfAbsent(k, p.getProperty(k));
    }
  }

  static Element parse(Path p) {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setNamespaceAware(true);
      f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
      f.setExpandEntityReferences(false);
      return f.newDocumentBuilder().parse(p.toFile()).getDocumentElement();
    } catch (javax.xml.parsers.ParserConfigurationException
        | org.xml.sax.SAXException
        | IOException e) {
      return null; // Spring XML 이 아니거나 깨진 파일 — 데이터소스 찾기에서만 건너뛴다
    }
  }

  static String local(Node n) {
    return n.getLocalName() == null ? n.getNodeName() : n.getLocalName();
  }

  /** 문서 안 모든 요소(깊이 우선). */
  static List<Element> elements(Element root) {
    List<Element> out = new ArrayList<>();
    NodeList all = root.getElementsByTagNameNS("*", "*");
    for (int i = 0; i < all.getLength(); i++) {
      out.add((Element) all.item(i));
    }
    return out;
  }

  static List<Element> children(Element parent, String name) {
    List<Element> out = new ArrayList<>();
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e && (name == null || name.equals(local(e)))) {
        out.add(e);
      }
    }
    return out;
  }

  private static List<Path> xml(Path dir) throws IOException {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> s = Files.walk(dir)) {
      return s.filter(p -> p.toString().endsWith(".xml")).sorted().toList();
    }
  }
}
