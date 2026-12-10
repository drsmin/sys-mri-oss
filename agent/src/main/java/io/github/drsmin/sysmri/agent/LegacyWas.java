package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * 원본 모듈에 함께 있는 JEUS·WebLogic 데이터소스 설정을 읽는다(D-071).
 *
 * <ul>
 *   <li>웹 모듈 이름 대응: JEUS {@code WEB-INF/jeus-web-dd.xml} {@code res-ref/jndi-info}(ref-name →
 *       export-name), WebLogic {@code WEB-INF/weblogic.xml} {@code
 *       resource-description}(res-ref-name → jndi-name).
 *   <li>데이터소스: JEUS 7·8 {@code domain.xml}, JEUS 6 {@code JEUSMain.xml} 의 {@code
 *       data-source/database}(export-name, {@code connection-pool} 아래 풀 값), WebLogic JDBC 모듈 {@code
 *       *-jdbc.xml}(config.xml {@code jdbc-system-resource} 가 가리키는 파일 포함)의 {@code
 *       jdbc-connection-pool-params}.
 * </ul>
 *
 * <p>D-072: 모듈 밖 WAS 설정 파일·폴더({@code was.config}·{@code --was-config})도 같은 규칙으로 읽고, Tomcat {@code
 * server.xml} {@code GlobalNamingResources} 전역 자원과 {@code context.xml} {@code ResourceLink}(name →
 * global) 대응, JEUS {@code cluster-ds}(풀 값은 구성 데이터소스에 있다)도 본다. 모듈 밖 폴더에서는 루트 요소로 종류를 가린다.
 *
 * <p>접속 주소·계정·비밀번호(server-name·user·password·url·jdbc-driver-params·property)는 읽지 않는다 — 풀 값만 담는다.
 */
final class LegacyWas {

  static final String JEUS = "JEUS";
  static final String WEBLOGIC = "WebLogic";
  static final String TOMCAT_GLOBAL = "Tomcat 전역 자원";

  /** JEUS database 바로 아래에서 풀 쪽으로 볼 것(나머지는 접속 값·설명이라 담지 않는다). */
  private static final Set<String> JEUS_DB =
      Set.of(
          "auto-commit",
          "isolation-level",
          "stmt-query-timeout",
          "pool-destroy-timeout",
          "login-timeout");

  private static final Set<String> SKIP_DIRS =
      Set.of("target", "build", ".git", "node_modules", ".gradle", "out", "bin");

  /**
   * WAS 데이터소스 하나.
   *
   * @param bean 풀 속성 — id 자리가 첫 JNDI 이름, type 은 {@code JEUS 데이터소스}·{@code WebLogic JDBC 모듈}
   * @param names WAS 전역 JNDI 이름들(JEUS export-name, WebLogic jndi-name)
   * @param problem 풀 값을 옮길 수 없는 까닭(예 WebLogic 멀티 데이터소스). 없으면 빈 문자열
   */
  record Source(LegacyDataSources.Bean bean, List<String> names, String problem) {}

  /**
   * 웹 모듈의 이름 대응 하나.
   *
   * @param file {@code WEB-INF/jeus-web-dd.xml} 등
   * @param refName 앱이 쓰는 이름(resource-ref 이름, {@code java:comp/env/} 뒤)
   * @param global WAS 전역 이름
   * @param external 모듈 밖 WAS 설정에서 읽은 대응(D-072)
   */
  record Ref(String file, String refName, String global, boolean external) {

    Ref(String file, String refName, String global) {
      this(file, refName, global, false);
    }
  }

  /** 읽은 것. */
  record Read(List<Source> sources, List<Ref> refs) {

    static Read none() {
      return new Read(List.of(), List.of());
    }

    /** 앱 이름(ref) → 전역 이름. 대응이 없으면 null. 모듈 안 대응이 모듈 밖보다 먼저다. */
    Ref ref(String refName) {
      List<Ref> all = refs(refName);
      return all.isEmpty() ? null : all.get(0);
    }

