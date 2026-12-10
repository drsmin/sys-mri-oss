package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.EdgeKind;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Java 소스 밖 파일(JSP·화면 XML·SQL 매퍼·Spring XML·거래 표·DDL)을 해석한 중간 결과(불변). 잇는 것은 {@link WebLinker}. */
final class WebModel {

  private WebModel() {}

  /** 문자열 리터럴 하나(거래코드·MCI ID 후보). */
  record Literal(String value, int line) {}

  /**
   * 화면이 부르는 URL 하나. 컨텍스트 경로({@code ${ctx}}·{@code <c:url>})는 벗겨 둔다.
   *
   * @param method 화면이 보내는 HTTP 메서드(폼 {@code method}·Ajax {@code type}·서브미션 {@code method}, 대문자).
   *     모르면 null
   */
  record UrlRef(String url, int line, String method) {}

  /**
   * SQL 이 건드리는 테이블 하나.
   *
   * @param access READS 또는 WRITES
   * @param crud C·R·U·D(MERGE 는 CU)
   * @param columns 쓰인 컬럼(쉼표, {@code *} = 전체). 모르면 null
   */
  record TableRef(String name, EdgeKind access, int line, String crud, String columns) {}

  /**
   * SQL 문장 하나(QUERY).
   *
   * @param id 노드 id({@code sqlmap:ns.id}, {@code jspsql:/경로#n})
   * @param key 코드에서 부르는 이름({@code ns.id}). JSP 안 SQL 은 null
   * @param line 문장이 시작하는 줄
   * @param sqlType SELECT·INSERT·UPDATE·DELETE·MERGE·CALL·OTHER
   * @param text 동적 태그·파라미터를 풀어 낸 SQL
   * @param parser {@code jsqlparser} 또는 해석 실패 시 {@code regex}
   * @param tables 테이블과 그 근거 줄
   * @param dynamic 동적 조건 태그 수(iBATIS {@code <isNotEmpty>}·MyBatis {@code <if>} 등, 포함 조각까지). JSP 안
   *     SQL 은 0
   * @param always 조건 태그를 모두 뺀(늘 실행되는 부분만 남긴) SQL(D-102). 동적 태그가 없거나 {@code text} 와 같으면 null
   * @param substs 문자열 치환({@code ${x}}·{@code $x$}) 이름(원문 순서·중복 없음, D-102)
   * @param handlers 타입 핸들러 {@code 매개변수|컬럼=핸들러}(D-120 — 암호화·마스킹 핸들러를 개인정보 점검이 본다)
   */
  record Query(
      String id,
      String key,
      int line,
      String sqlType,
      String text,
      String parser,
      List<TableRef> tables,
      int dynamic,
      String always,
      List<String> substs,
      List<String> handlers) {

    /** QUERY 노드 속성. */
    java.util.Map<String, String> attrs() {
      java.util.Map<String, String> attrs = new java.util.TreeMap<>();
      attrs.put("sql.type", sqlType);
      attrs.put("sql.parser", parser);
      attrs.put("text.sql", text); // 검색 필드 규칙(SearchFields: text.*) — MCP search 가 SQL 본문을 찾는다
      if (key != null) {
        attrs.put("sql.key", key);
      }
      if (dynamic > 0) {
        attrs.put("sql.dynamic", String.valueOf(dynamic));
      }
      if (always != null) {
        attrs.put("sql.always", always); // D-102: 조건 태그를 뺀 늘 실행되는 부분(조건 전부 선택·페이징 선택)
      }
      if (!substs.isEmpty()) {
        attrs.put("sql.subst", String.join(",", substs)); // D-102: ${x}·$x$ 이름
      }
      if (!handlers.isEmpty()) {
        attrs.put("sql.handlers", String.join(",", handlers)); // D-120
      }
      return attrs;
    }
  }

