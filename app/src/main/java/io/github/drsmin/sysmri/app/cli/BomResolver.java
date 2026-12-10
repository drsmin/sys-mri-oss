package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.vuln.BomTable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * BOM 표 만들기(D-094). pom 을 받아 오는 곳({@link PomSource}: 사내 Maven 저장소 폴더·Maven Central 미러)에서 BOM 의 유효
 * 관리 버전 (부모 사슬·{@code import} 범위 BOM 포함)과 스타터의 전이 의존성(compile·runtime, optional·exclusion 제외)을 풀어
 * {@link BomTable} 줄로 낸다. Maven 해석의 부분 집합이다: 버전 충돌은 BOM 고정 → 가까운 쪽 순, 프로필·버전 범위는 보지 않는다.
 */
final class BomResolver {

  /** pom 원문을 내주는 곳. 없으면 빈 값. */
  @FunctionalInterface
  public interface PomSource {
    Optional<String> pom(String group, String artifact, String version) throws IOException;
  }

  /** 의존성 한 줄. */
  private record Dep(
      String group,
      String artifact,
      String version,
      String scope,
      boolean optional,
      Set<String> exclusions) {

    String ga() {
      return group + ":" + artifact;
    }
  }

  /**
   * 부모·import 를 다 푼 pom. {@code scopes} = dependencyManagement 가 정한 범위 — 범위 없이 적힌 의존성은 이것을
   * 따른다(Maven 규칙). 예: netty-parent 가 mockito-core 를 test 로 관리하고 netty-buffer 는 범위 없이 적는다.
   */
  private record Effective(
      Map<String, String> managed, Map<String, String> scopes, List<Dep> deps) {}

  private static final Pattern REF = Pattern.compile("\\$\\{([^}]+)}");
  private static final int MAX_DEPTH = 16;

  private final PomSource source;
  private final Map<String, Effective> cache = new HashMap<>();
  private final List<String> missing = new ArrayList<>();

  BomResolver(PomSource source) {
    this.source = source;
  }

  /** 못 받은 pom({@code g:a:v}, 받은 순서). */
  public List<String> missing() {
    return List.copyOf(new LinkedHashSet<>(missing));
  }

  /**
   * BOM 하나({@code g:a:v})의 줄들. 끌어옴은 BOM 이 고정하는 것 중 이름에 {@code -starter} 가 든 것 전부와 {@code from}
   * 좌표({@code Maven:g:a}, 시스템에 적힌 것)에 대해 푼다. BOM 이 고정하지 않는 좌표는 건너뛴다(버전을 모른다).
   */
  public BomTable resolve(String gav, Set<String> from, Map<String, String> meta)
      throws IOException {
    String[] p = gav.split(":");
    if (p.length != 3) {
      throw new IllegalArgumentException("BOM 은 group:artifact:version: " + gav);
    }
    String bom = BomTable.canonical("Maven:" + p[0] + ":" + p[1]);
    String[] q = bom.split(":");
    Effective e = effective(q[1], q[2], p[2], 0);
    if (e == null) {
      return BomTable.of(List.of(), List.of(), meta);
    }
    List<BomTable.Managed> managed = new ArrayList<>();
    e.managed().forEach((ga, v) -> managed.add(new BomTable.Managed(bom, p[2], "Maven:" + ga, v)));
    Set<String> roots = new LinkedHashSet<>();
    e.managed().keySet().stream()
        .filter(ga -> ga.substring(ga.indexOf(':') + 1).contains("-starter"))
        .forEach(ga -> roots.add("Maven:" + ga));
    roots.addAll(from);
    List<BomTable.Pull> pulls = new ArrayList<>();
    for (String root : roots) {
      String ga = root.substring("Maven:".length());
      String v = e.managed().get(ga);
      if (v == null) {
        continue;
      }
      closure(ga, v, e.managed())
          .forEach((t, tv) -> pulls.add(new BomTable.Pull(bom, p[2], root, "Maven:" + t, tv)));
    }
    return BomTable.of(managed, pulls, meta);
  }

  /** 넓이 우선 한 걸음: 좌표·버전·쌓인 exclusion·깊이. */
  private record Step(String ga, String version, Set<String> excluded, int depth) {}