    /** 앱 이름의 대응 모두(모듈 안 먼저). */
    List<Ref> refs(String refName) {
      return refs.stream()
          .filter(r -> r.refName().equals(refName))
          .sorted(java.util.Comparator.comparing(Ref::external))
          .toList();
    }

    /** 전역 이름이 같은 데이터소스(WebLogic 은 {@code .} 과 {@code /} 를 같게 본다). */
    List<Source> named(String global) {
      return sources.stream()
          .filter(s -> s.names().stream().anyMatch(n -> same(n, global, s.bean().type())))
          .toList();
    }

    /** 읽은 WAS 설정 파일들. */
    List<String> files() {
      return sources.stream().map(s -> s.bean().file()).distinct().toList();
    }
  }

  private LegacyWas() {}

  static boolean isWas(String type) {
    return type.startsWith(JEUS) || type.startsWith(WEBLOGIC);
  }

  private static boolean same(String name, String global, String type) {
    if (name.equals(global)) {
      return true;
    }
    return type.startsWith(WEBLOGIC) && name.replace('.', '/').equals(global.replace('.', '/'));
  }

  static Read read(Path legacyModule, Path webapp) throws IOException {
    return read(legacyModule, webapp, List.of());
  }

  /**
   * @param external 모듈 밖 WAS 설정 파일·폴더(D-072). 보이는 이름은 {@code 모듈 밖 <준 경로의 끝 두 단계>[/폴더 안 경로]} — 생성 설정
   *     주석에 작업 PC 의 절대 경로를 남기지 않는다
   */
  static Read read(Path legacyModule, Path webapp, List<Path> external) throws IOException {
    List<Ref> refs = new ArrayList<>();
    refs(webapp, refs);
    Scan scan = new Scan(new ArrayList<>(), refs, new LinkedHashMap<>());
    if (legacyModule != null) {
      Path root = legacyModule.toAbsolutePath().normalize();
      for (Path f : candidates(root, false)) {
        scan.file(root, f, root.relativize(f).toString().replace('\\', '/'), false);
      }
    }
    for (Path e : external) {
      Path abs = e.toAbsolutePath().normalize();
      String shown = shown(abs);
      if (Files.isDirectory(abs)) {
        for (Path f : candidates(abs, true)) {
          scan.file(abs, f, shown + "/" + abs.relativize(f).toString().replace('\\', '/'), true);
        }
      } else if (Files.isRegularFile(abs)) {
        scan.file(abs.getParent(), abs, shown, true);
      }
    }
    for (Map.Entry<Path, String> m : scan.jdbcModules().entrySet()) {
      Element doc = LegacyDataSources.parse(m.getKey());
      if (doc != null && local(doc).equals("jdbc-data-source")) {
        weblogic(m.getValue(), doc, scan.sources());
      }
    }
    return new Read(List.copyOf(scan.sources()), List.copyOf(refs));
  }

  /** 모듈 밖 경로의 보이는 이름: 끝 두 단계(예 {@code 모듈 밖 tomcat/conf}). */
  private static String shown(Path abs) {
    int n = abs.getNameCount();
    Path tail = n >= 2 ? abs.subpath(n - 2, n) : abs.getFileName();
    return "모듈 밖 " + (tail == null ? abs : tail).toString().replace('\\', '/');
  }

  /** 읽는 중인 것. jdbcModules 는 JDBC 모듈 파일 → 보이는 이름(config.xml 이 같은 파일을 가리켜도 한 번). */
  private record Scan(List<Source> sources, List<Ref> refs, Map<Path, String> jdbcModules) {