  /**
   * JSP 화면.
   *
   * @param webPath 웹앱 기준 경로({@code /WEB-INF/jsp/a.jsp})
   * @param entryLine ENTRYPOINT 위치: {@code <title>} 줄, 없으면 스크립트 밖 첫 HTML 태그 줄
   * @param title 제목(없으면 파일 이름)
   * @param urls 폼 action·링크·Ajax URL
   * @param literals 스크립트·스크립틀릿 안 문자열 리터럴
   * @param queries 스크립틀릿 JDBC SQL(파일 안 순서)
   * @param resources 화면이 읽는 정적 자원({@code <script src>}, 앱 기준 경로)
   * @param engine {@code jsp} 또는 {@code thymeleaf}(노드 id 접두 {@code jsp:}·{@code tpl:}, D-057)
   * @param includes 넣는 화면 — JSP 는 웹 경로, Thymeleaf 는 템플릿 이름(리졸버로 푼다, D-058)
   */
  record JspPage(
      String path,
      String webPath,
      int entryLine,
      String title,
      List<UrlRef> urls,
      List<Literal> literals,
      List<Query> queries,
      List<String> resources,
      String engine,
      List<String> includes)
      implements SourceUnit {}

  /**
   * XML 화면(RIA·XML 화면 B형). {@code prefix} 는 id 접두({@code ria}·{@code xscr}).
   *
   * @param urls 서브미션 action 같은 HTTP 호출
   * @param literals 내장 스크립트 안 문자열 리터럴
   * @param resources 화면이 읽는 정적 자원({@code src} 가 {@code /} 로 시작하는 것)
   */
  record ScreenPage(
      String path,
      String prefix,
      String webPath,
      int entryLine,
      String title,
      List<UrlRef> urls,
      List<Literal> literals,
      List<String> resources)
      implements SourceUnit {}

  /** iBATIS {@code <sqlMap>}·MyBatis {@code <mapper>} 파일. */
  record SqlMapFile(String path, String namespace, List<Query> statements) implements SourceUnit {}

  /**
   * Spring {@code <beans>} 파일.
   *
   * @param viewResolvers 뷰 이름 → 웹 경로 규칙({@code InternalResourceViewResolver}·{@code
   *     UrlBasedViewResolver} 빈의 prefix·suffix, {@code <mvc:jsp>}) — 적힌 순서(D-055)
   */
  record BeansFile(
      String path, List<Bean> beans, List<UrlMapping> urlMappings, List<ViewResolver> viewResolvers)
      implements SourceUnit {}

  /**
   * 뷰 이름 앞뒤에 붙여 웹 경로를 만드는 규칙 하나.
   *
   * @param tiles 타일즈 리졸버(뷰 이름 = 타일즈 정의 이름, prefix·suffix 대신 정의를 푼다, D-057)
   */
  record ViewResolver(String prefix, String suffix, int line, boolean tiles) {
    ViewResolver(String prefix, String suffix, int line) {
      this(prefix, suffix, line, false);
    }

    /**
     * 뷰 이름 → 웹 경로({@code forward:/x.jsp} 는 그 경로 그대로). prefix 가 {@code classpath:} 면 {@code
     * classpath:/…}(클래스패스 템플릿, D-057).
     */
    String resolve(String view) {
      if (view.startsWith("forward:")) {
        return view.substring("forward:".length());
      }
      if (prefix.startsWith("classpath:")) {
        String rest = prefix.substring("classpath:".length());
        return "classpath:" + ("/" + rest + view + suffix).replaceAll("/+", "/");
      }
      return ("/" + prefix + view + suffix).replaceAll("/+", "/");
    }
  }

  /** 타일즈 정의 파일({@code <tiles-definitions>}, D-057). */
  record TilesFile(String path, List<TilesDef> definitions) implements SourceUnit {}