  /** 좌표 하나에서 끌려오는 것 전부(넓이 우선 = 가까운 쪽 먼저). 버전은 BOM 고정이 앞선다. */
  private Map<String, String> closure(String ga, String version, Map<String, String> pinned)
      throws IOException {
    Map<String, String> out = new LinkedHashMap<>();
    Deque<Step> queue = new ArrayDeque<>();
    queue.add(new Step(ga, version, Set.of(), 0));
    Set<String> seen = new HashSet<>(Set.of(ga));
    while (!queue.isEmpty()) {
      Step s = queue.poll();
      String[] p = s.ga().split(":");
      Effective e = s.depth() >= MAX_DEPTH ? null : effective(p[0], p[1], s.version(), 0);
      if (e == null) {
        continue;
      }
      for (Dep d : e.deps()) {
        if (!follows(d, s.excluded()) || !seen.add(d.ga())) {
          continue;
        }
        String v = versionOf(d, pinned, e.managed());
        if (v == null) {
          continue;
        }
        out.put(d.ga(), v);
        Set<String> ex = new HashSet<>(s.excluded());
        ex.addAll(d.exclusions());
        queue.add(new Step(d.ga(), v, ex, s.depth() + 1));
      }
    }
    return out;
  }

  /** 실행 때 따라오는 의존성인가: compile·runtime 범위, optional 아님, 위에서 뺀 것 아님. */
  private static boolean follows(Dep d, Set<String> excluded) {
    boolean scope =
        d.scope().isEmpty() || d.scope().equals("compile") || d.scope().equals("runtime");
    return scope
        && !d.optional()
        && !excluded.contains(d.ga())
        && !excluded.contains(d.group() + ":*");
  }

  /** BOM 고정 → 적힌 버전 → 그 pom 의 관리 버전. 못 풀거나 범위 버전이면 null. */
  private static String versionOf(Dep d, Map<String, String> pinned, Map<String, String> own) {
    String v = pinned.getOrDefault(d.ga(), d.version());
    if (v == null || v.isEmpty() || v.contains("${")) {
      v = own.get(d.ga());
    }
    return v == null || v.contains("${") || v.startsWith("[") || v.startsWith("(") ? null : v;
  }

  /** 부모 사슬·import BOM 을 푼 관리 버전과 의존성. 못 받으면 null. */
  private Effective effective(String group, String artifact, String version, int depth)
      throws IOException {
    String gav = group + ":" + artifact + ":" + version;
    if (cache.containsKey(gav) || depth > MAX_DEPTH) {
      return cache.get(gav);
    }
    Optional<String> text = source.pom(group, artifact, version);
    if (text.isEmpty()) {
      missing.add(gav);
      cache.put(gav, null);
      return null;
    }
    Element root = parse(text.get(), gav).getDocumentElement();
    Map<String, String> props = new HashMap<>();
    Effective parent = parent(root, props, depth);
    String g = text(root, "groupId");
    props.put(
        "project.groupId", g != null ? g : props.getOrDefault("project.parent.groupId", group));
    props.put("project.version", version);
    props.put("project.artifactId", artifact);
    props.put("version", version);
    props.put("pom.version", version);
    Element pr = child(root, "properties");
    if (pr != null) {
      for (Element c : children(pr)) {
        props.put(c.getTagName(), c.getTextContent().strip());
      }
    }
    propsOf.put(gav, props);
    Map<String, String> scopes = new HashMap<>();
    Map<String, String> managed = managed(root, props, scopes, depth);
    List<Dep> deps = new ArrayList<>();
    if (parent != null) {
      parent.managed().forEach(managed::putIfAbsent);
      parent.scopes().forEach(scopes::putIfAbsent);
      deps.addAll(parent.deps());
    }
    Element ds = child(root, "dependencies");
    if (ds != null) {
      for (Element d : children(ds, "dependency")) {
        Dep dep = withManagedScope(dep(d, props), scopes);
        deps.removeIf(x -> x.ga().equals(dep.ga()));
        deps.add(dep);
      }
    }
    Effective e = new Effective(managed, scopes, deps);
    cache.put(gav, e);
    return e;
  }

  /** 부모 pom 을 풀고 그 속성을 물려받는다. 부모가 없으면 null. */
  private Effective parent(Element root, Map<String, String> props, int depth) throws IOException {
    Element pe = child(root, "parent");
    if (pe == null) {
      return null;
    }
    String pg = text(pe, "groupId");
    String pa = text(pe, "artifactId");
    String pv = text(pe, "version");
    if (pg == null || pa == null || pv == null) {
      return null;
    }
    Effective parent = effective(pg, pa, pv, depth + 1);
    props.putAll(parentProps(pg, pa, pv));
    props.put("project.parent.version", pv);
    props.put("project.parent.groupId", pg);
    return parent;
  }

