package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 남는 채널의 Spring Boot 3 업그레이드 손 보정(D-047 ②③④)을 명령 하나로(D-049, {@code sysmri channel-upgrade}). 입력은
 * OpenRewrite {@code UpgradeSpringBoot_3_4}(①, jakarta·Spring 6)를 돌린 채널 모듈이고, 출력은 그 사본을 Boot 앱으로 바꾼
 * 폴더다.
 *
 * <ul>
 *   <li>② 빌드: 원본 pom 의 좌표 그대로 Boot parent·war·starter-web, JSP 가 있으면 Jasper, JSTL taglib 을 쓰면 JSTL
 *       3(jakarta), JNDI 데이터소스가 있으면 HikariCP. Spring·서블릿·JSTL·Jackson 은 Boot 가 관리하는 판으로, 그 밖의 원본
 *       의존성은 그대로.
 *   <li>③ 진입: web.xml 을 지우고 실행 클래스 하나 — DispatcherServlet·루트 컨텍스트 XML 은 {@code @ImportResource}(빈
 *       구성 그대로), XML 이 MVC 를 켜면({@code annotation-driven}) Boot MVC 자동 구성은 끈다, DispatcherServlet 매핑
 *       그대로, 그 밖의 서블릿·필터·리스너는 등록 빈, {@code resource-ref} 데이터소스는 내장 Tomcat naming(설정 {@code
 *       jndi.<이름>.url}). 웹 루트에 정적 파일이 있고 매핑이 {@code /} 가 아니면 기본 서블릿을 켠다.
 *   <li>④ 응답 보정: Jackson 을 쓰는 채널의 {@code <mvc:annotation-driven/>} 에 {@code
 *       application/json;charset=UTF-8} 변환기 — Spring 5.2+ 는 charset 을 떼어 응답 헤더가 달라진다.
 * </ul>
 *
 * 옮기지 못한 web.xml 항목(오류 페이지·보안 제약 등)과 OpenRewrite 가 남긴 {@code javax.servlet} 은 보고서·{@value #NOTES} 에
 * 적는다. 판정(⑤ 전후 응답 차등)은 {@code docs/verification/channel-boot3/compare.sh}.
 */
public final class ChannelUpgrade {

  /** 출력 폴더에 쓰는 안내 파일. */
  public static final String NOTES = "SYSMRI-UPGRADE.md";

  static final String DEFAULT_BOOT = "3.4.5";
  private static final Pattern PACKAGE = Pattern.compile("(?m)^package\\s+([\\w.]+)\\s*;");
  private static final Pattern ANNOTATION_DRIVEN =
      Pattern.compile("<(\\w+):annotation-driven\\s*/>");
  private static final Pattern JSTL = Pattern.compile("uri=\"http://java\\.sun\\.com/jsp/jstl/");
  private static final Pattern JAVAX_SERVLET = Pattern.compile("javax\\.servlet\\.");

  private ChannelUpgrade() {}

  /**
   * 결과.
   *
   * @param out 출력 폴더
   * @param application 실행 클래스 FQCN
   * @param imported {@code @ImportResource} 한 XML
   * @param mappings DispatcherServlet 매핑
   * @param jndi 내장 Tomcat 에 등록한 JNDI 데이터소스 이름
   * @param jsonCharset JSON charset 보정을 넣은 XML(프로젝트 기준)
   * @param notes 사람이 볼 것(옮기지 못한 항목·남은 javax 등)
   */
  public record Result(
      Path out,
      String application,
      List<String> imported,
      List<String> mappings,
      List<String> jndi,
      List<String> jsonCharset,
      List<String> notes) {

    public Result {
      imported = List.copyOf(imported);
      mappings = List.copyOf(mappings);
      jndi = List.copyOf(jndi);
      jsonCharset = List.copyOf(jsonCharset);
      notes = List.copyOf(notes);
    }
  }

  /**
   * @param module OpenRewrite 를 돌린 채널 모듈(pom.xml·src/main/webapp/WEB-INF/web.xml)
   * @param out 출력 폴더(없거나 비어 있어야 한다)
   * @param boot Spring Boot 버전(null 이면 {@value #DEFAULT_BOOT})
   * @param pkg 실행 클래스 패키지(null 이면 원본 Java 패키지들의 공통 상위 + {@code .boot})
   */
  public static Result upgrade(Path module, Path out, String boot, String pkg) throws IOException {
    ChannelWebXml web = inputs(module, out);
    copy(module, out);
    Files.delete(out.resolve(WEB_XML));
    ChannelBootFiles.Pom original =
        ChannelBootFiles.readPom(
            Files.readString(module.resolve("pom.xml"), StandardCharsets.UTF_8));
    List<String> notes = new ArrayList<>(web.skipped());
    javaxLeft(out, notes);
    viewEngines(out, notes);
    List<String> imported = new ArrayList<>(web.rootXml());
    imported.addAll(web.dispatcherXml());
    XmlFix fix = fixXml(out, imported, original.jackson(), notes);

    String base = pkg != null ? pkg : basePackage(module.resolve("src/main/java")) + ".boot";
    String cls = ProjectAssembly.className(original.artifactId()) + "Application";
    Path webapp = out.resolve("src/main/webapp");
    boolean jsp = any(webapp, p -> p.toString().endsWith(".jsp"));
    boolean jstl = jsp && anyText(webapp, ".jsp", JSTL);
    boolean defaultServlet =
        !web.mappings().contains("/")
            && any(
                webapp,
                p -> !webapp.relativize(p).toString().replace('\\', '/').startsWith("WEB-INF/"));
    write(
        out,
        "pom.xml",
        ChannelBootFiles.pom(
            original, boot == null ? DEFAULT_BOOT : boot, jsp, jstl, !web.dataSources().isEmpty()));
    write(
        out,
        "src/main/java/" + base.replace('.', '/') + "/" + cls + ".java",
        ChannelBootApp.source(base, cls, web, imported, fix.mvc()));
    Path context = webapp.resolve("META-INF/context.xml");
    if (!web.dataSources().isEmpty()) {
      if (Files.exists(context)) {
        notes.add(
            "원본 META-INF/context.xml 이 있어 외부 WAS JNDI 자원(D-056)을 쓰지 않았다 — "
                + web.dataSources()
                + " 를 그 파일에 둔다");
      } else {
        write(
            out,
            "src/main/webapp/META-INF/context.xml",
            ChannelBootFiles.contextXml(web.dataSources()));
      }
    }
    Path props = out.resolve("src/main/resources/application.properties");
    String before =
        Files.isRegularFile(props) ? Files.readString(props, StandardCharsets.UTF_8) : "";
    write(
        out,
        "src/main/resources/application.properties",
        before + ChannelBootFiles.properties(web, defaultServlet));
    Result r =
        new Result(
            out, base + "." + cls, imported, web.mappings(), web.dataSources(), fix.fixed(), notes);
    write(out, NOTES, ChannelBootFiles.notes(r, original, jsp, jstl, defaultServlet, fix.mvc()));
    return r;
  }

  private static final String WEB_XML = "src/main/webapp/WEB-INF/web.xml";

  /** 입력 확인 + web.xml 읽기. */
  private static ChannelWebXml inputs(Path module, Path out) throws IOException {
    if (!Files.isRegularFile(module.resolve(WEB_XML))
        || !Files.isRegularFile(module.resolve("pom.xml"))) {
      throw new IllegalArgumentException("채널 모듈이 아니다(pom.xml·" + WEB_XML + " 필요): " + module);
    }
    if (Files.isDirectory(out)) {
      try (Stream<Path> s = Files.list(out)) {
        if (s.findAny().isPresent()) {
          throw new IllegalArgumentException("출력 폴더가 비어 있지 않다(덮어쓰지 않는다): " + out);
        }
      }
    }
    ChannelWebXml web = ChannelWebXml.read(module.resolve(WEB_XML));
    if (web.dispatcherName() == null) {
      throw new IllegalArgumentException("web.xml 에 DispatcherServlet 이 없다 — Spring MVC 채널만 다룬다");
    }
    return web;
  }

  /** XML 이 MVC 를 켜나 · JSON charset 보정을 넣은 XML. */
  private record XmlFix(boolean mvc, List<String> fixed) {}

  private static XmlFix fixXml(Path out, List<String> imported, boolean jackson, List<String> notes)
      throws IOException {
    boolean mvc = false;
    List<String> fixed = new ArrayList<>();
    for (String loc : imported) {
      List<Path> found = resolveXml(out, loc);
      if (found.isEmpty()) {
        notes.add("가져올 XML 을 프로젝트에서 못 찾았다(그대로 @ImportResource): " + loc);
        continue;
      }
      for (Path x : found) {
        String text = Files.readString(x, StandardCharsets.UTF_8);
        mvc |= text.contains(":annotation-driven");
        Matcher m = ANNOTATION_DRIVEN.matcher(text);
        if (!jackson) {
          continue;
        }
        if (m.find()) {
          Files.writeString(x, ChannelBootFiles.jsonCharset(text, m), StandardCharsets.UTF_8);
          fixed.add(out.relativize(x).toString().replace('\\', '/'));
        } else if (text.contains(":message-converters")) {
          notes.add(loc + ": 변환기를 직접 고른 XML 이라 JSON charset 보정을 넣지 않았다 — 원본 응답 헤더와 견줘 본다");
        }
      }
    }
    return new XmlFix(mvc, fixed);
  }

  /**
   * {@code @ImportResource} 위치 → 프로젝트 안 파일들. {@code classpath:} 는 src/main/resources, 그 밖은 웹 루트. 파일
   * 이름의 {@code *} 는 같은 폴더에서 맞춰 본다({@code classpath:spring/context-*.xml}, D-054). 못 풀면 빈 목록.
   */
  private static List<Path> resolveXml(Path out, String loc) throws IOException {
    Path root;
    String rel;
    if (loc.startsWith("classpath:") || loc.startsWith("classpath*:")) {
      root = out.resolve("src/main/resources");
      rel = loc.substring(loc.indexOf(':') + 1).replaceFirst("^/", "");
    } else if (loc.contains(":")) {
      return List.of();
    } else {
      root = out.resolve("src/main/webapp");
      rel = loc.replaceFirst("^/", "");
    }
    int slash = rel.lastIndexOf('/');
    String dir = slash < 0 ? "" : rel.substring(0, slash);
    String name = rel.substring(slash + 1);
    if (dir.contains("*")) {
      return List.of();
    }
    Path d = dir.isEmpty() ? root : root.resolve(dir);
    if (!name.contains("*")) {
      Path f = d.resolve(name);
      return Files.isRegularFile(f) ? List.of(f) : List.of();
    }
    if (!Files.isDirectory(d)) {
      return List.of();
    }
    Pattern glob = Pattern.compile(Pattern.quote(name).replace("*", "\\E.*\\Q"));
    try (Stream<Path> s = Files.list(d)) {
      return s.filter(Files::isRegularFile)
          .filter(f -> glob.matcher(f.getFileName().toString()).matches())
          .sorted()
          .toList();
    }
  }

  static String basePackage(Path java) throws IOException {
    Set<String> pkgs = new LinkedHashSet<>();
    if (Files.isDirectory(java)) {
      try (Stream<Path> s = Files.walk(java)) {
        for (Path p : s.filter(f -> f.toString().endsWith(".java")).toList()) {
          Matcher m = PACKAGE.matcher(Files.readString(p, StandardCharsets.UTF_8));
          if (m.find()) {
            pkgs.add(m.group(1));
          }
        }
      }
    }
    if (pkgs.isEmpty()) {
      return "app";
    }
    String base = ProjectAssembly.commonPrefix(pkgs);
    if (!base.isEmpty()) {
      return base;
    }
    // 공통 접두가 없으면(검증·공통 라이브러리 패키지가 섞임) 앞 두 마디가 가장 많은 것 — com.bank.* 9개 + sysmri.verify 1개면 com.bank
    Map<String, Integer> count = new java.util.TreeMap<>();
    for (String p : pkgs) {
      String[] parts = p.split("\\.");
      count.merge(parts.length < 2 ? parts[0] : parts[0] + "." + parts[1], 1, Integer::sum);
    }
    return count.entrySet().stream()
        .max(Map.Entry.comparingByValue())
        .map(Map.Entry::getKey)
        .orElse("app");
  }

  private static final Pattern TILES = Pattern.compile("\\.view\\.tiles[23]?\\.|<mvc:tiles\\b");
  private static final Pattern THYMELEAF_OLD = Pattern.compile("org\\.thymeleaf\\.spring[345]\\.");

  /**
   * Spring 6 에서 바뀐 뷰 엔진(D-057): 타일즈 지원은 빠졌고({@code TilesConfigurer}·{@code TilesView} 없음),
   * Thymeleaf 는 {@code thymeleaf-spring6} 패키지로. 손이 필요해 알림만 남긴다.
   */
  private static void viewEngines(Path out, List<String> notes) throws IOException {
    List<String> tiles = new ArrayList<>();
    List<String> thymeleaf = new ArrayList<>();
    try (Stream<Path> s = Files.walk(out.resolve("src"))) {
      for (Path p : s.filter(Files::isRegularFile).toList()) {
        String n = p.toString();
        if (!n.endsWith(".xml") && !n.endsWith(".java")) {
          continue;
        }
        String text = Files.readString(p, StandardCharsets.UTF_8);
        String rel = out.relativize(p).toString().replace('\\', '/');
        if (TILES.matcher(text).find()) {
          tiles.add(rel);
        }
        if (THYMELEAF_OLD.matcher(text).find()) {
          thymeleaf.add(rel);
        }
      }
    }
    if (!tiles.isEmpty()) {
      notes.add(
          "타일즈 뷰 설정이 있다 — Spring 6 은 타일즈 지원을 뺐다(TilesConfigurer·TilesView 없음). 레이아웃을 JSP include·Thymeleaf"
              + " Layout 으로 옮기거나 jakarta 판 타일즈 뷰를 직접 둔다. 판정 요청의 `# 뷰` 줄(레이아웃 화면 포함)로 덮였는지 본다: "
              + String.join(", ", tiles));
    }
    if (!thymeleaf.isEmpty()) {
      notes.add(
          "Thymeleaf Spring 5 이하 클래스(org.thymeleaf.spring5 등)가 있다 — Boot 3 은 thymeleaf-spring6"
              + "(spring-boot-starter-thymeleaf)로 패키지를 바꾼다: "
              + String.join(", ", thymeleaf));
    }
  }

  private static void javaxLeft(Path out, List<String> notes) throws IOException {
    List<String> left = new ArrayList<>();
    try (Stream<Path> s = Files.walk(out.resolve("src"))) {
      for (Path p : s.filter(Files::isRegularFile).toList()) {
        String n = p.toString();
        if ((n.endsWith(".java") || n.endsWith(".jsp") || n.endsWith(".xml"))
            && JAVAX_SERVLET.matcher(Files.readString(p, StandardCharsets.UTF_8)).find()) {
          left.add(out.relativize(p).toString().replace('\\', '/'));
        }
      }
    }
    if (!left.isEmpty()) {
      notes.add(
          "javax.servlet 이 남았다(OpenRewrite UpgradeSpringBoot_3_4 를 먼저 돌렸나?): "
              + String.join(", ", left));
    }
  }

  private interface PathTest {
    boolean test(Path p);
  }

  private static boolean any(Path dir, PathTest t) throws IOException {
    if (!Files.isDirectory(dir)) {
      return false;
    }
    try (Stream<Path> s = Files.walk(dir)) {
      return s.filter(Files::isRegularFile).anyMatch(t::test);
    }
  }

  private static boolean anyText(Path dir, String suffix, Pattern p) throws IOException {
    try (Stream<Path> s = Files.walk(dir)) {
      for (Path f : s.filter(x -> x.toString().endsWith(suffix)).toList()) {
        if (p.matcher(Files.readString(f, StandardCharsets.UTF_8)).find()) {
          return true;
        }
      }
    }
    return false;
  }

  private static void copy(Path from, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(from)) {
      for (Path p : s.toList()) {
        String rel = from.relativize(p).toString().replace('\\', '/');
        if (rel.equals("target")
            || rel.startsWith("target/")
            || rel.equals(".git")
            || rel.startsWith(".git/")) {
          continue;
        }
        Path t = to.resolve(rel);
        if (Files.isDirectory(p)) {
          Files.createDirectories(t);
        } else {
          Files.createDirectories(t.getParent());
          Files.copy(p, t);
        }
      }
    }
  }

  private static void write(Path out, String rel, String text) throws IOException {
    Path p = out.resolve(rel);
    Files.createDirectories(p.getParent());
    Files.writeString(p, text, StandardCharsets.UTF_8);
  }
}