  /**
   * 타일즈 정의 하나.
   *
   * @param name 정의 이름(와일드카드 {@code *}·{@code **}, {@code WILDCARD:}·{@code REGEXP:} 접두 가능)
   * @param template 템플릿 화면(없으면 null — extends 로 물려받는다)
   * @param parent extends 정의 이름(없으면 null)
   * @param attributes put-attribute 값(이름 순서대로, 화면 경로이거나 다른 정의 이름, {@code {1}} 자리표시자 가능)
   */
  record TilesDef(
      String name, String template, String parent, Map<String, String> attributes, int line) {}

  /**
   * 빈 하나: id·name·별칭 → 클래스.
   *
   * @param refs setter 주입 속성 이름 → 참조 빈 이름({@code <property ref>}·{@code <ref bean>}·{@code
   *     p:x-ref}). 값은 적힌 그대로라 {@code ${...}} 자리표시자일 수 있다
   */
  record Bean(List<String> names, String className, int line, Map<String, String> refs) {}

  /**
   * XML 로 건 URL → 핸들러. {@code BeanNameUrlHandlerMapping}({@code <bean name="/a.do">})이면 className
   * 이, {@code SimpleUrlHandlerMapping} 이면 beanName 이 있다.
   */
  record UrlMapping(String url, String beanName, String className, int line) {}

  /** 거래코드·MCI 인터페이스 표(코드 → 빈·메서드). */
  record RouteTable(String path, List<RouteEntry> entries) implements SourceUnit {}

  /**
   * 표 한 줄.
   *
   * @param attribute 엣지에 남길 속성 이름({@code tx.code}·{@code mci.id})
   * @param extra 엣지에 함께 남길 속성(MCI 는 {@code mci.protocol}·{@code mci.layout})
   */
  record RouteEntry(
      String attribute,
      String key,
      String bean,
      String method,
      int line,
      Map<String, String> extra) {}

  /**
   * 고정길이 전문 레이아웃 파일({@code <layout id><field name length/>…</layout>}).
   *
   * @param id 레이아웃 id(MCI 표의 {@code layout} 값)
   * @param declaredLength 뿌리의 {@code length}(없으면 -1)
   * @param direction 뿌리의 {@code direction}(request·response, 없으면 빈 문자열)
   * @param fields 필드 순서대로
   */
  record TelegramLayout(
      String path,
      String id,
      int line,
      int declaredLength,
      String direction,
      List<LayoutField> fields)
      implements SourceUnit {

    int length() {
      return fields.stream().mapToInt(LayoutField::length).sum();
    }
  }

  /**
   * 레이아웃 필드 하나.
   *
   * @param type 필드 형식(레이아웃의 {@code type}, 예 {@code AN} 문자·{@code N} 숫자). 없으면 빈 문자열
   */
  record LayoutField(String name, int length, String type, int line) {}

  /** DDL 스크립트(.sql): 테이블·뷰 선언과 시퀀스 이름, 컬럼 타입·주석(D-120 — 다른 파일의 {@code COMMENT ON} 도 이름으로 잇는다). */
  record DdlScript(
      String path,
      List<TableDecl> tables,
      Set<String> sequences,
      java.util.Map<
              String, java.util.Map<String, io.github.drsmin.sysmri.core.privacy.PiiDdl.Column>>
          columns)
      implements SourceUnit {}

  /** {@code CREATE TABLE|VIEW}. */
  record TableDecl(String name, int line, String kind) {}

  /**
   * Spring Boot 설정 파일({@code application*.properties}·{@code .yml})에서 뷰 리졸버에 쓰는 키만(D-058).
   *
   * @param values {@code spring.thymeleaf.prefix}·{@code spring.mvc.view.suffix} 같은 키 → 값
   */
  record AppProps(String path, java.util.Map<String, String> values) implements SourceUnit {}

  /** 이 플러그인이 읽었지만 그래프에 쓸 것이 없는 파일(pom.xml·web.xml 등). */
  record Ignored(String path) implements SourceUnit {}
}
