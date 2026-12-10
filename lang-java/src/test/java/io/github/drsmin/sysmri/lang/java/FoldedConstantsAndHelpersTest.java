package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 다른 상수를 이어 붙인 상수 접기·다른 클래스 도우미 메서드의 뷰 이름·식 조각 이름·커스텀 인자 리졸버(D-059). */
class FoldedConstantsAndHelpersTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JavaAnalyzer.Parsed> pipeline = new JavaAnalyzer().pipeline();
    List<JavaAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(pipeline.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return pipeline.link(parsed);
  }

  private static String views(LanguageAnalyzer.Result r, String id) {
    CodeNode n = r.nodes().stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
    return n.attributes().get("web.views");
  }

  private static final String RESOLVER =
      """
      <beans xmlns:p="http://www.springframework.org/schema/p">
        <bean class="org.springframework.web.servlet.view.InternalResourceViewResolver" p:prefix="/WEB-INF/jsp/" p:suffix=".jsp"/>
      </beans>
      """;

  private static final String[] SCREENS = {
    "ch/src/main/webapp/WEB-INF/config/servlet.xml", RESOLVER,
    "ch/src/main/webapp/WEB-INF/jsp/acct/list.jsp", "<div>목록</div>",
    "ch/src/main/webapp/WEB-INF/jsp/acct/balance.jsp", "<div>잔액</div>",
    "ch/src/main/webapp/WEB-INF/jsp/acct/detail.jsp", "<div>상세</div>",
    "ch/src/main/webapp/WEB-INF/jsp/acct/hist.jsp", "<div>내역</div>",
    "ch/src/main/webapp/WEB-INF/jsp/cmm/error.jsp", "<div>오류</div>",
  };

  private static String[] with(String... sources) {
    String[] all = new String[sources.length + SCREENS.length];
    System.arraycopy(sources, 0, all, 0, sources.length);
    System.arraycopy(SCREENS, 0, all, sources.length, SCREENS.length);
    return all;
  }

  @Test
  void 다른_상수를_이어_붙인_상수를_클래스를_넘어_접는다() {
    LanguageAnalyzer.Result r =
        analyze(
            with(
                "ch/src/main/java/c/Views.java",
                """
                package c;
                public interface Views {
                    String DIR = "acct/";
                    String LIST = DIR + "list";
                }
                """,
                "ch/src/main/java/c/more/Paths.java",
                """
                package c.more;
                import c.Views;
                public final class Paths {
                    public static final String BALANCE = Views.DIR + "balance";
                    public static final String DETAIL = (BALANCE + "/").replace("balance/", "detail");
                    public static final String LOOP_A = LOOP_B + "a";
                    public static final String LOOP_B = LOOP_A + "b";
                }
                """,
                "ch/src/main/java/c/K.java",
                """
                package c;
                import static c.Views.DIR;
                import c.more.Paths;
                @org.springframework.stereotype.Controller
                public class K {
                    private static final String HIST = DIR + "hi" + "st";
                    @org.springframework.web.bind.annotation.RequestMapping("/a.do") public String a() { return Views.LIST; }
                    @org.springframework.web.bind.annotation.RequestMapping("/b.do") public String b() { return Paths.BALANCE; }
                    @org.springframework.web.bind.annotation.RequestMapping("/c.do") public String c() { return HIST; }
                    @org.springframework.web.bind.annotation.RequestMapping("/d.do") public String d() { return Paths.DETAIL; }
                    @org.springframework.web.bind.annotation.RequestMapping("/e.do") public String e() { return Paths.LOOP_A; }
                }
                """));
    assertThat(views(r, "java:c.K#a")).isEqualTo("/WEB-INF/jsp/acct/list.jsp");
    assertThat(views(r, "java:c.K#b")).isEqualTo("/WEB-INF/jsp/acct/balance.jsp");
    assertThat(views(r, "java:c.K#c")).isEqualTo("/WEB-INF/jsp/acct/hist.jsp");
    // 메서드 호출이 낀 상수·서로 참조하는 상수는 모른다
    assertThat(views(r, "java:c.K#d")).isNull();
    assertThat(views(r, "java:c.K#e")).isNull();
  }

  @Test
  void 다른_클래스_도우미_메서드의_return_을_따라간다() {
    LanguageAnalyzer.Result r =
        analyze(
            with(
                "ch/src/main/java/c/ViewHelper.java",
                """
                package c;
                public class ViewHelper {
                    static final String DIR = "acct/";
                    public static String list() { return DIR + "list"; }
                    public String of(String type) {
                        if ("B".equals(type)) { return Pages.balance(); }
                        return type == null ? "acct/detail" : type;
                    }
                    public String loop() { return Pages.loop(); }
                }
                """,
                "ch/src/main/java/c/Pages.java",
                """
                package c;
                final class Pages {
                    static String balance() { return ViewHelper.DIR + "balance"; }
                    static String loop() { return new ViewHelper().loop(); }
                }
                """,
                "ch/src/main/java/c/Naming.java",
                """
                package c;
                public interface Naming { String name(); }
                """,
                "ch/src/main/java/c/BaseController.java",
                """
                package c;
                public abstract class BaseController {
                    protected String error() { return "cmm/error"; }
                }
                """,
                "ch/src/main/java/c/H.java",
                """
                package c;
                @org.springframework.stereotype.Controller
                public class H extends BaseController {
                    private final ViewHelper helper;
                    private Naming naming;
                    public H(ViewHelper helper) { this.helper = helper; }
                    @org.springframework.web.bind.annotation.RequestMapping("/a.do") public String a() { return ViewHelper.list(); }
                    @org.springframework.web.bind.annotation.RequestMapping("/b.do") public String b(String t) { return helper.of(t); }
                    @org.springframework.web.bind.annotation.RequestMapping("/c.do") public String c() { return error(); }
                    @org.springframework.web.bind.annotation.RequestMapping("/d.do") public String d() {
                        ViewHelper local = new ViewHelper();
                        return this.helper.loop() + local.of("x").trim() + naming.name();
                    }
                    @org.springframework.web.bind.annotation.RequestMapping("/e.do") public String e(int n) { return String.valueOf(n); }
                }
                """));
    assertThat(views(r, "java:c.H#a")).isEqualTo("/WEB-INF/jsp/acct/list.jsp");
    // 도우미 속 도우미까지, 매개변수를 돌려주는 갈래는 버린다
    assertThat(views(r, "java:c.H#b"))
        .isEqualTo("/WEB-INF/jsp/acct/balance.jsp\n/WEB-INF/jsp/acct/detail.jsp");
    // 상위 타입에서 물려받은 도우미
    assertThat(views(r, "java:c.H#c")).isEqualTo("/WEB-INF/jsp/cmm/error.jsp");
    // 서로 부르는 고리·호출 결과의 메서드·추상 메서드·라이브러리는 모른다
    assertThat(views(r, "java:c.H#d")).isNull();
    assertThat(views(r, "java:c.H#e")).isNull();
  }

  @Test
  void 식으로_정한_Thymeleaf_조각_이름은_판정_가능한_것만() {
    String html =
        """
        <div th:replace="~{'fragments/' + 'nav' :: nav}"></div>
        <div th:insert="~{|fragments/side| :: side}"></div>
        <div th:replace="~{${popup} ? 'fragments/pop' : 'fragments/full' :: body}"></div>
        <div th:replace="~{${popup} ? 'fragments/x' : ${other} :: body}"></div>
        <div th:replace="~{|fragments/${kind}| :: a}"></div>
        <div th:replace="~{${layout} ?: 'fragments/def' :: a}"></div>
        <div th:replace="~{'fragments/' + ${name} :: z}"></div>
        <div th:replace="~{:: local}"></div>
        """;
    assertThat(ScreenIncludes.thymeleaf(html))
        .containsExactly("fragments/nav", "fragments/side", "fragments/pop", "fragments/full");
  }

  private static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
  }

  private static final String LOGIN_USER =
      """
      package c;
      public class LoginUser {
          private String userId; private String branch;
          public void setUserId(String v) { userId = v; }
          public void setBranch(String v) { branch = v; }
      }
      """;

  private static final String CONTROLLER =
      """
      package c;
      import org.springframework.web.bind.annotation.*;
      @org.springframework.stereotype.Controller
      public class R {
          @RequestMapping("/a.do") public String a(LoginUser user, @CurrentCustomer String custNo, @RequestParam("q") String q) { return "x"; }
          @RequestMapping("/b.do") public String b(Strict s) { return "x"; }
      }
      """;

  /** && 로 이은 판정의 리졸버·자바 설정 등록·XML 등록. */
  private static final String[] STRICT_AND_CONFIG = {
    "ch/src/main/java/c/StrictResolver.java",
    """
            package c;
            public class StrictResolver implements org.springframework.web.method.support.HandlerMethodArgumentResolver {
                public boolean supportsParameter(org.springframework.core.MethodParameter p) {
                    return p.getParameterType() == Strict.class && p.hasParameterAnnotation(CurrentCustomer.class);
                }
                public Object resolveArgument(org.springframework.core.MethodParameter p, Object mav,
                        org.springframework.web.context.request.NativeWebRequest req, Object f) {
                    return req.getParameter("strict");
                }
            }
            """,
    "ch/src/main/java/c/WebConfig.java",
    """
            package c;
            public class WebConfig implements org.springframework.web.servlet.config.annotation.WebMvcConfigurer {
                private final CustomerResolver customer;
                public WebConfig(CustomerResolver customer) { this.customer = customer; }
                public void addArgumentResolvers(java.util.List<Object> resolvers) {
                    resolvers.add(customer);
                    resolvers.add(new StrictResolver());
                }
            }
            """,
    "ch/src/main/webapp/WEB-INF/config/servlet.xml",
    """
            <beans xmlns:mvc="http://www.springframework.org/schema/mvc">
              <mvc:annotation-driven>
                <mvc:argument-resolvers><bean class="c.LoginUserResolver"/></mvc:argument-resolvers>
              </mvc:annotation-driven>
            </beans>
            """
  };

  @Test
  void 등록된_커스텀_인자_리졸버가_읽는_요청_값을_붙이고_폼으로_풀지_않는다() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/LoginUser.java",
            LOGIN_USER,
            "ch/src/main/java/c/Strict.java",
            "package c; public class Strict { public void setCode(String v) {} }",
            "ch/src/main/java/c/CurrentCustomer.java",
            "package c; public @interface CurrentCustomer {}",
            "ch/src/main/java/c/R.java",
            CONTROLLER,
            "ch/src/main/java/c/LoginUserResolver.java",
            """
            package c;
            import org.springframework.web.method.support.HandlerMethodArgumentResolver;
            public class LoginUserResolver implements HandlerMethodArgumentResolver {
                public boolean supportsParameter(org.springframework.core.MethodParameter p) {
                    return LoginUser.class.isAssignableFrom(p.getParameterType());
                }
                public Object resolveArgument(org.springframework.core.MethodParameter p, Object mav,
                        org.springframework.web.context.request.NativeWebRequest req, Object f) {
                    LoginUser u = new LoginUser();
                    u.setUserId(req.getParameter("loginId"));
                    return u;
                }
            }
            """,
            "ch/src/main/java/c/CustomerResolver.java",
            """
            package c;
            public class CustomerResolver extends BaseResolver {
                public boolean supportsParameter(org.springframework.core.MethodParameter p) {
                    return p.hasParameterAnnotation(CurrentCustomer.class) || p.getParameterType() == Customer.class;
                }
                public Object resolveArgument(org.springframework.core.MethodParameter p, Object mav,
                        org.springframework.web.context.request.NativeWebRequest req, Object f) {
                    return req.getParameter("custNo");
                }
            }
            """,
            "ch/src/main/java/c/BaseResolver.java",
            "package c; public abstract class BaseResolver implements org.springframework.web.method.support.HandlerMethodArgumentResolver {}",
            STRICT_AND_CONFIG[0],
            STRICT_AND_CONFIG[1],
            STRICT_AND_CONFIG[2],
            STRICT_AND_CONFIG[3],
            STRICT_AND_CONFIG[4],
            STRICT_AND_CONFIG[5]);
    CodeNode a = node(r, "java:c.R#a");
    assertThat(a.attributes())
        .containsEntry("http.params", "q,loginId,custNo")
        .containsEntry("http.resolvers", "c.LoginUserResolver,c.CustomerResolver")
        .doesNotContainKey("http.forms");
    // && 로 이은 판정은 모르니 기본 바인딩(폼 객체) 그대로
    assertThat(node(r, "java:c.R#b").attributes())
        .containsEntry("http.params", "code")
        .doesNotContainKey("http.resolvers");
  }

  @Test
  void 등록이_보이지_않는_리졸버는_쓰지_않는다() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/LoginUser.java",
            LOGIN_USER,
            "ch/src/main/java/c/R.java",
            CONTROLLER,
            "ch/src/main/java/c/LoginUserResolver.java",
            """
            package c;
            public class LoginUserResolver implements org.springframework.web.method.support.HandlerMethodArgumentResolver {
                public boolean supportsParameter(org.springframework.core.MethodParameter p) {
                    return p.getParameterType().equals(LoginUser.class);
                }
                public Object resolveArgument(org.springframework.core.MethodParameter p, Object mav,
                        org.springframework.web.context.request.NativeWebRequest req, Object f) {
                    return req.getParameter("loginId");
                }
            }
            """);
    assertThat(node(r, "java:c.R#a").attributes())
        .containsEntry("http.params", "q,userId,branch")
        .doesNotContainKey("http.resolvers");
  }
}
