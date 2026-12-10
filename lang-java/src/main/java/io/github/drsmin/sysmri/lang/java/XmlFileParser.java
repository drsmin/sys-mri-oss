package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.java.WebModel.Bean;
import io.github.drsmin.sysmri.lang.java.WebModel.BeansFile;
import io.github.drsmin.sysmri.lang.java.WebModel.Ignored;
import io.github.drsmin.sysmri.lang.java.WebModel.LayoutField;
import io.github.drsmin.sysmri.lang.java.WebModel.Literal;
import io.github.drsmin.sysmri.lang.java.WebModel.Query;
import io.github.drsmin.sysmri.lang.java.WebModel.RouteEntry;
import io.github.drsmin.sysmri.lang.java.WebModel.RouteTable;
import io.github.drsmin.sysmri.lang.java.WebModel.ScreenPage;
import io.github.drsmin.sysmri.lang.java.WebModel.SqlMapFile;
import io.github.drsmin.sysmri.lang.java.WebModel.TableRef;
import io.github.drsmin.sysmri.lang.java.WebModel.TelegramLayout;
import io.github.drsmin.sysmri.lang.java.WebModel.TilesDef;
import io.github.drsmin.sysmri.lang.java.WebModel.TilesFile;
import io.github.drsmin.sysmri.lang.java.WebModel.UrlMapping;
import io.github.drsmin.sysmri.lang.java.WebModel.UrlRef;
import io.github.drsmin.sysmri.lang.java.WebModel.ViewResolver;
import io.github.drsmin.sysmri.lang.java.XmlLite.Element;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * XML 파일 하나를 뿌리 요소로 가려 읽는다(D-017): iBATIS {@code <sqlMap>}·MyBatis {@code <mapper>} → SQL 문장,
 * Spring {@code <beans>} → 빈·URL 매핑, 거래코드·MCI 표({@link #ROUTE_RULES}) → 코드 → 빈·메서드, 웹앱 공개 경로의 화면
 * XML({@link #SCREEN_ROOTS}) → ENTRYPOINT. 나머지는 {@link Ignored}.
 */
final class XmlFileParser {

  /**
   * 거래 표 규칙(FR-16 기본값): 요소 이름, 코드·빈·메서드 속성, 엣지 속성 이름. 현장 형식은 규칙을 더해 가르친다.
   *
   * @param element 요소 지역 이름
   */
  record RouteRule(
      String element,
      String keyAttr,
      String beanAttr,
      String methodAttr,
      String attribute,
      Map<String, String> extraAttrs) {}

  static final List<RouteRule> ROUTE_RULES =
      List.of(
          new RouteRule("tx", "code", "bean", "method", "tx.code", Map.of()),
          new RouteRule(
              "interface",
              "id",
              "service",
              "operation",
              "mci.id",
              Map.of(
                  "protocol", "mci.protocol",
                  "layout", "mci.layout",
                  "rspLayout", "mci.layout.response")));

  /** 고정길이 전문 레이아웃: 뿌리 요소 · 필드 요소 · 필드 길이 속성(D-018). */
  static final String LAYOUT_ROOT = "layout";

  static final String LAYOUT_FIELD = "field";

  /** 화면 XML 뿌리 요소 → id 접두. RIA 제품 화면({@code <Screen>})과 XML 화면 B형({@code <form>}). */
  static final Map<String, String> SCREEN_ROOTS = Map.of("Screen", "ria", "form", "xscr");

  private static final Set<String> STATEMENTS =
      Set.of("select", "insert", "update", "delete", "statement", "procedure");
  private static final Set<String> IBATIS_CONDITIONS =
      Set.of(
          "dynamic",
          "isNotEmpty",
          "isEmpty",
          "isNotNull",
          "isNull",
          "isEqual",
          "isNotEqual",
          "isGreaterThan",
          "isGreaterEqual",
          "isLessThan",
          "isLessEqual",
          "isPropertyAvailable",
          "isNotPropertyAvailable",
          "isParameterPresent",
          "isNotParameterPresent",
          "iterate");

  /** MyBatis 동적 태그(조건·반복). {@code <where>}·{@code <set>}·{@code <trim>} 은 모양만 바꿔 세지 않는다. */
  private static final Set<String> DYNAMIC_TAGS = Set.of("if", "choose", "when", "foreach");

  /** MyBatis {@code <where>} 는 몸체 앞 AND·OR 를, {@code <set>} 은 끝 쉼표를 지운다. */
  private static final Pattern LEADING_AND_OR =
      Pattern.compile("^\\s*(?:AND|OR)\\b", Pattern.CASE_INSENSITIVE);

  private static final Pattern TRAILING_COMMA = Pattern.compile(",\\s*$");

  /** 몸체가 비면 머리말(WHERE·prefix·prepend)도 사라지는 태그(D-102). */
  private static final Set<String> WRAPPERS = Set.of("where", "set", "trim", "dynamic", "choose");

  private static final Pattern SUBST =
      Pattern.compile("\\$\\{([^}]*)}|\\$([A-Za-z_][\\w.\\[\\]]*)\\$");

  private static final Pattern QUOTED =
      Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"|'((?:[^'\\\\\\n]|\\\\.)*)'");
  private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
  private static final Pattern CDATA = Pattern.compile("<!\\[CDATA\\[(.*?)]]>", Pattern.DOTALL);

  private XmlFileParser() {}

  static SourceUnit parse(SourceFile file) {
    Element root = XmlLite.parse(file.content());
    if (root == null) {
      return new Ignored(file.path());
    }
    String rootName = XmlLite.local(root.name);
    if (rootName.equals("sqlMap") || rootName.equals("mapper")) {
      return sqlMap(file, root);
    }
    if (rootName.equals("beans")) {
      return beans(file, root);
    }
    if (rootName.equals("tiles-definitions")) {
      return tiles(file, root);
    }
    String prefix = SCREEN_ROOTS.get(root.name);
    if (prefix != null && WebPaths.isPublicWebFile(file.path())) {
      return screen(file, root, prefix);
    }
    if (rootName.equals(LAYOUT_ROOT) && root.attr("id") != null) {
      TelegramLayout layout = layout(file, root);
      if (layout != null) {
        return layout;
      }
    }
    List<RouteEntry> routes = routes(root);
    return routes.isEmpty() ? new Ignored(file.path()) : new RouteTable(file.path(), routes);
  }

  // ---- 고정길이 전문 레이아웃 ----

  /** 필드가 하나도 없거나 길이가 숫자가 아니면 레이아웃이 아니다(null). */
  private static TelegramLayout layout(SourceFile file, Element root) {
    List<LayoutField> fields = new ArrayList<>();
    for (Element f : root.children(LAYOUT_FIELD)) {
      Integer len = number(f.attr("length"));
      if (f.attr("name") == null || len == null) {
        return null;
      }
      String type = f.attr("type");
      fields.add(
          new LayoutField(f.attr("name").trim(), len, type == null ? "" : type.trim(), f.line));
    }
    if (fields.isEmpty()) {
      return null;
    }
    Integer declared = number(root.attr("length"));
    String direction = root.attr("direction");
    return new TelegramLayout(
        file.path(),
        root.attr("id").trim(),
        root.line,
        declared == null ? -1 : declared,
        direction == null ? "" : direction.trim(),
        fields);
  }

  private static Integer number(String s) {
    if (s == null || !s.trim().matches("\\d{1,6}")) {
      return null;
    }
    return Integer.valueOf(s.trim());
  }

  // ---- 거래 표 ----

  private static List<RouteEntry> routes(Element root) {
    List<RouteEntry> out = new ArrayList<>();
    for (Element e : root.descendants()) {
      for (RouteRule rule : ROUTE_RULES) {
        if (XmlLite.local(e.name).equals(rule.element())
            && e.attr(rule.keyAttr()) != null
            && e.attr(rule.beanAttr()) != null
            && e.attr(rule.methodAttr()) != null) {
          Map<String, String> extra = new TreeMap<>();
          rule.extraAttrs()
              .forEach(
                  (xml, attr) -> {
                    if (e.attr(xml) != null && !e.attr(xml).isBlank()) {
                      extra.put(attr, e.attr(xml).trim());
                    }
                  });
          out.add(
              new RouteEntry(
                  rule.attribute(),
                  e.attr(rule.keyAttr()).trim(),
                  e.attr(rule.beanAttr()).trim(),
                  e.attr(rule.methodAttr()).trim(),
                  e.line,
                  Map.copyOf(extra)));
        }
      }
    }
    return out;
  }

  // ---- Spring ----

  private static BeansFile beans(SourceFile file, Element root) {
    List<Bean> beans = new ArrayList<>();
    List<UrlMapping> urls = new ArrayList<>();
    Map<String, List<String>> aliases = new HashMap<>();
    for (Element e : root.descendants()) {
      if (XmlLite.local(e.name).equals("alias") && e.attr("name") != null) {
        aliases.computeIfAbsent(e.attr("name"), k -> new ArrayList<>()).add(e.attr("alias"));
      }
    }
    for (Element e : root.descendants()) {
      if (!XmlLite.local(e.name).equals("bean")) {
        continue;
      }
      List<String> names = new ArrayList<>();
      if (e.attr("id") != null) {
        names.add(e.attr("id").trim());
      }
      if (e.attr("name") != null) {
        Arrays.stream(e.attr("name").split("[,;\\s]+"))
            .filter(s -> !s.isEmpty())
            .forEach(names::add);
      }
      new ArrayList<>(names).forEach(n -> names.addAll(aliases.getOrDefault(n, List.of())));
      String cls = e.attr("class");
      if (cls != null) {
        beans.add(new Bean(List.copyOf(names), cls.trim(), e.line, refs(e)));
        for (String n : names) {
          if (n.startsWith("/")) {
            urls.add(new UrlMapping(n, null, cls.trim(), e.line));
          }
        }
        if (cls.endsWith("SimpleUrlHandlerMapping")) {
          simpleUrlMappings(e, urls);
        }
      }
    }
    return new BeansFile(file.path(), beans, urls, viewResolvers(root));
  }

  /**
   * 뷰 리졸버(D-055): prefix·suffix 를 가진 {@code *ViewResolver} 빈과 {@code
   * <mvc:view-resolvers><mvc:jsp>}. 타일즈({@code TilesViewResolver}·{@code
   * viewClass=…TilesView}·{@code <mvc:tiles>})와 Thymeleaf 템플릿 리졸버({@code *TemplateResolver} 빈의
   * prefix·suffix)도(D-057).
   */
  private static List<ViewResolver> viewResolvers(Element root) {
    List<ViewResolver> out = new ArrayList<>();
    for (Element e : root.descendants()) {
      ViewResolver r = viewResolver(e);
      if (r != null) {
        out.add(r);
      }
    }
    return List.copyOf(out);
  }

  /** 요소 하나가 뷰 리졸버면 그 규칙, 아니면 null. */
  private static ViewResolver viewResolver(Element e) {
    if (!XmlLite.local(e.name).equals("bean")) {
      return mvcViewResolver(e);
    }
    String cls = e.attr("class");
    if (cls == null) {
      return null;
    }
    if (isTiles(e, cls)) {
      return new ViewResolver("", "", e.line, true);
    }
    if (cls.endsWith("InternalResourceViewResolver") || cls.endsWith("UrlBasedViewResolver")) {
      return beanResolver(e);
    }
    if (!cls.endsWith("TemplateResolver")) {
      return null;
    }
    ViewResolver r = beanResolver(e);
    return cls.endsWith("ClassLoaderTemplateResolver") && !r.prefix().startsWith("classpath:")
        ? new ViewResolver("classpath:/" + r.prefix(), r.suffix(), r.line())
        : r;
  }

  /** {@code <mvc:jsp>}·{@code <mvc:tiles>}(그 밖은 null). */
  private static ViewResolver mvcViewResolver(Element e) {
    String local = XmlLite.local(e.name);
    if (!e.name.contains(":")) {
      return null;
    }
    if (local.equals("tiles")) {
      return new ViewResolver("", "", e.line, true);
    }
    if (!local.equals("jsp")) {
      return null;
    }
    String prefix = e.attr("prefix") != null ? e.attr("prefix") : "/WEB-INF/";
    String suffix = e.attr("suffix") != null ? e.attr("suffix") : ".jsp";
    return new ViewResolver(prefix.trim(), suffix.trim(), e.line);
  }

  private static boolean isTiles(Element bean, String cls) {
    if (cls.endsWith("TilesViewResolver")) {
      return true;
    }
    if (!cls.endsWith("UrlBasedViewResolver")) {
      return false;
    }
    String viewClass = bean.attr("p:viewClass");
    for (Element p : bean.children("property")) {
      if ("viewClass".equals(p.attr("name"))) {
        viewClass = p.attr("value");
        for (Element c : p.children("value")) {
          viewClass = viewClass != null ? viewClass : text(c);
        }
      }
    }
    return viewClass != null && viewClass.trim().endsWith("TilesView");
  }

  private static ViewResolver beanResolver(Element e) {
    String prefix = e.attr("p:prefix");
    String suffix = e.attr("p:suffix");
    for (Element p : e.children("property")) {
      String v = p.attr("value");
      for (Element c : p.children("value")) {
        v = v != null ? v : text(c);
      }
      if ("prefix".equals(p.attr("name"))) {
        prefix = v;
      } else if ("suffix".equals(p.attr("name"))) {
        suffix = v;
      }
    }
    return new ViewResolver(trim(prefix), trim(suffix), e.line);
  }

  // ---- 타일즈 ----

  /**
   * {@code <definition name template extends>} 와 그 {@code <put-attribute name value>}(값은 속성 또는 몸체).
   */
  private static TilesFile tiles(SourceFile file, Element root) {
    List<TilesDef> defs = new ArrayList<>();
    for (Element d : root.children("definition")) {
      if (d.attr("name") == null) {
        continue;
      }
      Map<String, String> attrs = new LinkedHashMap<>();
      for (Element p : d.children("put-attribute")) {
        String v = p.attr("value");
        if (v == null) {
          v = text(p);
        }
        if (p.attr("name") != null && v != null && !v.isBlank()) {
          attrs.put(p.attr("name").trim(), v.trim());
        }
      }
      String template = d.attr("template");
      String parent = d.attr("extends");
      defs.add(
          new TilesDef(
              d.attr("name").trim(),
              template == null ? null : template.trim(),
              parent == null ? null : parent.trim(),
              attrs,
              d.line));
    }
    return new TilesFile(file.path(), List.copyOf(defs));
  }

  private static String trim(String s) {
    return s == null ? "" : s.trim();
  }

  /**
   * setter 주입 참조: {@code <property name ref>}, {@code <property name><ref bean/></property>},
   * {@code p:name-ref}.
   */
  private static Map<String, String> refs(Element bean) {
    Map<String, String> out = new TreeMap<>();
    for (Element p : bean.children("property")) {
      String name = p.attr("name");
      String ref = p.attr("ref");
      if (ref == null) {
        for (Element r : p.children("ref")) {
          ref = r.attr("bean") != null ? r.attr("bean") : r.attr("local");
        }
      }
      if (name != null && ref != null) {
        out.putIfAbsent(name.trim(), ref.trim());
      }
    }
    bean.attributes.forEach(
        (k, v) -> {
          if (k.startsWith("p:") && k.endsWith("-ref")) {
            out.putIfAbsent(k.substring(2, k.length() - 4), v.trim());
          }
        });
    return Map.copyOf(out);
  }

  private static void simpleUrlMappings(Element bean, List<UrlMapping> out) {
    for (Element e : bean.descendants()) {
      String local = XmlLite.local(e.name);
      if (local.equals("prop") && e.attr("key") != null) {
        out.add(new UrlMapping(e.attr("key").trim(), text(e).trim(), null, e.line));
      } else if (local.equals("entry") && e.attr("key") != null) {
        String ref = e.attr("value-ref") != null ? e.attr("value-ref") : e.attr("value");
        if (ref != null) {
          out.add(new UrlMapping(e.attr("key").trim(), ref.trim(), null, e.line));
        }
      }
    }
  }

  // ---- 화면 XML ----

  private static ScreenPage screen(SourceFile file, Element root, String prefix) {
    List<UrlRef> urls = new ArrayList<>();
    List<Literal> literals = new ArrayList<>();
    List<String> resources = new ArrayList<>();
    for (Element e : root.descendants()) {
      String action = e.attr("action");
      if (action != null && !action.isBlank()) {
        String method = e.attr("method");
        urls.add(
            new UrlRef(
                action.trim(),
                e.line,
                method == null || method.isBlank()
                    ? null
                    : method.trim().toUpperCase(java.util.Locale.ROOT)));
      }
      String src = e.attr("src");
      if (src != null && src.trim().startsWith("/") && !resources.contains(src.trim())) {
        resources.add(src.trim());
      }
      if (XmlLite.local(e.name).equalsIgnoreCase("script")) {
        literals(e, literals);
      }
    }
    String title = root.attr("title") != null ? root.attr("title") : root.attr("id");
    return new ScreenPage(
        file.path(),
        prefix,
        WebPaths.webPath(file.path()),
        root.line,
        title == null ? fileName(file.path()) : title,
        urls,
        literals,
        List.copyOf(resources));
  }

  private static void literals(Element script, List<Literal> out) {
    Matcher m = QUOTED.matcher(script.source()).region(script.contentStart, script.contentEnd);
    while (m.find()) {
      String v = m.group(1) != null ? m.group(1) : m.group(2);
      out.add(new Literal(v, script.lineAt(m.start())));
    }
  }

  // ---- SQL 매퍼 ----

  private static SqlMapFile sqlMap(SourceFile file, Element root) {
    String ns = root.attr("namespace") == null ? "" : root.attr("namespace").trim();
    Map<String, Element> fragments = new HashMap<>();
    for (Element e : root.children("sql")) {
      if (e.attr("id") != null) {
        fragments.put(e.attr("id"), e);
      }
    }
    List<Query> out = new ArrayList<>();
    for (Element e : root.children) {
      String local = XmlLite.local(e.name);
      if (!STATEMENTS.contains(local) || e.attr("id") == null) {
        continue;
      }
      String key = ns.isEmpty() ? e.attr("id") : ns + "." + e.attr("id");
      String raw = sqlOf(e, fragments, new HashSet<>(), false);
      String sql = params(raw);
      SqlTables.Analysis a = SqlTables.analyze(sql);
      List<TableRef> tables = new ArrayList<>();
      for (String t : a.reads()) {
        tables.add(new TableRef(t, EdgeKind.READS, locate(e, t, fragments), "R", a.columnsOf(t)));
      }
      String writeCrud = SqlTables.crud(a.type(), true);
      for (String t : a.writes()) {
        int line = locate(e, t, fragments);
        tables.add(new TableRef(t, EdgeKind.WRITES, line, writeCrud, a.columnsOf(t)));
      }
      tables.sort(Comparator.comparingInt(TableRef::line));
      String type = a.type().equals("OTHER") ? local.toUpperCase(Locale.ROOT) : a.type();
      int dynamic = dynamicTags(e, fragments, new HashSet<>());
      String always = always(e, fragments, dynamic, sql);
      out.add(
          new Query(
              "sqlmap:" + key,
              key,
              e.line,
              type,
              sql,
              a.parser(),
              tables,
              dynamic,
              always,
              substs(raw),
              MapperHandlers.of(raw, e, root)));
    }
    return new SqlMapFile(file.path(), ns, out);
  }

  /** 조건 태그를 뺀 늘 실행되는 SQL(D-102). 동적 태그가 없거나 전체와 같으면 null. */
  private static String always(
      Element e, Map<String, Element> fragments, int dynamic, String full) {
    if (dynamic == 0) {
      return null;
    }
    String a = params(sqlOf(e, fragments, new HashSet<>(), true));
    return a.equals(full) ? null : a;
  }

  /** 동적 조건 태그 수 — 난이도 점수(FR-110)의 동적 SQL 항목. {@code <include>} 조각 안의 것도 센다. */
  private static int dynamicTags(Element e, Map<String, Element> fragments, Set<String> visiting) {
    int n = 0;
    for (Element c : e.children) {
      String local = XmlLite.local(c.name);
      if (local.equals("include")) {
        String ref = c.attr("refid");
        Element frag = ref == null ? null : fragment(fragments, ref);
        if (frag != null && visiting.add(ref)) {
          n += dynamicTags(frag, fragments, visiting);
          visiting.remove(ref);
        }
        continue;
      }
      boolean wrapper = local.equals("dynamic"); // iBATIS <dynamic> 은 조건을 묶기만 한다
      if (DYNAMIC_TAGS.contains(local) || (IBATIS_CONDITIONS.contains(local) && !wrapper)) {
        n++;
      }
      n += dynamicTags(c, fragments, visiting);
    }
    return n;
  }

  /**
   * 동적 태그를 풀어 SQL 본문을 만든다. {@code <include>} 는 조각으로, {@code <selectKey>} 는 뺀다.
   *
   * @param always true 면 조건 태그({@code <if>}·{@code <when>}·iBATIS 조건) 안을 빼고 늘 실행되는 부분만(D-102).
   *     {@code <choose>} 는 {@code <otherwise>} 를 남긴다. 몸체가 빈 {@code <where>}·{@code <trim>}·iBATIS
   *     {@code <dynamic>} 은 머리말도 뺀다
   */
  private static String sqlOf(
      Element e, Map<String, Element> fragments, Set<String> visiting, boolean always) {
    StringBuilder out = new StringBuilder();
    int pos = e.contentStart;
    boolean first = true;
    for (Element c : e.children) {
      out.append(text(e.source(), pos, c.start));
      // iBATIS <dynamic> 은 첫 조건의 prepend 를 지운다.
      boolean dropPrepend = first && XmlLite.local(e.name).equals("dynamic");
      out.append(childSql(c, dropPrepend, fragments, visiting, always)).append(' ');
      pos = c.end;
      first = false;
    }
    out.append(text(e.source(), pos, e.contentEnd));
    return out.toString();
  }

  private static String childSql(
      Element c,
      boolean dropPrepend,
      Map<String, Element> fragments,
      Set<String> visiting,
      boolean always) {
    String local = XmlLite.local(c.name);
    if (local.equals("include")) {
      return include(c, fragments, visiting, always);
    }
    String body = body(c, local, fragments, visiting, always);
    if (body == null) {
      return " ";
    }
    return switch (local) {
      case "where" -> " WHERE " + LEADING_AND_OR.matcher(body).replaceFirst("");
      case "set" -> " SET " + TRAILING_COMMA.matcher(body).replaceFirst("");
      case "trim" -> " " + attr(c, "prefix") + " " + body + " " + attr(c, "suffix");
      case "foreach" -> " " + attr(c, "open") + " " + body + " " + attr(c, "close");
      default -> IBATIS_CONDITIONS.contains(local) ? condition(c, dropPrepend, body) : " " + body;
    };
  }

  /** 태그 몸체. 빼는 태그({@code <selectKey>}·{@code <bind>}, always 일 때 조건 태그·빈 감싸기)면 null. */
  private static String body(
      Element c,
      String local,
      Map<String, Element> fragments,
      Set<String> visiting,
      boolean always) {
    if (local.equals("selectKey") || local.equals("bind") || always && optional(local)) {
      return null;
    }
    String body = sqlOf(c, fragments, visiting, always);
    return always && body.isBlank() && WRAPPERS.contains(local) ? null : body;
  }

  private static String include(
      Element c, Map<String, Element> fragments, Set<String> visiting, boolean always) {
    String ref = c.attr("refid");
    Element frag = ref == null ? null : fragment(fragments, ref);
    if (frag == null || !visiting.add(ref)) {
      return " ";
    }
    String inner = sqlOf(frag, fragments, visiting, always);
    visiting.remove(ref);
    return inner;
  }

  /**
   * 늘 실행된다고 볼 수 없는 조건 태그(D-102). iBATIS {@code <dynamic>} 은 묶기만 하고 {@code <choose>} 는 가지 하나가 늘 남는다.
   */
  private static boolean optional(String local) {
    return local.equals("if")
        || local.equals("when")
        || (IBATIS_CONDITIONS.contains(local) && !local.equals("dynamic"));
  }

  /** iBATIS 조건 태그: prepend·open·본문·close. */
  private static String condition(Element c, boolean dropPrepend, String body) {
    String prepend = dropPrepend ? "" : attr(c, "prepend");
    return String.join(" ", "", prepend, attr(c, "open"), body, attr(c, "close"));
  }

  /** 문자열 치환 이름(D-102): MyBatis {@code ${x}}·iBATIS {@code $x$}. 원문 순서·중복 없음. */
  static List<String> substs(String raw) {
    java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
    Matcher m = SUBST.matcher(raw);
    while (m.find()) {
      out.add((m.group(1) != null ? m.group(1) : m.group(2)).trim());
    }
    return List.copyOf(out);
  }

  private static Element fragment(Map<String, Element> fragments, String ref) {
    Element f = fragments.get(ref);
    return f != null ? f : fragments.get(ref.substring(ref.lastIndexOf('.') + 1));
  }

  private static String attr(Element e, String key) {
    return e.attr(key) == null ? "" : e.attr(key);
  }

  /** 원문 조각 → 텍스트: 주석을 지우고, CDATA 는 그대로, 나머지는 엔터티를 푼다. */
  private static String text(String src, int from, int to) {
    if (to <= from) {
      return "";
    }
    String raw = COMMENT.matcher(src.substring(from, to)).replaceAll(" ");
    StringBuilder out = new StringBuilder();
    Matcher m = CDATA.matcher(raw);
    int pos = 0;
    while (m.find()) {
      out.append(XmlLite.decode(raw.substring(pos, m.start()))).append(m.group(1));
      pos = m.end();
    }
    return out.append(XmlLite.decode(raw.substring(pos))).toString();
  }

  private static String text(Element e) {
    return text(e.source(), e.contentStart, e.contentEnd);
  }

  /**
   * iBATIS {@code #p#}·MyBatis {@code #{p}} → {@code ?}, 문자열 치환 {@code $p$}·{@code ${p}} → 자리표시 이름.
   */
  static String params(String sql) {
    return lineComments(sql)
        .replaceAll("#\\{[^}]*}", "?")
        .replaceAll("\\$\\{[^}]*}", "__DYN__")
        .replaceAll("#[A-Za-z_][\\w.\\[\\]:=,]*#", "?")
        .replaceAll("\\$[A-Za-z_][\\w.\\[\\]]*\\$", "__DYN__")
        .replaceAll("\\s+", " ")
        .trim();
  }

  /** SQL 줄 주석({@code -- …}, 따옴표 밖)을 줄 끝까지 지운다(D-102). 공백을 하나로 접기 전에 지워야 주석이 뒤 SQL 을 삼키지 않는다. */
  static String lineComments(String sql) {
    if (!sql.contains("--")) {
      return sql;
    }
    StringBuilder out = new StringBuilder(sql.length());
    boolean quoted = false;
    int i = 0;
    while (i < sql.length()) {
      char c = sql.charAt(i);
      if (!quoted && sql.startsWith("--", i)) {
        int nl = sql.indexOf('\n', i);
        i = nl < 0 ? sql.length() : nl;
        continue;
      }
      quoted ^= c == '\'';
      out.append(c);
      i++;
    }
    return out.toString();
  }

  /** 테이블 이름이 처음 나오는 줄: 문장 본문(태그·주석 가림) → 포함한 조각 → 문장 첫 줄. */
  private static int locate(Element stmt, String table, Map<String, Element> fragments) {
    int at = SqlTables.find(masked(stmt), table);
    if (at >= 0) {
      return stmt.lineAt(stmt.contentStart + at);
    }
    for (Element inc : stmt.descendants()) {
      Element frag = inc.attr("refid") == null ? null : fragment(fragments, inc.attr("refid"));
      if (frag != null) {
        int f = SqlTables.find(masked(frag), table);
        if (f >= 0) {
          return frag.lineAt(frag.contentStart + f);
        }
      }
    }
    return stmt.line;
  }

  /** 요소 본문 원문에서 자식 태그 표시·주석을 같은 길이 공백으로 가린다(오프셋 유지). */
  private static String masked(Element e) {
    char[] chars = e.source().substring(e.contentStart, e.contentEnd).toCharArray();
    for (Element c : e.descendants()) {
      blank(chars, c.start - e.contentStart, c.contentStart - e.contentStart);
      blank(chars, c.contentEnd - e.contentStart, c.end - e.contentStart);
      if (XmlLite.local(c.name).equals("selectKey")) {
        blank(chars, c.start - e.contentStart, c.end - e.contentStart);
      }
    }
    Matcher m = COMMENT.matcher(new String(chars));
    while (m.find()) {
      blank(chars, m.start(), m.end());
    }
    return new String(chars);
  }

  static void blank(char[] chars, int from, int to) {
    for (int i = Math.max(0, from); i < Math.min(chars.length, to); i++) {
      if (chars[i] != '\n') {
        chars[i] = ' ';
      }
    }
  }

  private static String fileName(String path) {
    return path.substring(path.lastIndexOf('/') + 1);
  }
}
