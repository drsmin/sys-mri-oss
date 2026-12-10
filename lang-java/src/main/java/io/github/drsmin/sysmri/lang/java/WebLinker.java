package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.privacy.PiiDdl;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer.Result;
import io.github.drsmin.sysmri.lang.java.JavaModel.CallSite;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.ParsedFile;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.ValueRef;
import io.github.drsmin.sysmri.lang.java.TypeIndex.Target;
import io.github.drsmin.sysmri.lang.java.WebModel.AppProps;
import io.github.drsmin.sysmri.lang.java.WebModel.Bean;
import io.github.drsmin.sysmri.lang.java.WebModel.BeansFile;
import io.github.drsmin.sysmri.lang.java.WebModel.DdlScript;
import io.github.drsmin.sysmri.lang.java.WebModel.JspPage;
import io.github.drsmin.sysmri.lang.java.WebModel.LayoutField;
import io.github.drsmin.sysmri.lang.java.WebModel.Literal;
import io.github.drsmin.sysmri.lang.java.WebModel.Query;
import io.github.drsmin.sysmri.lang.java.WebModel.RouteEntry;
import io.github.drsmin.sysmri.lang.java.WebModel.RouteTable;
import io.github.drsmin.sysmri.lang.java.WebModel.ScreenPage;
import io.github.drsmin.sysmri.lang.java.WebModel.SqlMapFile;
import io.github.drsmin.sysmri.lang.java.WebModel.TableDecl;
import io.github.drsmin.sysmri.lang.java.WebModel.TableRef;
import io.github.drsmin.sysmri.lang.java.WebModel.TelegramLayout;
import io.github.drsmin.sysmri.lang.java.WebModel.TilesFile;
import io.github.drsmin.sysmri.lang.java.WebModel.UrlMapping;
import io.github.drsmin.sysmri.lang.java.WebModel.UrlRef;
import io.github.drsmin.sysmri.lang.java.WebModel.ViewResolver;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Java 소스 밖을 Java 그래프에 잇는다(D-017).
 *
 * <ul>
 *   <li>노드: 화면 ENTRYPOINT({@code jsp:}·{@code ria:}·{@code xscr:} + 웹 경로), SQL QUERY({@code
 *       sqlmap:<ns>.<id>}· {@code jspsql:<경로>#<n>}), TABLE({@code table:<이름>}, DDL 이 있으면 선언 위치·없으면
 *       처음 쓰인 곳)
 *   <li>ROUTES_TO ① 화면 URL → 같은 모듈의 컨트롤러 메서드({@code @RequestMapping}·XML URL 매핑) ② 호출 지점(메서드·화면)의
 *       거래코드·MCI ID 리터럴·상수 → 표가 가리키는 빈의 메서드. 게이트웨이는 거치지 않는다(D-009)
 *   <li>EXECUTES: SQL id 문자열(리터럴·상수)을 호출 인자로 넘기는 메서드 → 문장, JSP → 스크립틀릿 SQL
 *   <li>READS·WRITES: 문장 → 테이블(DUAL·DDL 시퀀스 제외)
 *   <li>CALLS(다형성, D-018): 인터페이스·추상 메서드 호출 → 구현 메서드. {@link Dispatcher}
 *   <li>DEPENDS_ON(고정길이 전문, D-018): MCI 표의 {@code layout} 이 가리키는 레이아웃 파일({@code file:<경로>},
 *       CONTAINER) ← ① 그 인터페이스 ID 를 보내면서 필드 길이를 코드에 박은 채널 메서드 ② 표가 가리키는 백엔드 메서드 중 레이아웃 필드 이름을 문자열로
 *       쓰는 것. 둘 다 레이아웃을 바꾸면 함께 고칠 코드다({@code change.together=true})
 * </ul>
 *
 * 같은 (from·kind·to) 는 처음 나온 근거 하나만 남긴다(입력은 경로 순, 파일 안은 원문 순).
 */
final class WebLinker implements EntryPoints.Sink {

  private static final String LANGUAGE = JavaLinker.LANGUAGE;
  private static final Set<String> CONTROLLER = Set.of("Controller", "RestController");
  private static final Set<String> STEREOTYPES =
      Set.of("Controller", "RestController", "Service", "Repository", "Component");
  private static final Set<String> MAPPINGS =
      Set.of(
          "RequestMapping",
          "GetMapping",
          "PostMapping",
          "PutMapping",
          "DeleteMapping",
          "PatchMapping");
  private static final List<String> XML_HANDLER_METHODS =
      List.of("handleRequestInternal", "handleRequest");

  private final JavaLinker java;
  private final TypeIndex index;
  private final ResponseCuts cuts;
  private final List<CodeNode> nodes = new ArrayList<>();
  private final Set<String> nodeIds = new HashSet<>();
  private final Map<CodeEdge.Key, CodeEdge> edges = new LinkedHashMap<>();

  private final Set<String> sequences = new HashSet<>();
  private final Map<String, TableDecl> declaredTables = new LinkedHashMap<>();

  private final Map<String, Map<String, PiiDdl.Column>> ddlColumns = new LinkedHashMap<>(); // D-120

  private final Map<String, String> tableDeclFile = new LinkedHashMap<>();
  private final Map<String, String> statements = new LinkedHashMap<>();
  private final Map<String, String> beans = new LinkedHashMap<>();
  private final Map<String, List<Route>> routes = new LinkedHashMap<>();
  private final List<Handler> handlers = new ArrayList<>();
  private final List<EntryPoints.Handler> apiHandlers = new ArrayList<>();
  private final List<Bean> xmlBeans = new ArrayList<>();
  private final Map<String, TelegramLayout> layouts = new LinkedHashMap<>();
  private final Map<String, MethodDecl> methodsById = new HashMap<>();
  private final Map<String, TypeDecl> ownersById = new HashMap<>();
  private final Map<String, ParsedFile> filesById = new HashMap<>();

  /** 핸들러 메서드 id → "메서드 경로" 들(화면 요청 목록 재료, 노드 속성 {@code http.routes}). */
  private final HandlerRoutes handlerRoutes = new HandlerRoutes();

  /**
   * 백엔드 메서드 id → 거래 표 줄("tx.code=AC0101", "mci.id=… mci.protocol=tcp …", 노드 속성 {@code
   * gateway.routes}).
   */
  private final Map<String, Set<String>> gatewayRoutes = new LinkedHashMap<>();

  /** 모듈 → 뷰 리졸버(적힌 순서, D-055). */
  private final Map<String, List<ViewResolver>> viewResolvers = new LinkedHashMap<>();

  /** Boot 설정 파일의 뷰 리졸버 키(D-058). */
  private final BootViews bootViews = new BootViews();

  /** 모듈 → 타일즈 정의(D-057). */
  private final Map<String, TilesDefs> tiles = new LinkedHashMap<>();

  /** 길이 매개변수 이름(고정길이 전문 조립 호출의 박힌 길이). */
  private static final Pattern LENGTH_PARAM =
      Pattern.compile("(?i)len|length|size|width|bytes?|.*(Len|Length|Size)");

  private static final Set<String> INT_TYPES = Set.of("int", "long", "short", "Integer", "Long");

  /** 거래 표 한 줄을 푼 결과: 코드 → 대상 메서드들. */
  private record Route(
      String attribute, String key, List<String> targets, Map<String, String> extra) {}

  /** URL 하나를 받는 메서드. */
  private record Handler(String module, String pattern, Pattern regex, String methodId) {}

  private WebLinker(JavaLinker java) {
    this.java = java;
    this.index = java.index();
    this.cuts = new ResponseCuts(java);
  }

  static Result link(List<SourceUnit> units) {
    List<ParsedFile> javaFiles = new ArrayList<>();
    for (SourceUnit u : units) {
      if (u instanceof ParsedFile p) {
        javaFiles.add(p);
      }
    }
    JavaLinker java = JavaLinker.linked(javaFiles);
    WebLinker web = new WebLinker(java);
    web.collect(units, javaFiles);
    web.connect(units, javaFiles);
    Result base = java.result();
    List<CodeNode> allNodes = new ArrayList<>();
    Map<String, List<ViewResolver>> chains = web.bootViews.chains(web.viewResolvers);
    ArgResolvers resolvers = new ArgResolvers(web.index, web.xmlBeans);
    for (CodeNode n : base.nodes()) {
      MethodDecl m = web.methodsById.get(n.id());
      Map<String, List<String>> forms =
          m != null && web.handlerRoutes.module(n.id()) != null
              ? new FormParams(web.index).of(m, web.ownersById.get(n.id()))
              : Map.of();
      TypeDecl owner = web.ownersById.get(n.id());
      List<String> names = new ViewNameValues(web.index).of(m, owner);
      ArgResolvers.Applied args = m == null ? ArgResolvers.Applied.NONE : resolvers.apply(m, owner);
      CodeNode h =
          web.handlerRoutes.with(
              n,
              m,
              web.handlerRoutes.views(n.id(), names, chains, web.tiles, web.nodes),
              ArgResolvers.withoutTaken(forms, args),
              args);
      Set<String> g = web.gatewayRoutes.get(n.id());
      if (g != null) {
        Map<String, String> attrs = new TreeMap<>(h.attributes());
        attrs.put("gateway.routes", String.join("\n", g));
        h = new CodeNode(h.id(), h.kind(), h.language(), h.name(), h.location(), attrs);
      }
      allNodes.add(h);
    }
    allNodes.addAll(web.nodes);
    List<CodeEdge> allEdges = new ArrayList<>(base.edges());
    Set<CodeEdge.Key> seen = new HashSet<>();
    base.edges().forEach(e -> seen.add(e.key()));
    for (CodeEdge e : new Dispatcher(java, web.beans, web.xmlBeans).edges()) {
      if (seen.add(e.key())) {
        allEdges.add(e);
      }
    }
    for (CodeEdge e : web.edges.values()) {
      if (seen.add(e.key())) {
        allEdges.add(e);
      }
    }
    return new Result(allNodes, allEdges);
  }

  // ---- 1. 표 만들기 ----

  private void collect(List<SourceUnit> units, List<ParsedFile> javaFiles) {
    for (SourceUnit u : units) {
      switch (u) {
        case DdlScript d -> declare(d);
        case SqlMapFile m -> m.statements().forEach(q -> statements.putIfAbsent(q.key(), q.id()));
        case BeansFile b -> {
          viewResolvers
              .computeIfAbsent(WebPaths.module(b.path()), k -> new ArrayList<>())
              .addAll(b.viewResolvers());
          xmlBeans.addAll(b.beans());
          b.beans()
              .forEach(bean -> bean.names().forEach(n -> beans.putIfAbsent(n, bean.className())));
        }
        case TelegramLayout l -> layouts.putIfAbsent(l.id(), l);
        case AppProps p -> bootViews.add(p);
        case TilesFile t ->
            tiles
                .computeIfAbsent(WebPaths.module(t.path()), k -> new TilesDefs())
                .addAll(t.definitions());
        default -> {}
      }
    }
    annotationBeans();
    for (SourceUnit u : units) {
      if (u instanceof RouteTable t) {
        t.entries().forEach(this::addRoute);
      }
    }
    javaFiles.forEach(this::annotationHandlers);
    javaFiles.forEach(this::indexMethods);
    for (SourceUnit u : units) {
      if (u instanceof BeansFile b) {
        xmlHandlers(b);
      }
    }
  }

  private void indexMethods(ParsedFile f) {
    for (TypeDecl t : f.types()) {
      if (!index.owns(f, t)) {
        continue;
      }
      for (MethodDecl m : t.members().methods()) {
        String id = java.methodId(m);
        if (id != null) {
          methodsById.put(id, m);
          ownersById.put(id, t);
          filesById.put(id, f);
        }
      }
    }
  }

  private void declare(DdlScript d) {
    sequences.addAll(d.sequences());
    PiiDdl.merge(ddlColumns, d.columns()); // 컬럼 타입·주석(D-120)
    for (TableDecl t : d.tables()) {
      if (declaredTables.putIfAbsent(bare(t.name()), t) == null) {
        tableDeclFile.put(bare(t.name()), d.path());
      }
    }
  }

  private void addRoute(RouteEntry e) {
    List<String> targets = methodsOf(beans.get(e.bean()), e.method());
    // 게이트웨이 거래 표 자체(D-055): 채널이 부르지 않는 거래코드도 판정 사례 재료로 남긴다
    String line = HandlerRoutes.routeLine(e.attribute(), e.key(), e.extra());
    targets.forEach(t -> gatewayRoutes.computeIfAbsent(t, k -> new LinkedHashSet<>()).add(line));
    if (!targets.isEmpty()) {
      routes
          .computeIfAbsent(e.key(), k -> new ArrayList<>())
          .add(new Route(e.attribute(), e.key(), targets, e.extra()));
    }
  }

  /** {@code @Service("x")}·{@code @Repository} 등: 값이 있으면 그 이름, 없으면 단순 이름 첫 글자 소문자. XML 정의가 이긴다. */
  private void annotationBeans() {
    for (TypeDecl t : index.types()) {
      for (String stereotype : STEREOTYPES) {
        List<String> values = t.annotations().get(stereotype);
        if (values != null) {
          String simple = t.fqcn().substring(t.fqcn().lastIndexOf('.') + 1);
          String name =
              values.isEmpty() || values.get(0).isBlank()
                  ? Character.toLowerCase(simple.charAt(0)) + simple.substring(1)
                  : values.get(0);
          beans.putIfAbsent(name, t.fqcn());
        }
      }
    }
  }

  private void annotationHandlers(ParsedFile file) {
    String module = WebPaths.module(file.path());
    for (TypeDecl type : file.types()) {
      if (!index.owns(file, type)) {
        continue;
      }
      boolean controller = type.annotations().keySet().stream().anyMatch(CONTROLLER::contains);
      List<String> prefixes = paths(type.annotations().get("RequestMapping"));
      for (MethodDecl m : type.members().methods()) {
        List<String> own = null;
        for (String a : MAPPINGS) {
          if (m.annotations().containsKey(a)) {
            own = paths(m.annotations().get(a));
          }
        }
        String id = java.methodId(m);
        if (own == null
            || id == null
            || !(controller || type.annotations().containsKey("RequestMapping"))) {
          continue;
        }
        List<String> verbs = HandlerRoutes.verbs(m.annotations(), MAPPINGS);
        for (String prefix : prefixes) {
          own.forEach(path -> handler(module, join(prefix, path), id, verbs));
        }
      }
    }
  }

  private void xmlHandlers(BeansFile file) {
    String module = WebPaths.module(file.path());
    for (UrlMapping u : file.urlMappings()) {
      String cls = u.className() != null ? u.className() : beans.get(u.beanName());
      if (cls == null || index.type(cls) == null) {
        continue;
      }
      String last = u.url().substring(u.url().lastIndexOf('/') + 1);
      int dot = last.indexOf('.');
      List<String> names = new ArrayList<>();
      names.add(dot < 0 ? last : last.substring(0, dot)); // MultiActionController 관례
      names.addAll(XML_HANDLER_METHODS);
      for (String name : names) {
        List<String> ids = methodsOf(cls, name);
        if (!ids.isEmpty()) {
          ids.forEach(id -> handler(module, join("", u.url()), id, List.of("ANY")));
          break;
        }
      }
    }
  }

  private void addHandler(String module, String pattern, String methodId) {
    String regex =
        Pattern.quote(pattern)
            .replace("**", "\\E.*\\Q")
            .replace("*", "\\E[^/]*\\Q")
            .replaceAll("\\{[^}/]+}", "\\\\E[^/]+\\\\Q");
    handlers.add(new Handler(module, pattern, Pattern.compile(regex), methodId));
  }

  private void handler(String module, String pattern, String methodId, List<String> verbs) {
    addHandler(module, pattern, methodId);
    apiHandlers.add(new EntryPoints.Handler(module, pattern, methodId, verbs));
    handlerRoutes.add(module, methodId, verbs, pattern);
  }

  private static List<String> paths(List<String> values) {
    if (values == null || values.isEmpty()) {
      return List.of("");
    }
    return values;
  }

  private static String join(String prefix, String path) {
    String p = ("/" + prefix + "/" + path).replaceAll("/+", "/");
    return p.length() > 1 && p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
  }

  private List<String> methodsOf(String cls, String method) {
    if (cls == null) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (Target t : index.methodsNamed(cls, method)) {
      String id = java.methodId(t.method());
      if (id != null) {
        out.add(id);
      }
    }
    return out;
  }

  // ---- 2. 잇기 ----

  private void connect(List<SourceUnit> units, List<ParsedFile> javaFiles) {
    layouts.values().forEach(this::layoutNode);
    for (ParsedFile f : javaFiles) {
      javaValues(f);
    }
    backendTelegrams();
    for (SourceUnit u : units) {
      switch (u) {
        case JspPage p -> jsp(p);
        case ScreenPage s -> screen(s);
        case SqlMapFile m -> m.statements().forEach(q -> query(m.path(), q));
        default -> {}
      }
    }
    EntryPoints.api(nodes, edges.values(), apiHandlers, methodsById, filesById, this);
    javaFiles.forEach(f -> EntryPoints.batch(f, index, java, this));
    declaredTables.forEach(
        (k, t) -> tableNode(k, tableDeclFile.get(k) + ":" + t.line(), t.kind(), true));
  }

  private void javaValues(ParsedFile file) {
    for (TypeDecl type : file.types()) {
      if (!index.owns(file, type)) {
        continue;
      }
      for (MethodDecl m : type.members().methods()) {
        String from = java.methodId(m);
        if (from == null) {
          continue;
        }
        // MyBatis 3 @Mapper(D-095): 매퍼 XML namespace·문장 id = 인터페이스 FQCN·메서드 이름
        String mapped = statements.get(type.fqcn() + "." + m.name());
        if (mapped != null && "interface".equals(type.kind())) {
          edge(from, mapped, EdgeKind.EXECUTES, file.path() + ":" + m.line(), Map.of());
        }
        for (ValueRef v : m.values()) {
          String value = resolve(v, type, file);
          if (value == null) {
            continue;
          }
          String where = file.path() + ":" + v.line();
          String stmt = statements.get(value);
          if (stmt != null) {
            Map<String, String> loop =
                m.inLoop(v.line()) ? Map.of(JavaLinker.LOOP, where) : Map.of();
            edge(from, stmt, EdgeKind.EXECUTES, where, loop); // 반복 안 SQL id(D-102)
          }
          route(from, value, where);
          for (Route r : routes.getOrDefault(value, List.of())) {
            channelTelegram(from, m, type, file, r);
            channelResponse(m, type, file, r);
          }
        }
      }
    }
  }

  private String resolve(ValueRef v, TypeDecl type, ParsedFile file) {
    return index.value(v, type, file.staticImports());
  }

  private void route(String from, String value, String where) {
    for (Route r : routes.getOrDefault(value, List.of())) {
      Map<String, String> attrs = new TreeMap<>(r.extra());
      attrs.put(r.attribute(), r.key());
      for (String to : r.targets()) {
        edge(from, to, EdgeKind.ROUTES_TO, where, attrs);
      }
    }
  }

  // ---- 고정길이 전문 (D-018) ----

  private static String layoutId(TelegramLayout l) {
    return "file:" + l.path();
  }

  private void layoutNode(TelegramLayout l) {
    Map<String, String> attrs = new TreeMap<>();
    attrs.put("container.type", "telegram.layout");
    attrs.put("telegram.id", l.id());
    attrs.put("telegram.length", Integer.toString(l.length()));
    attrs.put("telegram.fields", fieldList(l));
    if (l.fields().stream().anyMatch(f -> !f.type().isEmpty())) {
      attrs.put("telegram.types", typeList(l));
    }
    if (!l.direction().isEmpty()) {
      attrs.put("telegram.direction", l.direction());
    }
    if (l.declaredLength() >= 0) {
      attrs.put("telegram.declared.length", Integer.toString(l.declaredLength()));
    }
    String name = l.path().substring(l.path().lastIndexOf('/') + 1);
    node(
        new CodeNode(
            layoutId(l), NodeKind.CONTAINER, LANGUAGE, name, l.path() + ":" + l.line(), attrs));
  }

  private static String fieldList(TelegramLayout l) {
    List<String> out = new ArrayList<>();
    for (LayoutField f : l.fields()) {
      out.add(f.name() + ":" + f.length());
    }
    return String.join(",", out);
  }

  /** {@code 이름:형식,…} — 형식이 없는 필드는 빈 칸. 현대화 에이전트가 전문을 흉내 낼 때 숫자 필드(0 채움)를 가른다(D-029). */
  private static String typeList(TelegramLayout l) {
    List<String> out = new ArrayList<>();
    for (LayoutField f : l.fields()) {
      out.add(f.name() + ":" + f.type());
    }
    return String.join(",", out);
  }

  /**
   * 채널 쪽: 인터페이스 ID 를 보내는 메서드가 길이 인자(이름이 len·length·size 인 정수 매개변수)에 리터럴을 넘기면, 그 길이들이 같은 전문의 두 번째
   * 정의다. 원문 순으로 모아 레이아웃과 비교한다.
   */
  private void channelTelegram(String from, MethodDecl m, TypeDecl type, ParsedFile file, Route r) {
    TelegramLayout layout = layouts.get(r.extra().get("mci.layout"));
    if (layout == null) {
      return;
    }
    List<Integer> lengths = new ArrayList<>();
    int first = -1;
    for (CallSite c : m.calls()) {
      Integer len = hardLength(c, type);
      if (len != null) {
        lengths.add(len);
        first = first < 0 ? c.line() : first;
      }
    }
    if (lengths.isEmpty()) {
      return;
    }
    List<Integer> expected = layout.fields().stream().map(LayoutField::length).toList();
    Map<String, String> attrs = telegramAttrs(r, layout);
    attrs.put("telegram.code.fields", join(lengths));
    attrs.put("telegram.code.length", Integer.toString(lengths.stream().mapToInt(i -> i).sum()));
    attrs.put("telegram.match", Boolean.toString(lengths.equals(expected)));
    if (!lengths.equals(expected)) {
      attrs.put("telegram.mismatch", mismatch(lengths, layout));
    }
    edge(from, layoutId(layout), EdgeKind.DEPENDS_ON, file.path() + ":" + first, attrs);
  }

  /** 채널 쪽 응답 자르기 → 응답 레이아웃 DEPENDS_ON(D-033, {@link ResponseCuts}). */
  private void channelResponse(MethodDecl sender, TypeDecl type, ParsedFile file, Route r) {
    TelegramLayout layout = layouts.get(r.extra().get("mci.layout.response"));
    if (layout == null) {
      return;
    }
    for (ResponseCuts.Reads x : cuts.of(sender, type, file, layout)) {
      String from = java.methodId(x.method());
      if (from != null) {
        Map<String, String> attrs = telegramAttrs(r, layout);
        attrs.putAll(x.attrs());
        edge(from, layoutId(layout), EdgeKind.DEPENDS_ON, file.path() + ":" + x.line(), attrs);
      }
    }
  }

  /** 호출이 소스 안 메서드의 길이 매개변수 자리에 정수 리터럴을 넘기면 그 값. */
  private Integer hardLength(CallSite c, TypeDecl type) {
    for (Target t : java.targets(c, type)) {
      MethodDecl callee = t.method();
      for (int i = callee.paramNames().size() - 1; i >= 0; i--) {
        if (i < c.intArgs().size()
            && c.intArgs().get(i) != null
            && INT_TYPES.contains(callee.paramTypes().get(i))
            && LENGTH_PARAM.matcher(callee.paramNames().get(i)).matches()) {
          return c.intArgs().get(i);
        }
      }
    }
    return null;
  }

  private static String mismatch(List<Integer> code, TelegramLayout layout) {
    List<String> out = new ArrayList<>();
    for (int i = 0; i < Math.max(code.size(), layout.fields().size()); i++) {
      Integer c = i < code.size() ? code.get(i) : null;
      LayoutField f = i < layout.fields().size() ? layout.fields().get(i) : null;
      if (f == null || c == null || c != f.length()) {
        out.add(
            (i + 1)
                + "번째 "
                + (f == null ? "(레이아웃에 없음)" : f.name())
                + " 코드 "
                + (c == null ? "-" : c)
                + " · 레이아웃 "
                + (f == null ? "-" : f.length()));
      }
    }
    return String.join("; ", out);
  }

  /** 백엔드 쪽: 요청·응답 레이아웃마다 {@link #backendTelegram}. */
  private void backendTelegrams() {
    for (List<Route> list : routes.values()) {
      for (Route r : list) {
        for (String key : List.of("mci.layout", "mci.layout.response")) {
          TelegramLayout layout = layouts.get(r.extra().get(key));
          if (layout != null) {
            backendTelegram(r, layout);
          }
        }
      }
    }
  }

  /** 표가 가리키는 메서드가 레이아웃 필드 이름을 문자열로 쓰면 그 레이아웃에 기댄다 — 요청은 입력 Map 키, 응답(D-033)은 반환 Map 키. */
  private void backendTelegram(Route r, TelegramLayout layout) {
    Set<String> names = new HashSet<>();
    layout.fields().forEach(f -> names.add(f.name()));
    for (String target : r.targets()) {
      MethodDecl m = methodsById.get(target);
      if (m == null) {
        continue;
      }
      List<String> used = new ArrayList<>();
      int first = -1;
      for (ValueRef v : m.values()) {
        if (v.literal() != null && names.contains(v.literal()) && !used.contains(v.literal())) {
          used.add(v.literal());
          first = first < 0 ? v.line() : first;
        }
      }
      if (!used.isEmpty()) {
        Map<String, String> attrs = telegramAttrs(r, layout);
        attrs.put("telegram.keys", String.join(",", used));
        String path = java.index().fileOf(ownerOf(target)).path();
        edge(target, layoutId(layout), EdgeKind.DEPENDS_ON, path + ":" + first, attrs);
      }
    }
  }

  private static String ownerOf(String methodId) {
    return methodId.substring(LANGUAGE.length() + 1, methodId.indexOf('#'));
  }

  private static Map<String, String> telegramAttrs(Route r, TelegramLayout layout) {
    Map<String, String> attrs = new TreeMap<>(r.extra());
    attrs.put(r.attribute(), r.key());
    attrs.put("change.together", "true");
    attrs.put("telegram.layout.length", Integer.toString(layout.length()));
    return attrs;
  }

  private static String join(List<Integer> values) {
    List<String> out = new ArrayList<>();
    values.forEach(v -> out.add(Integer.toString(v)));
    return String.join(",", out);
  }

  private void jsp(JspPage p) {
    boolean tpl = p.engine().equals("thymeleaf");
    String id = (tpl ? "tpl:" : "jsp:") + p.webPath();
    if (!entry(
        id,
        p.title(),
        p.path() + ":" + p.entryLine(),
        p.engine(),
        p.webPath(),
        ScreenAttrs.of(p.urls(), p.literals(), p.resources(), p.engine(), p.includes()))) {
      return;
    }
    urls(id, p.path(), p.urls());
    literals(id, p.path(), p.literals());
    for (Query q : p.queries()) {
      if (query(p.path(), q)) {
        edge(id, q.id(), EdgeKind.EXECUTES, p.path() + ":" + q.line(), Map.of());
      }
    }
  }

  private void screen(ScreenPage s) {
    String id = s.prefix() + ":" + s.webPath();
    if (entry(
        id,
        s.title(),
        s.path() + ":" + s.entryLine(),
        s.prefix(),
        s.webPath(),
        ScreenAttrs.of(s.urls(), s.literals(), s.resources()))) {
      urls(id, s.path(), s.urls());
      literals(id, s.path(), s.literals());
    }
  }

  private void urls(String from, String path, List<UrlRef> urls) {
    String module = WebPaths.module(path);
    for (UrlRef u : urls) {
      List<Handler> hits = match(module, u.url());
      for (Handler h : hits) {
        Map<String, String> attrs = new TreeMap<>();
        attrs.put("route.url", u.url());
        if (u.method() != null) {
          attrs.put("route.method", u.method());
        }
        if (hits.size() > 1) {
          attrs.put("java.resolution", "ambiguous");
        }
        edge(from, h.methodId(), EdgeKind.ROUTES_TO, path + ":" + u.line(), attrs);
      }
    }
  }

  private void literals(String from, String path, List<Literal> literals) {
    for (Literal l : literals) {
      route(from, l.value(), path + ":" + l.line());
    }
  }

  /** URL → 같은 모듈의 핸들러. 정확히 같음 → 확장자 뗀 것이 같음(Spring 접미 패턴) → 와일드카드·경로 변수. 상대 경로는 뒤가 맞는 것이 하나일 때만. */
  private List<Handler> match(String module, String url) {
    List<Handler> mine = handlers.stream().filter(h -> h.module().equals(module)).toList();
    if (!url.startsWith("/")) {
      List<Handler> tail = mine.stream().filter(h -> h.pattern().endsWith("/" + url)).toList();
      return tail.size() == 1 ? tail : List.of();
    }
    List<Handler> exact = mine.stream().filter(h -> h.pattern().equals(url)).toList();
    if (!exact.isEmpty()) {
      return exact;
    }
    String noExt = url.replaceFirst("\\.[A-Za-z0-9]+$", "");
    List<Handler> suffix = mine.stream().filter(h -> h.pattern().equals(noExt)).toList();
    if (!suffix.isEmpty()) {
      return suffix;
    }
    return mine.stream()
        .filter(h -> h.regex().matcher(url).matches() || h.regex().matcher(noExt).matches())
        .toList();
  }

  @Override
  public void routes(String from, String to, String where, Map<String, String> attrs) {
    edge(from, to, EdgeKind.ROUTES_TO, where, attrs);
  }

  // ---- 노드 ----

  /** 화면이 부르는 URL·거래코드 문자열 — 검색 필드 규칙(SearchFields: text.*) 으로 MCP search 가 "tx.do" 같은 조각을 찾는다. */
  @Override
  public boolean entry(
      String id,
      String name,
      String location,
      String type,
      String webPath,
      Map<String, String> extra) {
    Map<String, String> attrs = new TreeMap<>(extra);
    attrs.put("entry.type", type);
    attrs.put("web.path", webPath);
    return node(new CodeNode(id, NodeKind.ENTRYPOINT, LANGUAGE, name, location, attrs));
  }

  /** QUERY 노드와 READS·WRITES. 이미 같은 id 가 있으면(다른 파일의 같은 네임스페이스·id) 앞의 것을 남기고 false. */
  private boolean query(String path, Query q) {
    Map<String, String> attrs = q.attrs();
    String name = q.key() != null ? q.key() : q.id().substring(q.id().lastIndexOf('/') + 1);
    if (!node(new CodeNode(q.id(), NodeKind.QUERY, LANGUAGE, name, path + ":" + q.line(), attrs))) {
      return false;
    }
    for (TableRef t : q.tables()) {
      String table = bare(t.name());
      if (sequences.contains(table)) {
        continue;
      }
      String where = path + ":" + t.line();
      if (!declaredTables.containsKey(table)) {
        tableNode(table, where, "unknown", false);
      }
      Map<String, String> extra = new TreeMap<>();
      extra.put("crud", t.crud());
      if (t.columns() != null) {
        extra.put("sql.columns", t.columns());
      }
      edge(q.id(), "table:" + table, t.access(), where, extra);
    }
    return true;
  }

  private void tableNode(String table, String location, String kind, boolean declared) {
    Map<String, String> attrs = new TreeMap<>();
    attrs.put("table.kind", kind);
    attrs.put("table.declared", Boolean.toString(declared));
    attrs.putAll(PiiDdl.attributes(ddlColumns.get(PiiDdl.table(table))));
    node(new CodeNode("table:" + table, NodeKind.TABLE, LANGUAGE, table, location, attrs));
  }

  private boolean node(CodeNode n) {
    if (!nodeIds.add(n.id())) {
      return false;
    }
    nodes.add(n);
    return true;
  }

  private void edge(
      String from, String to, EdgeKind kind, String where, Map<String, String> extra) {
    Map<String, String> attrs = new TreeMap<>(extra);
    attrs.put("location", where);
    JavaLinker.putEdge(edges, new CodeEdge(from, to, kind, EdgeOrigin.STATIC, attrs));
  }

  private static String bare(String table) {
    return table.substring(table.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
  }
}