    /**
     * @param base 이 파일이 가리키는 다른 파일(WebLogic JDBC 모듈)을 받아 줄 경계 폴더
     * @param external 모듈 밖 — 웹 모듈 대응(jeus-web-dd·weblogic-web-app)·Tomcat context.xml 도 읽는다
     */
    void file(Path base, Path f, String shown, boolean external) {
      Element doc = LegacyDataSources.parse(f);
      if (doc == null) {
        return;
      }
      String name = local(doc);
      String ns = doc.getNamespaceURI() == null ? "" : doc.getNamespaceURI();
      switch (name) {
        case "jdbc-data-source" -> jdbcModules.putIfAbsent(f.normalize(), shown);
        case "domain" -> {
          if (ns.contains("weblogic")) {
            systemResources(base, f, shown, doc, jdbcModules);
          } else {
            jeus(shown, doc, sources);
          }
        }
        case "jeus-system" -> jeus(shown, doc, sources);
        case "Server" -> LegacyWasGlobal.tomcat(shown, doc, sources, refs, external);
        case "Context" -> {
          if (external) {
            LegacyWasGlobal.tomcat(shown, doc, sources, refs, true);
          }
        }
        case "jeus-web-dd", "weblogic-web-app" -> {
          if (external) {
            webRefs(shown, doc, refs, true);
          }
        }
        default -> {}
      }
    }
  }

  /** WebLogic config.xml 의 jdbc-system-resource 가 가리키는 JDBC 모듈 파일(config 폴더 기준). */
  private static void systemResources(
      Path root, Path config, String shown, Element doc, Map<Path, String> into) {
    for (Element r : LegacyDataSources.elements(doc)) {
      if (!local(r).equals("jdbc-system-resource")) {
        continue;
      }
      String file = LegacyDataSources.text(r, "descriptor-file-name");
      Path d = config.getParent().resolve(file).normalize();
      if (!file.isEmpty() && d.startsWith(root) && Files.isRegularFile(d)) {
        String dir = shown.contains("/") ? shown.substring(0, shown.lastIndexOf('/') + 1) : "";
        into.putIfAbsent(d, dir + file.replace('\\', '/'));
      }
    }
  }

  /** 모듈 WEB-INF jeus-web-dd.xml·weblogic.xml, META-INF/context.xml ResourceLink 의 이름 대응. */
  private static void refs(Path webapp, List<Ref> into) {
    for (String f : List.of("WEB-INF/jeus-web-dd.xml", "WEB-INF/weblogic.xml")) {
      Element doc = LegacyDataSources.parse(webapp.resolve(f));
      if (doc != null) {
        webRefs(f, doc, into, false);
      }
    }
    Element ctx = LegacyDataSources.parse(webapp.resolve("META-INF/context.xml"));
    if (ctx != null) {
      LegacyWasGlobal.links("META-INF/context.xml", ctx, into, false);
    }
  }

  private static void webRefs(String file, Element doc, List<Ref> into, boolean external) {
    for (Element e : LegacyDataSources.elements(doc)) {
      if (local(e).equals("jndi-info") && local(e.getParentNode()).equals("res-ref")) {
        add(into, file, text(e, "ref-name"), text(e, "export-name"), external);
      } else if (local(e).equals("resource-description")) {
        add(into, file, text(e, "res-ref-name"), text(e, "jndi-name"), external);
      }
    }
  }

  static void add(List<Ref> into, String file, String ref, String global, boolean external) {
    String r = ref.startsWith("java:comp/env/") ? ref.substring("java:comp/env/".length()) : ref;
    if (!r.isEmpty() && !global.isEmpty()) {
      into.add(new Ref(file, r, global, external));
    }
  }

  /** JEUS domain.xml·JEUSMain.xml 의 data-source/database 와 cluster-ds. */
  private static void jeus(String file, Element doc, List<Source> into) {
    Map<String, Source> byId = new LinkedHashMap<>();
    for (Element db : LegacyDataSources.elements(doc)) {
      if (!local(db).equals("database") || !local(db.getParentNode()).equals("data-source")) {
        continue;
      }
      String export = text(db, "export-name");
      String id = export.isEmpty() ? text(db, "data-source-id") : export;
      if (id.isEmpty()) {
        continue;
      }
      Map<String, LegacyDataSources.Prop> props = jeusProps(db);
      String version = local(doc).equals("jeus-system") ? "JEUS 6" : "JEUS";
      Source src =
          new Source(
              new LegacyDataSources.Bean(file, id, version + " 데이터소스", props), List.of(id), "");
      into.add(src);
      byId.putIfAbsent(text(db, "data-source-id"), src); // 클러스터 구성은 data-source-id 로 가리킨다
      byId.putIfAbsent(id, src);
    }
    for (Element c : LegacyDataSources.elements(doc)) {
      if (local(c).equals("cluster-ds")) {
        LegacyWasGlobal.cluster(file, c, byId, into);
      }
    }
  }

