package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 핸들러가 받는 폼 객체 요청 값과 타일즈·Thymeleaf 뷰(D-057). */
class FormsAndViewEnginesTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JavaAnalyzer.Parsed> pipeline = new JavaAnalyzer().pipeline();
    List<JavaAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(pipeline.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return pipeline.link(parsed);
  }

  private static CodeEdge edge(LanguageAnalyzer.Result r, String from, EdgeKind kind, String to) {
    return r.edges().stream()
        .filter(e -> e.from().equals(from) && e.kind() == kind && e.to().equals(to))
        .findFirst()
        .orElseThrow(() -> new AssertionError(from + " -" + kind + "-> " + to + " 없음"));
  }

  private static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
  }

  @Test
  void 폼_객체로_받는_요청_값을_setter_속성으로_http_params_에_붙인다() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/F.java",
            """
            package c;
            import org.springframework.web.bind.annotation.*;
            import c.form.HistForm;
            @org.springframework.stereotype.Controller
            public class F {
                @RequestMapping("/a.do")
                public String a(@ModelAttribute("f") HistForm form, @RequestParam("page") int page,
                                org.springframework.ui.Model model, javax.servlet.http.HttpServletRequest req) {
                    return "x";
                }
                @RequestMapping("/b.do")
                public String b(@javax.validation.Valid HistForm form, @RequestBody Body body) { return "x"; }
                @RequestMapping("/c.do")
                public String c(java.util.Map<String, Object> m, String raw) { return "x"; }
            }
            """,
            "ch/src/main/java/c/form/BaseForm.java",
            """
            package c.form;
            public class BaseForm {
                private String custNo;
                public void setCustNo(String custNo) { this.custNo = custNo; }
                public static void setGlobal(String g) {}
            }
            """,
            "ch/src/main/java/c/form/HistForm.java",
            """
            package c.form;
            public class HistForm extends BaseForm {
                public void setAcctNo(String v) {}
                public void setFromDt(java.util.Date v) {}
                public void setAmount(long v) {}
                public void setURL(String v) {}
                public void setKind(Kind k) {}
                public void setAddr(Addr a) {}
                public void setItems(java.util.List<String> items) {}
                public void setTwo(String a, String b) {}
            }
            """,
            "ch/src/main/java/c/form/Kind.java",
            "package c.form; public enum Kind { A, B }",
            "ch/src/main/java/c/form/Addr.java",
            """
            package c.form;
            public class Addr { public void setZip(String z) {} public void setOwner(HistForm f) {} }
            """,
            "ch/src/main/java/c/Body.java",
            "package c; public class Body { public void setX(String x) {} }");
    assertThat(node(r, "java:c.F#a").attributes())
        .containsEntry("http.params", "page,acctNo,fromDt,amount,URL,kind,addr.zip,items,custNo")
        .containsEntry(
            "http.forms", "c.form.HistForm: acctNo,fromDt,amount,URL,kind,addr.zip,items,custNo");
    // @Valid 만 붙은 폼도 폼, @RequestBody 는 아니다
    assertThat(node(r, "java:c.F#b").attributes())
        .containsEntry(
            "http.forms", "c.form.HistForm: acctNo,fromDt,amount,URL,kind,addr.zip,items,custNo");
    // 소스 밖 타입(Map·String)은 폼이 아니다
    assertThat(node(r, "java:c.F#c").attributes())
        .doesNotContainKey("http.forms")
        .doesNotContainKey("http.params");
  }

  @Test
  void 타일즈_정의를_풀어_템플릿과_본문_화면을_뷰로_잇는다() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/T.java",
            """
            package c;
            import org.springframework.web.bind.annotation.*;
            @org.springframework.stereotype.Controller
            public class T {
                @RequestMapping("/main.do") public String main() { return "main"; }
                @RequestMapping("/hist.do") public String hist() { return "transfer/hist"; }
                @RequestMapping("/raw.do") public String raw() { return "plain/raw"; }
                @RequestMapping("/deep.do") public String deep() { return "admin/user/list"; }
            }
            """,
            "ch/src/main/webapp/WEB-INF/config/servlet.xml",
            """
            <beans xmlns:p="http://www.springframework.org/schema/p">
              <bean class="org.springframework.web.servlet.view.UrlBasedViewResolver" p:order="1">
                <property name="viewClass" value="org.springframework.web.servlet.view.tiles3.TilesView"/>
              </bean>
              <bean class="org.springframework.web.servlet.view.InternalResourceViewResolver" p:prefix="/WEB-INF/jsp/" p:suffix=".jsp"/>
            </beans>
            """,
            "ch/src/main/webapp/WEB-INF/tiles/tiles-defs.xml",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE tiles-definitions PUBLIC "-//Apache Software Foundation//DTD Tiles Configuration 3.0//EN" "http://tiles.apache.org/dtds/tiles-config_3_0.dtd">
            <tiles-definitions>
              <definition name="base" template="/WEB-INF/layout/base.jsp">
                <put-attribute name="title" value="은행"/>
                <put-attribute name="header" value="/WEB-INF/layout/header.jsp"/>
                <put-attribute name="body" value=""/>
              </definition>
              <definition name="main" extends="base">
                <put-attribute name="body" value="/WEB-INF/jsp/main/main.jsp"/>
              </definition>
              <definition name="popup" template="/WEB-INF/layout/popup.jsp"/>
              <definition name="**/list" extends="popup">
                <put-attribute name="body">/WEB-INF/jsp/{1}/list.jsp</put-attribute>
              </definition>
              <definition name="*/*" extends="base">
                <put-attribute name="body" value="/WEB-INF/jsp/{1}/{2}.jsp"/>
              </definition>
            </tiles-definitions>
            """,
            "ch/src/main/webapp/WEB-INF/layout/base.jsp",
            "<html><tiles:insertAttribute name=\"body\"/></html>",
            "ch/src/main/webapp/WEB-INF/layout/header.jsp",
            "<div>머리</div>",
            "ch/src/main/webapp/WEB-INF/layout/popup.jsp",
            "<html>팝업</html>",
            "ch/src/main/webapp/WEB-INF/jsp/main/main.jsp",
            "<div>메인</div>",
            "ch/src/main/webapp/WEB-INF/jsp/transfer/hist.jsp",
            "<div>내역</div>",
            "ch/src/main/webapp/WEB-INF/jsp/admin/user/list.jsp",
            "<div>사용자</div>",
            "ch/src/main/webapp/WEB-INF/jsp/plainraw.jsp",
            "<div>정의 없음</div>");
    String base = "/WEB-INF/layout/base.jsp\n/WEB-INF/layout/header.jsp\n";
    assertThat(node(r, "java:c.T#main").attributes())
        .containsEntry("web.views", base + "/WEB-INF/jsp/main/main.jsp");
    assertThat(node(r, "java:c.T#hist").attributes())
        .containsEntry("web.views", base + "/WEB-INF/jsp/transfer/hist.jsp");
    assertThat(node(r, "java:c.T#deep").attributes())
        .containsEntry("web.views", "/WEB-INF/layout/popup.jsp\n/WEB-INF/jsp/admin/user/list.jsp");
    // 정의가 * / * 에 맞아도 본문 화면이 없으면 템플릿만, 다음 리졸버로 넘기지 않는다
    assertThat(node(r, "java:c.T#raw").attributes()).containsEntry("web.views", base.strip());
  }

  @Test
  void Thymeleaf_템플릿을_화면으로_읽고_뷰_이름을_템플릿에_잇는다() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/H.java",
            """
            package c;
            import org.springframework.web.bind.annotation.*;
            @org.springframework.stereotype.Controller
            @RequestMapping("/hist")
            public class H {
                @GetMapping("/form.do") public String form() { return "transfer/hist"; }
                @PostMapping("/list.json") @ResponseBody public Object list(@RequestParam String acctNo) { return null; }
                @PostMapping("/save.do") public String save() { return "redirect:/hist/form.do"; }
            }
            """,
            "ch/src/main/resources/templates/transfer/hist.html",
            """
            <!DOCTYPE html>
            <html xmlns:th="http://www.thymeleaf.org">
            <head><title>이체 내역</title>
            <script th:src="@{/js/app.js}"></script>
            <script th:inline="javascript">
            $.ajax({ url: /*[[@{/hist/list.json}]]*/ '/x', type: "POST" });
            </script></head>
            <body>
            <form action="#" th:action="@{/hist/save.do}" method="post"></form>
            <a th:href="@{/hist/form.do(acctNo=${acctNo})}">다시</a>
            </body></html>
            """,
            "ch/src/main/resources/static/plain.html",
            "<html>정적</html>",
            "ad/src/main/java/a/A.java",
            """
            package a;
            @org.springframework.stereotype.Controller
            public class A { @org.springframework.web.bind.annotation.RequestMapping("/a.do") public String a() { return "list"; } }
            """,
            "ad/src/main/webapp/WEB-INF/spring/servlet.xml",
            """
            <beans>
              <bean id="tr" class="org.thymeleaf.spring5.templateresolver.SpringResourceTemplateResolver">
                <property name="prefix" value="/WEB-INF/templates/"/>
                <property name="suffix" value=".html"/>
              </bean>
              <bean class="org.thymeleaf.spring5.view.ThymeleafViewResolver"/>
            </beans>
            """,
            "ad/src/main/webapp/WEB-INF/templates/list.html",
            "<html xmlns:th=\"http://www.thymeleaf.org\"><body th:text=\"${x}\">목록</body></html>");
    String tpl = "tpl:classpath:/templates/transfer/hist.html";
    assertThat(node(r, tpl).attributes())
        .containsEntry("entry.type", "thymeleaf")
        .containsEntry("web.resources", "/js/app.js");
    assertThat(edge(r, tpl, EdgeKind.ROUTES_TO, "java:c.H#list").attributes())
        .containsEntry("route.method", "POST");
    assertThat(edge(r, tpl, EdgeKind.ROUTES_TO, "java:c.H#save").attributes())
        .containsEntry("route.method", "POST");
    assertThat(edge(r, tpl, EdgeKind.ROUTES_TO, "java:c.H#form").attributes())
        .containsEntry("route.method", "GET");
    assertThat(node(r, "java:c.H#form").attributes())
        .containsEntry("web.views", "classpath:/templates/transfer/hist.html");
    // th: 없는 정적 HTML 은 화면이 아니다
    assertThat(r.nodes()).noneMatch(n -> n.id().contains("plain.html"));
    assertThat(node(r, "java:a.A#a").attributes())
        .containsEntry("web.views", "/WEB-INF/templates/list.html");
  }
}