  /** 범위 없이 적힌 의존성에 관리 범위를 입힌다. */
  private static Dep withManagedScope(Dep d, Map<String, String> scopes) {
    String s = scopes.get(d.ga());
    if (!d.scope().isEmpty() || s == null) {
      return d;
    }
    return new Dep(d.group(), d.artifact(), d.version(), s, d.optional(), d.exclusions());
  }

  /** 이 pom 의 dependencyManagement: 적힌 것 먼저, 그다음 import BOM 들(적힌 순). 관리 범위는 {@code scopes} 에 담는다. */
  private Map<String, String> managed(
      Element root, Map<String, String> props, Map<String, String> scopes, int depth)
      throws IOException {
    Map<String, String> managed = new LinkedHashMap<>();
    Element dm = child(root, "dependencyManagement");
    if (dm == null || child(dm, "dependencies") == null) {
      return managed;
    }
    List<Dep> imports = new ArrayList<>();
    for (Element d : children(child(dm, "dependencies"), "dependency")) {
      Dep dep = dep(d, props);
      if ("import".equals(dep.scope())) {
        imports.add(dep);
      } else {
        if (dep.version() != null) {
          managed.putIfAbsent(dep.ga(), dep.version());
        }
        if (!dep.scope().isEmpty()) {
          scopes.putIfAbsent(dep.ga(), dep.scope());
        }
      }
    }
    for (Dep i : imports) {
      Effective b =
          i.version() == null ? null : effective(i.group(), i.artifact(), i.version(), depth + 1);
      if (b != null) {
        b.managed().forEach(managed::putIfAbsent);
        b.scopes().forEach(scopes::putIfAbsent);
      }
    }
    return managed;
  }

  private final Map<String, Map<String, String>> propsOf = new HashMap<>();

  private Map<String, String> parentProps(String g, String a, String v) {
    return propsOf.getOrDefault(g + ":" + a + ":" + v, Map.of());
  }

  private static Dep dep(Element d, Map<String, String> props) {
    Set<String> ex = new HashSet<>();
    Element exs = child(d, "exclusions");
    if (exs != null) {
      for (Element x : children(exs, "exclusion")) {
        ex.add(
            interpolate(text(x, "groupId"), props)
                + ":"
                + interpolate(text(x, "artifactId"), props));
      }
    }
    String scope = interpolate(text(d, "scope"), props);
    return new Dep(
        interpolate(text(d, "groupId"), props),
        interpolate(text(d, "artifactId"), props),
        interpolate(text(d, "version"), props),
        scope == null ? "" : scope,
        "true".equals(interpolate(text(d, "optional"), props)),
        ex);
  }

  /** {@code ${x}} 를 속성으로(여러 번 겹친 것도). 못 풀면 그대로 둔다. */
  static String interpolate(String v, Map<String, String> props) {
    if (v == null) {
      return null;
    }
    String cur = v;
    for (int i = 0; i < 10 && cur.contains("${"); i++) {
      Matcher m = REF.matcher(cur);
      StringBuilder b = new StringBuilder();
      boolean changed = false;
      while (m.find()) {
        String r = props.get(m.group(1));
        changed |= r != null;
        m.appendReplacement(b, Matcher.quoteReplacement(r != null ? r : m.group()));
      }
      m.appendTail(b);
      if (!changed) {
        break;
      }
      cur = b.toString();
    }
    return cur.strip();
  }

  private static Document parse(String text, String gav) throws IOException {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setNamespaceAware(false);
      f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      f.setExpandEntityReferences(false);
      DocumentBuilder b = f.newDocumentBuilder();
      return b.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    } catch (ParserConfigurationException | SAXException e) {
      throw new IOException("pom 을 읽지 못함 " + gav + ": " + e.getMessage(), e);
    }
  }

  private static Element child(Element e, String name) {
    for (Element c : children(e)) {
      if (c.getTagName().equals(name)) {
        return c;
      }
    }
    return null;
  }

  private static String text(Element e, String name) {
    Element c = child(e, name);
    return c == null ? null : c.getTextContent().strip();
  }

  private static List<Element> children(Element e) {
    List<Element> out = new ArrayList<>();
    NodeList l = e.getChildNodes();
    for (int i = 0; i < l.getLength(); i++) {
      if (l.item(i).getNodeType() == Node.ELEMENT_NODE) {
        out.add((Element) l.item(i));
      }
    }
    return out;
  }

  private static List<Element> children(Element e, String name) {
    return children(e).stream().filter(c -> c.getTagName().equals(name)).toList();
  }
}