  /** WebLogic JDBC 모듈 하나. */
  private static void weblogic(String file, Element doc, List<Source> into) {
    List<String> names = new ArrayList<>();
    String problem = "";
    for (Element p : LegacyDataSources.children(doc, "jdbc-data-source-params")) {
      for (Element n : LegacyDataSources.children(p, "jndi-name")) {
        names.add(n.getTextContent().trim());
      }
      if (!text(p, "data-source-list").isEmpty()) {
        problem =
            "WebLogic 멀티 데이터소스(data-source-list "
                + text(p, "data-source-list")
                + ")라 풀 값이 구성 데이터소스마다 있다 — 운영에서 쓰던 것을 골라 맞춘다";
      }
    }
    if (names.isEmpty()) {
      return;
    }
    Map<String, LegacyDataSources.Prop> props = new LinkedHashMap<>();
    for (Element p : LegacyDataSources.children(doc, "jdbc-connection-pool-params")) {
      leaves(p, "", props);
    }
    into.add(
        new Source(
            new LegacyDataSources.Bean(file, names.get(0), "WebLogic JDBC 모듈", props),
            List.copyOf(names),
            problem));
  }

  /** JEUS database 하나의 풀 쪽 값(connection-pool 아래는 경로 이름). */
  private static Map<String, LegacyDataSources.Prop> jeusProps(Element db) {
    Map<String, LegacyDataSources.Prop> props = new LinkedHashMap<>();
    for (Element c : LegacyDataSources.children(db, null)) {
      if (JEUS_DB.contains(local(c))) {
        props.put(local(c), prop(c));
      } else if (local(c).equals("connection-pool")) {
        leaves(c, "", props);
      }
    }
    return props;
  }

  /** 잎 요소를 {@code 부모/잎} 경로 이름으로(connection-pool 기준). */
  private static void leaves(Element e, String path, Map<String, LegacyDataSources.Prop> into) {
    for (Element c : LegacyDataSources.children(e, null)) {
      String p = path.isEmpty() ? local(c) : path + "/" + local(c);
      if (LegacyDataSources.children(c, null).isEmpty()) {
        into.put(p, prop(c));
      } else {
        leaves(c, p, into);
      }
    }
  }

  /** WAS 설정 값의 {@code ${…}} 는 WAS 변수라 풀지 않는다(못 푼 값 = 검토). */
  private static LegacyDataSources.Prop prop(Element e) {
    return LegacyDataSources.resolve(e.getTextContent().trim(), new Properties());
  }

  private static String text(Element e, String child) {
    return LegacyDataSources.text(e, child);
  }

  private static String local(Node n) {
    return LegacyDataSources.local(n);
  }

  /** 이름으로 WAS 설정일 만한 파일만(매퍼 XML 등을 다 열지 않는다). */
  private static List<Path> candidates(Path root, boolean external) throws IOException {
    if (!Files.isDirectory(root)) {
      return List.of();
    }
    try (Stream<Path> s = Files.walk(root)) {
      return s.filter(Files::isRegularFile)
          .filter(p -> !skipped(root, p))
          .filter(
              p -> {
                String n = p.getFileName().toString();
                return n.equals("domain.xml")
                    || n.equals("JEUSMain.xml")
                    || n.equals("config.xml")
                    || n.endsWith("-jdbc.xml")
                    || n.equals("server.xml")
                    || (external
                        && (n.equals("context.xml")
                            || n.equals("jeus-web-dd.xml")
                            || n.equals("weblogic.xml")));
              })
          .sorted()
          .toList();
    }
  }

  private static boolean skipped(Path root, Path p) {
    for (Path part : root.relativize(p)) {
      if (SKIP_DIRS.contains(part.toString())) {
        return true;
      }
    }
    return false;
  }
}
