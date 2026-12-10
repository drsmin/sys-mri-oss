package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 변수로 정한 뷰 이름·화면 조각 include·Boot 설정 리졸버·컬렉션 속성·@InitBinder(D-058). */
class VariableViewsAndBindingTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JavaAnalyzer.Parsed> pipeline = new JavaAnalyzer().pipeline();
    List<JavaAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(pipeline.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return pipeline.link(parsed);
  }

  private static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
  }

  private static final String RESOLVER =
      """
      <beans xmlns:p="http://www.springframework.org/schema/p">
        <bean class="org.springframework.web.servlet.view.InternalResourceViewResolver" p:prefix="/WEB-INF/jsp/" p:suffix=".jsp"/>
      </beans>
      """;

  @Test
  void 지역_변수_상수_삼항_덧셈_도우미_메서드로_정한_뷰_이름을_따라간다() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/V.java",
            """
            package c;
            import static c.Views.DETAIL;
            import org.springframework.web.bind.annotation.*;
            import org.springframework.web.servlet.ModelAndView;
            @org.springframework.stereotype.Controller
            public class V {
                private static final String LIST = "acct/list";
                private static final String DIR = "acct/";
                @RequestMapping("/a.do") public String a(boolean popup) {
                    String view;
                    if (popup) { view = "acct/popup"; } else { view = LIST; }
                    return view;
                }
                @RequestMapping("/b.do") public String b(int n) { return n > 0 ? Views.MAIN : DETAIL; }
                @RequestMapping("/c.do") public ModelAndView c() {
                    ModelAndView mav = new ModelAndView();
                    String name = DIR + "hist";
                    mav.setViewName(name);
                    return mav;
                }
                @RequestMapping("/d.do") public String d(String type) { return viewOf(type); }
                private String viewOf(String type) {
                    switch (type) { case "A": return "acct/list"; default: return DIR + "detail"; }
                }
                @RequestMapping("/e.do") public String e(String next, java.util.Map<String, String> m) {
                    String done = "redirect:/a.do";
                    if (next != null) { return next; }
                    return m.isEmpty() ? done : m.get("v");
                }
            }
            """,
            "ch/src/main/java/c/Views.java",
            """
            package c;
            public interface Views { String MAIN = "main/main"; String DETAIL = "acct/detail"; }
            """,
            "ch/src/main/webapp/WEB-INF/config/servlet.xml",
            RESOLVER,
            "ch/src/main/webapp/WEB-INF/jsp/acct/list.jsp",
            "<div>목록</div>",
            "ch/src/main/webapp/WEB-INF/jsp/acct/popup.jsp",
            "<div>팝업</div>",
            "ch/src/main/webapp/WEB-INF/jsp/acct/detail.jsp",
            "<div>상세</div>",
            "ch/src/main/webapp/WEB-INF/jsp/acct/hist.jsp",
            "<div>내역</div>",
            "ch/src/main/webapp/WEB-INF/jsp/main/main.jsp",
            "<div>메인</div>");
    assertThat(node(r, "java:c.V#a").attributes())
        .containsEntry("web.views", "/WEB-INF/jsp/acct/popup.jsp\n/WEB-INF/jsp/acct/list.jsp");
    assertThat(node(r, "java:c.V#b").attributes())
        .containsEntry("web.views", "/WEB-INF/jsp/main/main.jsp\n/WEB-INF/jsp/acct/detail.jsp");
    assertThat(node(r, "java:c.V#c").attributes())
        .containsEntry("web.views", "/WEB-INF/jsp/acct/hist.jsp");
    assertThat(node(r, "java:c.V#d").attributes())
        .containsEntry("web.views", "/WEB-INF/jsp/acct/list.jsp\n/WEB-INF/jsp/acct/detail.jsp");
    // 매개변수·메서드 결과는 모르고, redirect: 는 다른 요청이다
    assertThat(node(r, "java:c.V#e").attributes()).doesNotContainKey("web.views");
  }

  @Test
  void JSP_include_를_따라가_그리는_화면에_더한다() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/P.java",
            """
            package c;
            @org.springframework.stereotype.Controller
            public class P {
                @org.springframework.web.bind.annotation.RequestMapping("/p.do") public String p() { return "acct/list"; }
            }
            """,
            "ch/src/main/webapp/WEB-INF/config/servlet.xml",
            RESOLVER,
            "ch/src/main/webapp/WEB-INF/jsp/acct/list.jsp",
            """
            <%@ include file="/WEB-INF/jsp/common/header.jsp" %>
            <%-- <jsp:include page="old.jsp"/> --%>
            <jsp:include page="../common/footer.jsp?x=1"/>
            <jsp:include page="${dynamic}"/>
            <div>목록</div>
            """,
            "ch/src/main/webapp/WEB-INF/jsp/common/header.jsp",
            "<c:import url=\"menu.jsp\"/><div>머리</div>",
            "ch/src/main/webapp/WEB-INF/jsp/common/menu.jsp",
            "<a href=\"/main.do\">메뉴</a>",
            "ch/src/main/webapp/WEB-INF/jsp/common/footer.jsp",
            "<%@ include file=\"/WEB-INF/jsp/acct/list.jsp\" %><div>꼬리</div>");
    assertThat(node(r, "jsp:/WEB-INF/jsp/acct/list.jsp").attributes())
        .containsEntry(
            "web.includes", "/WEB-INF/jsp/common/header.jsp\n/WEB-INF/jsp/common/footer.jsp");
    // include 속의 include 까지, 서로 넣어도 한 번씩
    assertThat(node(r, "java:c.P#p").attributes())
        .containsEntry(
            "web.views",
            String.join(
                "\n",
                "/WEB-INF/jsp/acct/list.jsp",
                "/WEB-INF/jsp/common/header.jsp",
                "/WEB-INF/jsp/common/menu.jsp",
                "/WEB-INF/jsp/common/footer.jsp"));
  }

  @Test
  void Thymeleaf_조각과_Boot_설정_파일의_리졸버_위치를_따른다() {
    LanguageAnalyzer.Result r =
        analyze(
            "bt/src/main/java/b/B.java",
            """
            package b;
            @org.springframework.stereotype.Controller
            public class B {
                @org.springframework.web.bind.annotation.GetMapping("/b.do") public String b() { return "hist"; }
                @org.springframework.web.bind.annotation.GetMapping("/j.do") public String j() { return "legacy"; }
            }
            """,
            "bt/src/main/resources/application.yml",
            """
            server:
              port: 8080
            spring:
              mvc:
                view:
                  prefix: /WEB-INF/views/
                  suffix: .jsp
              thymeleaf:
                prefix: classpath:/views/   # 기본 templates 대신
                suffix: ".html"
            """,
            "bt/src/main/resources/application-dev.properties",
            "spring.thymeleaf.prefix=classpath:/dev/",
            "bt/src/main/resources/views/hist.html",
            """
            <html xmlns:th="http://www.thymeleaf.org" xmlns:layout="http://www.ultraq.net.nz/thymeleaf/layout"
                  layout:decorate="~{layouts/default}">
            <div th:replace="~{fragments/header :: header}"></div>
            <div th:insert="fragments/footer :: footer"></div>
            <div th:replace="~{:: local}"></div>
            <div th:replace="${cond} ? ~{fragments/a :: x} : ~{fragments/b :: y}"></div>
            <div th:replace="~{'fragments/' + ${name} :: z}"></div>
            </html>
            """,
            "bt/src/main/resources/views/layouts/default.html",
            "<html xmlns:th=\"http://www.thymeleaf.org\"><body layout:fragment=\"content\"></body></html>",
            "bt/src/main/resources/views/fragments/header.html",
            "<div th:fragment=\"header\">머리</div>",
            "bt/src/main/resources/views/fragments/footer.html",
            "<div th:fragment=\"footer\">꼬리</div>",
            "bt/src/main/resources/views/fragments/a.html",
            "<div th:fragment=\"x\">가</div>",
            "bt/src/main/webapp/WEB-INF/views/legacy.jsp",
            "<div>옛 화면</div>");
    assertThat(node(r, "tpl:classpath:/views/hist.html").attributes())
        .containsEntry(
            "web.fragments",
            "layouts/default\nfragments/header\nfragments/footer\nfragments/a\nfragments/b");
    // spring.thymeleaf.prefix(기본 파일이 프로필 파일을 이긴다), 없는 조각(b)은 뺀다
    assertThat(node(r, "java:b.B#b").attributes())
        .containsEntry(
            "web.views",
            String.join(
                "\n",
                "classpath:/views/hist.html",
                "classpath:/views/layouts/default.html",
                "classpath:/views/fragments/header.html",
                "classpath:/views/fragments/footer.html",
                "classpath:/views/fragments/a.html"));
    // spring.mvc.view.prefix·suffix(Boot JSP)
    assertThat(node(r, "java:b.B#j").attributes())
        .containsEntry("web.views", "/WEB-INF/views/legacy.jsp");
  }

  @Test
  void 컬렉션_배열_Map_속성과_InitBinder_허용_금지_필드() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/F.java",
            """
            package c;
            import org.springframework.web.bind.WebDataBinder;
            import org.springframework.web.bind.annotation.*;
            @org.springframework.stereotype.Controller
            public class F {
                @InitBinder("order")
                public void order(WebDataBinder b) { b.setAllowedFields("custNo", "items*"); }
                @InitBinder("other")
                public void other(WebDataBinder b) { b.setAllowedFields("nothing"); }
                @RequestMapping("/o.do") public String o(@ModelAttribute("order") OrderForm f) { return "x"; }
                @RequestMapping("/p.do") public String p(OrderForm orderForm) { return "x"; }
            }
            """,
            "ch/src/main/java/c/Advice.java",
            """
            package c;
            @org.springframework.web.bind.annotation.ControllerAdvice
            public class Advice {
                @org.springframework.web.bind.annotation.InitBinder
                public void all(org.springframework.web.bind.WebDataBinder b) {
                    b.setDisallowedFields(new String[] {"ADMIN*", "*.secret"});
                }
            }
            """,
            "ch/src/main/java/c/OrderForm.java",
            """
            package c;
            public class OrderForm {
                public void setCustNo(String v) {}
                public void setAdminFlag(String v) {}
                public void setItems(java.util.List<Item> v) {}
                public void setRows(Item[] v) {}
                public void setTags(java.util.Set<String> v) {}
                public void setOpts(java.util.Map<String, String> v) {}
                public void setByCode(java.util.Map<String, Item> v) {}
                public void setRaw(java.util.List v) {}
            }
            """,
            "ch/src/main/java/c/Item.java",
            """
            package c;
            public class Item {
                public void setName(String v) {}
                public void setSecret(String v) {}
                public void setSub(Item v) {}
            }
            """);
    assertThat(node(r, "java:c.F#p").attributes())
        .containsEntry(
            "http.params", "custNo,items[0].name,rows[0].name,tags,opts[key],byCode[key].name");
    // @InitBinder("order") 허용 목록은 order 속성에만
    assertThat(node(r, "java:c.F#o").attributes())
        .containsEntry("http.params", "custNo,items[0].name");
  }
}
