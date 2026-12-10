package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Java 밖 파일(JSP·화면·매퍼·Spring XML·거래 표·DDL)을 잇는 규칙(D-017). 벤치마크에 없는 변형을 여기서 고정한다. */
class WebLinkerTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JavaAnalyzer.Parsed> pipeline = new JavaAnalyzer().pipeline();
    List<JavaAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(pipeline.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return pipeline.link(parsed);
  }

  private static List<String> edges(LanguageAnalyzer.Result r, EdgeKind kind) {
    return r.edges().stream()
        .filter(e -> e.kind() == kind)
        .map(e -> e.from() + " -> " + e.to() + " @" + e.attributes().get("location"))
        .toList();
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
  void MyBatis_매퍼의_동적_태그와_include_를_풀어_테이블과_줄을_찾는다() {
    var r =
        analyze(
            "db/schema.sql",
            """
            CREATE TABLE TB_A (ID NUMBER);
            -- CREATE TABLE TB_COMMENTED (X NUMBER);
            CREATE SEQUENCE SEQ_A;
            """,
            "m/src/main/resources/AMapper.xml",
            """
            <mapper namespace="a.AMapper">
              <sql id="from">FROM TB_A A
                JOIN TB_B B ON B.ID = A.ID</sql>
              <select id="find">
                SELECT A.ID
                <include refid="from"/>
                <where>
                  <if test="id != null">A.ID = #{id}</if>
                </where>
                ORDER BY ${sort}
              </select>
              <insert id="add">
                <selectKey keyProperty="id" order="BEFORE">SELECT SEQ_A.NEXTVAL FROM DUAL</selectKey>
                INSERT INTO TB_A (ID) SELECT ID FROM TB_C
              </insert>
            </mapper>
            """);
    assertThat(edges(r, EdgeKind.READS))
        .containsExactly(
            "sqlmap:a.AMapper.find -> table:TB_A @m/src/main/resources/AMapper.xml:2",
            "sqlmap:a.AMapper.find -> table:TB_B @m/src/main/resources/AMapper.xml:3",
            "sqlmap:a.AMapper.add -> table:TB_C @m/src/main/resources/AMapper.xml:14");
    assertThat(edges(r, EdgeKind.WRITES))
        .containsExactly("sqlmap:a.AMapper.add -> table:TB_A @m/src/main/resources/AMapper.xml:14");
    assertThat(node(r, "sqlmap:a.AMapper.find").attributes())
        .containsEntry("sql.parser", "jsqlparser")
        .containsEntry("sql.type", "SELECT");
    assertThat(node(r, "table:TB_A").location()).isEqualTo("db/schema.sql:1");
    assertThat(node(r, "table:TB_B").attributes()).containsEntry("table.declared", "false");
    assertThat(r.nodes()).noneMatch(n -> n.id().equals("table:TB_COMMENTED"));
  }

  @Test
  void iBATIS_dynamic_은_첫_prepend_를_지워_파싱한다() {
    var r =
        analyze(
            "x/Acc_SqlMap.xml",
            """
            <sqlMap namespace="acc">
              <select id="list">
                SELECT * FROM TB_ACC
                <dynamic prepend="WHERE">
                  <isNotEmpty prepend="AND" property="a">A = #a#</isNotEmpty>
                  <isNotEmpty prepend="AND" property="b">B = #b#</isNotEmpty>
                </dynamic>
              </select>
            </sqlMap>
            """);
    assertThat(node(r, "sqlmap:acc.list").attributes())
        .containsEntry("sql.parser", "jsqlparser")
        .containsEntry("text.sql", "SELECT * FROM TB_ACC WHERE A = ? AND B = ?");
  }

  @Test
  void 파서가_못_읽는_SQL_은_정규식으로_테이블을_찾고_표시한다() {
    var r =
        analyze(
            "x/B_SqlMap.xml",
            """
            <sqlMap namespace="b">
              <select id="odd">SELECT /*+ VENDOR HINT */ X FROM TB_X WHERE ROWNUM ~~ 3 JOIN TB_Y ON 1=1</select>
            </sqlMap>
            """);
    assertThat(node(r, "sqlmap:b.odd").attributes()).containsEntry("sql.parser", "regex");
    assertThat(edges(r, EdgeKind.READS)).hasSize(2);
  }

  @Test
  void SQL_id_상수와_정적_import_상수도_EXECUTES_로_잇는다() {
    var r =
        analyze(
            "x/Sql.java",
            """
            package p;
            public interface Sql { String FIND = "acc.list"; }
            """,
            "x/Dao.java",
            """
            package p;
            import static p.Sql.FIND;
            public class Dao {
                private static final String COUNT = "acc.count";
                Object q;
                public void find() { q.toString(); run(FIND); }
                public void count() { run(COUNT); }
                public void none() { String local = "acc.list"; run(local); }
                void run(String id) {}
            }
            """,
            "x/Acc_SqlMap.xml",
            """
            <sqlMap namespace="acc">
              <select id="list">SELECT 1 FROM TB_ACC</select>
              <select id="count">SELECT COUNT(*) FROM TB_ACC</select>
            </sqlMap>
            """);
    assertThat(edges(r, EdgeKind.EXECUTES))
        .containsExactly(
            "java:p.Dao#find -> sqlmap:acc.list @x/Dao.java:6",
            "java:p.Dao#count -> sqlmap:acc.count @x/Dao.java:7");
  }

  @Test
  void 중첩_클래스_상수와_리터럴을_이어_붙인_SQL_id_도_EXECUTES_로_잇는다() {
    var r =
        analyze(
            "x/GEConstant.java",
            """
            package p.c;
            public class GEConstant {
                public static class API_DIV { public static final String AR = "GAR"; }
            }
            """,
            "x/ArController.java",
            """
            package p;
            import p.c.GEConstant;
            import p.c.GEConstant.API_DIV;
            public class ArController {
                Object dao;
                public void get(String id) { run(API_DIV.AR + ".GAR0120", id); }
                public void list() { run(GEConstant.API_DIV.AR + "." + "GAR0121", null); }
                public void none(String div) { run(div + ".GAR0120", null); }
                void run(String sqlId, Object p) {}
            }
            """,
            "x/ar.xml",
            """
            <mapper namespace="GAR">
              <select id="GAR0120">SELECT 1 FROM TB_AR</select>
              <select id="GAR0121">SELECT 2 FROM TB_AR</select>
            </mapper>
            """);
    assertThat(edges(r, EdgeKind.EXECUTES))
        .containsExactly(
            "java:p.ArController#get -> sqlmap:GAR.GAR0120 @x/ArController.java:6",
            "java:p.ArController#list -> sqlmap:GAR.GAR0121 @x/ArController.java:7");
  }

  @Test
  void 거래_표의_빈은_XML_이_없으면_어노테이션_이름으로_푼다() {
    var r =
        analyze(
            "core/src/main/java/s/PayServiceImpl.java",
            """
            package s;
            @org.springframework.stereotype.Service("payService")
            public class PayServiceImpl extends Base { }
            """,
            "core/src/main/java/s/Base.java",
            """
            package s;
            public class Base { public void pay(Object in) {} }
            """,
            "core/src/main/java/s/RefundService.java",
            """
            package s;
            @org.springframework.stereotype.Service
            public class RefundService { public void refund(Object in) {} }
            """,
            "core/src/main/resources/tx.xml",
            """
            <tx-mappings>
              <tx code="PY0001" bean="payService" method="pay"/>
              <tx code="RF0001" bean="refundService" method="refund"/>
              <tx code="XX0001" bean="nobody" method="run"/>
            </tx-mappings>
            """,
            "ch/src/main/java/c/PayController.java",
            """
            package c;
            public class PayController {
                Object client;
                public void pay() { call("PY0001"); call("RF0001"); call("XX0001"); }
                void call(String code) {}
            }
            """);
    CodeEdge pay = edge(r, "java:c.PayController#pay", EdgeKind.ROUTES_TO, "java:s.Base#pay");
    assertThat(pay.attributes()).containsEntry("tx.code", "PY0001");
    edge(r, "java:c.PayController#pay", EdgeKind.ROUTES_TO, "java:s.RefundService#refund");
    assertThat(edges(r, EdgeKind.ROUTES_TO)).hasSize(2);
    // 거래 표 자체도 백엔드 메서드 속성으로 남는다(D-055) — 채널이 안 불러도 게이트웨이 판정 사례 재료
    assertThat(node(r, "java:s.Base#pay").attributes())
        .containsEntry("gateway.routes", "tx.code=PY0001");
    assertThat(node(r, "java:s.RefundService#refund").attributes())
        .containsEntry("gateway.routes", "tx.code=RF0001");
  }

  @Test
  void JSP_URL_은_같은_모듈의_컨트롤러로만_잇는다() {
    var r =
        analyze(
            "ch/src/main/java/c/ListController.java",
            """
            package c;
            @org.springframework.stereotype.Controller
            @org.springframework.web.bind.annotation.RequestMapping("/acc")
            public class ListController {
                @org.springframework.web.bind.annotation.RequestMapping("/list")
                public String list() { return "x"; }
                @org.springframework.web.bind.annotation.GetMapping({"/view/{id}.do", "/show.do"})
                public String view() { return "x"; }
            }
            """,
            "core/src/main/java/g/Gateway.java",
            """
            package g;
            @org.springframework.stereotype.Controller
            public class Gateway {
                @org.springframework.web.bind.annotation.RequestMapping("/tx.do")
                public void handle() {}
            }
            """,
            "ch/src/main/webapp/WEB-INF/jsp/acc/list.jsp",
            """
            <%@ page contentType="text/html; charset=UTF-8" %>
            <!-- <form action="/acc/commented.do"> -->
            <form action="<c:url value='/acc/list.do'/>">
            <a href="${ctx}/acc/view/7.do?x=1">보기</a>
            <script>
            $.post('show.do', {});
            $.ajax({ url: BASE + "/tx.do" });
            location.href = "/tx.do";
            </script>
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .containsExactly(
            "jsp:/WEB-INF/jsp/acc/list.jsp -> java:c.ListController#list @ch/src/main/webapp/WEB-INF/jsp/acc/list.jsp:3",
            "jsp:/WEB-INF/jsp/acc/list.jsp -> java:c.ListController#view @ch/src/main/webapp/WEB-INF/jsp/acc/list.jsp:4");
    CodeNode page = node(r, "jsp:/WEB-INF/jsp/acc/list.jsp");
    assertThat(page.location()).endsWith("list.jsp:3"); // 제목이 없으면 주석 밖 첫 태그
  }

  @Test
  void 화면이_없는_시스템은_핸들러가_API_진입점이고_Quartz_잡은_배치_진입점이다() {
    var r =
        analyze(
            "src/main/java/a/CodeController.java",
            """
            package a;
            @org.springframework.stereotype.Controller
            @org.springframework.web.bind.annotation.RequestMapping("/set")
            public class CodeController {
                private org.mybatis.spring.SqlSessionTemplate dao;
                @org.springframework.web.bind.annotation.ResponseBody
                @org.springframework.web.bind.annotation.RequestMapping("/code/list")
                public Object list() { return dao.selectList("set.code.list"); }
                @org.springframework.web.bind.annotation.GetMapping("/alive")
                public String alive() { return "ok"; }
                @org.springframework.web.bind.annotation.PostMapping("/alive")
                public String post() { return "ok"; }
            }
            """,
            "src/main/java/a/SyncJob.java",
            """
            package a;
            public class SyncJob extends org.springframework.scheduling.quartz.QuartzJobBean {
                protected void executeInternal(org.quartz.JobExecutionContext c) { helper(); }
                void helper() {}
            }
            """,
            "src/main/resources/mybatis/code.xml",
            """
            <mapper namespace="set.code">
              <select id="list">SELECT CD FROM TC_CD</select>
            </mapper>
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .containsExactlyInAnyOrder(
            "api:/set/code/list -> java:a.CodeController#list @src/main/java/a/CodeController.java:8",
            "api:/set/alive#alive -> java:a.CodeController#alive @src/main/java/a/CodeController.java:10",
            "api:/set/alive#post -> java:a.CodeController#post @src/main/java/a/CodeController.java:12",
            "batch:a.SyncJob -> java:a.SyncJob#executeInternal @src/main/java/a/SyncJob.java:3");
    CodeNode api = node(r, "api:/set/code/list");
    assertThat(api.attributes())
        .containsEntry("entry.type", "api")
        .containsEntry("http.verbs", "ANY");
    assertThat(node(r, "api:/set/alive#post").name()).isEqualTo("POST /set/alive");
    assertThat(node(r, "batch:a.SyncJob").attributes()).containsEntry("entry.type", "batch");
  }

  @Test
  void 화면_주도_시스템에서도_화면이_안_부르는_RestController_클래스는_API_진입점이다() {
    var r =
        analyze(
            "src/main/java/a/WebController.java",
            """
            package a;
            @org.springframework.stereotype.Controller
            public class WebController {
                @org.springframework.web.bind.annotation.GetMapping("/main.do")
                public String main() { return "main"; }
                @org.springframework.web.bind.annotation.GetMapping("/redirect.do")
                public String redirect() { return "redirect:/main.do"; }
            }
            """,
            "src/main/java/a/AppApi.java",
            """
            package a;
            @org.springframework.web.bind.annotation.RestController
            @org.springframework.web.bind.annotation.RequestMapping("/v1/home")
            public class AppApi {
                @org.springframework.web.bind.annotation.GetMapping("/list")
                public Object list() { return null; }
            }
            """,
            "src/main/java/a/AdminApi.java",
            """
            package a;
            @org.springframework.web.bind.annotation.RestController
            public class AdminApi {
                @org.springframework.web.bind.annotation.PostMapping("/admin/save")
                public Object save() { return null; }
                @org.springframework.web.bind.annotation.PostMapping("/admin/other")
                public Object other() { return null; }
            }
            """,
            "src/main/webapp/WEB-INF/jsp/main.jsp",
            """
            <a href="/main.do">메인</a>
            <script>$.ajax({ url: "/admin/save", type: "POST" });</script>
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .filteredOn(e -> e.startsWith("api:"))
        .containsExactly("api:/v1/home/list -> java:a.AppApi#list @src/main/java/a/AppApi.java:6");
  }

  @Test
  void 핸들러에_HTTP_경로와_파라미터를_화면_엣지에_메서드를_화면에_정적_자원을_붙인다() {
    var r =
        analyze(
            "ch/src/main/java/c/HistController.java",
            """
            package c;
            import org.springframework.web.bind.annotation.*;
            @org.springframework.stereotype.Controller
            @RequestMapping("/hist")
            public class HistController {
                @RequestMapping(value = "/list.json", method = RequestMethod.POST)
                public Object list(@RequestParam("acctNo") String a, @RequestParam(name = "fromDt", required = false) String f,
                                   @RequestParam String toDt) { return null; }
                @RequestMapping("/form.do")
                public String form(javax.servlet.http.HttpServletRequest req) { req.getParameter("custNo"); return "x"; }
                @GetMapping("/view.do")
                public String view() { return "x"; }
                @RequestMapping(value = "/both.do", method = {RequestMethod.GET, RequestMethod.POST})
                public String both() { return "x"; }
            }
            """,
            "ch/src/main/webapp/WEB-INF/jsp/hist.jsp",
            """
            <script src="${ctx}/js/app.js"></script>
            <script src="//cdn.example.com/x.js"></script>
            <form name="f" action="<c:url value='/hist/form.do'/>" method="post">
            <a href="/hist/view.do">보기</a>
            <script>
            $.ajax({ url: "${ctx}/hist/list.json", type: "POST", data: {} });
            </script>
            """,
            "ch/src/main/webapp/screens/A.xml",
            """
            <Screen id="A"><script src="/screens/lib/a.js"/><submission action="/hist/form.do" method="get"/></Screen>
            """);
    CodeNode list = node(r, "java:c.HistController#list");
    assertThat(list.attributes())
        .containsEntry("http.routes", "POST /hist/list.json")
        .containsEntry("http.params", "acctNo,fromDt,toDt");
    assertThat(node(r, "java:c.HistController#form").attributes())
        .containsEntry("http.routes", "ANY /hist/form.do")
        .containsEntry("http.params", "custNo");
    assertThat(node(r, "java:c.HistController#view").attributes())
        .containsEntry("http.routes", "GET /hist/view.do")
        .doesNotContainKey("http.params");
    assertThat(node(r, "java:c.HistController#both").attributes())
        .containsEntry("http.routes", "GET /hist/both.do\nPOST /hist/both.do");
    String jsp = "jsp:/WEB-INF/jsp/hist.jsp";
    assertThat(edge(r, jsp, EdgeKind.ROUTES_TO, "java:c.HistController#form").attributes())
        .containsEntry("route.method", "POST");
    assertThat(edge(r, jsp, EdgeKind.ROUTES_TO, "java:c.HistController#view").attributes())
        .containsEntry("route.method", "GET");
    assertThat(edge(r, jsp, EdgeKind.ROUTES_TO, "java:c.HistController#list").attributes())
        .containsEntry("route.method", "POST");
    assertThat(node(r, jsp).attributes()).containsEntry("web.resources", "/js/app.js");
    CodeNode screen =
        r.nodes().stream()
            .filter(n -> "/screens/A.xml".equals(n.attributes().get("web.path")))
            .findFirst()
            .orElseThrow();
    assertThat(screen.attributes()).containsEntry("web.resources", "/screens/lib/a.js");
    assertThat(edge(r, screen.id(), EdgeKind.ROUTES_TO, "java:c.HistController#form").attributes())
        .containsEntry("route.method", "GET");
  }

  @Test
  void 핸들러가_고르는_뷰_이름을_뷰_리졸버로_WEB_INF_화면에_잇는다() {
    LanguageAnalyzer.Result r =
        analyze(
            "ch/src/main/java/c/V.java",
            """
            package c;
            import org.springframework.web.bind.annotation.*;
            import org.springframework.web.servlet.ModelAndView;
            @org.springframework.stereotype.Controller
            public class V {
                @RequestMapping("/a.do")
                public String a(boolean x) {
                    java.util.function.Supplier<String> s = () -> { return "lambda/view"; };
                    if (x) { return "redirect:/b.do"; }
                    return "acc/list";
                }
                @RequestMapping("/b.do")
                public ModelAndView b() { return new ModelAndView("acc/detail"); }
                @RequestMapping("/c.do")
                public ModelAndView c() { ModelAndView m = new ModelAndView(); m.setViewName("nojsp/x"); return m; }
                @RequestMapping("/d.do")
                public String d() { return "forward:/WEB-INF/raw/d.jsp"; }
            }
            """,
            "ch/src/main/webapp/WEB-INF/config/servlet.xml",
            """
            <beans xmlns:p="http://www.springframework.org/schema/p">
              <bean class="org.springframework.web.servlet.view.InternalResourceViewResolver">
                <property name="prefix" value="/WEB-INF/jsp/"/>
                <property name="suffix"><value>.jsp</value></property>
              </bean>
            </beans>
            """,
            "ch/src/main/webapp/WEB-INF/jsp/acc/list.jsp",
            "<html>목록</html>",
            "ch/src/main/webapp/WEB-INF/jsp/acc/detail.jsp",
            "<html>상세</html>",
            "ch/src/main/webapp/WEB-INF/raw/d.jsp",
            "<html>d</html>",
            "other/src/main/webapp/WEB-INF/jsp/nojsp/x.jsp",
            "<html>다른 모듈</html>");
    assertThat(node(r, "java:c.V#a").attributes())
        .containsEntry("web.views", "/WEB-INF/jsp/acc/list.jsp");
    assertThat(node(r, "java:c.V#b").attributes())
        .containsEntry("web.views", "/WEB-INF/jsp/acc/detail.jsp");
    // 같은 모듈에 화면이 없는 뷰 이름은 잇지 않는다
    assertThat(node(r, "java:c.V#c").attributes()).doesNotContainKey("web.views");
    assertThat(node(r, "java:c.V#d").attributes()).containsEntry("web.views", "/WEB-INF/raw/d.jsp");
  }

  @Test
  void Spring_XML_URL_매핑을_핸들러_메서드로_푼다() {
    var r =
        analyze(
            "w/src/main/java/c/OldController.java",
            """
            package c;
            public class OldController {
                protected Object handleRequestInternal(Object req, Object res) { return null; }
            }
            """,
            "w/src/main/java/c/MultiController.java",
            """
            package c;
            public class MultiController {
                public Object search(Object req, Object res) { return null; }
            }
            """,
            "w/src/main/webapp/WEB-INF/action-servlet.xml",
            """
            <beans>
              <bean name="/old.do" class="c.OldController"/>
              <bean id="multi" class="c.MultiController"/>
              <bean class="org.springframework.web.servlet.handler.SimpleUrlHandlerMapping">
                <property name="mappings">
                  <props><prop key="/m/search.do">multi</prop></props>
                </property>
              </bean>
            </beans>
            """,
            "w/src/main/webapp/WEB-INF/jsp/a.jsp",
            """
            <title>A</title>
            <form action="/old.do"></form>
            <a href="/m/search.do">찾기</a>
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .extracting(s -> s.substring(0, s.indexOf(" @")))
        .containsExactly(
            "jsp:/WEB-INF/jsp/a.jsp -> java:c.OldController#handleRequestInternal",
            "jsp:/WEB-INF/jsp/a.jsp -> java:c.MultiController#search");
  }

  @Test
  void JSP_스크립틀릿_JDBC_SQL_은_순번_id_의_QUERY_가_된다() {
    var r =
        analyze(
            "w/src/main/webapp/b.jsp",
            """
            <title>B</title>
            <%
              ps = conn.prepareStatement("SELECT A FROM TB_A "
                  + "WHERE K = " + key);
              st.executeUpdate("UPDATE TB_B SET X = 1");
              log.info("SELECT is not sql here");
            %>
            """);
    assertThat(edges(r, EdgeKind.EXECUTES))
        .containsExactly(
            "jsp:/b.jsp -> jspsql:/b.jsp#1 @w/src/main/webapp/b.jsp:3",
            "jsp:/b.jsp -> jspsql:/b.jsp#2 @w/src/main/webapp/b.jsp:5");
    assertThat(edges(r, EdgeKind.WRITES))
        .containsExactly("jspsql:/b.jsp#2 -> table:TB_B @w/src/main/webapp/b.jsp:5");
    assertThat(node(r, "jspsql:/b.jsp#1").attributes())
        .containsEntry("text.sql", "SELECT A FROM TB_A WHERE K = ?");
  }

  @Test
  void 화면_XML_은_공개_웹_경로에서만_ENTRYPOINT_가_되고_스크립트_리터럴만_본다() {
    var r =
        analyze(
            "ch/src/main/webapp/screens/S1.xml",
            """
            <Screen id="PY0001" title="결제">
              <Script><![CDATA[ fn_tx("pay", "PY0001"); ]]></Script>
            </Screen>
            """,
            "ch/src/main/webapp/WEB-INF/screens/S2.xml",
            """
            <Screen id="S2"/>
            """,
            "core/src/main/resources/tx.xml",
            """
            <tx-mappings><tx code="PY0001" bean="pay" method="run"/></tx-mappings>
            """,
            "core/src/main/resources/beans.xml",
            """
            <beans><bean id="pay" class="s.Pay"/></beans>
            """,
            "core/src/main/java/s/Pay.java",
            """
            package s;
            public class Pay { public void run() {} }
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .containsExactly(
            "ria:/screens/S1.xml -> java:s.Pay#run @ch/src/main/webapp/screens/S1.xml:2");
    // 스택 근거 노드(D-022)는 화면 기술의 흔적이라 WEB-INF 아래여도 남는다.
    assertThat(r.nodes()).noneMatch(n -> !TechStack.isStackNode(n) && n.id().contains("S2.xml"));
  }

  private static final String BUILDER =
      """
      package c;
      public class Tg {
          public Tg text(String value, int length) { return this; }
          public Tg number(long value, int len) { return this; }
          public Tg pad(String value, int count) { return this; }
          public byte[] toBytes() { return null; }
      }
      """;

  private static final String MCI_TABLE =
      """
      <mci>
        <interface id="BNKX0001" service="xService" operation="open" layout="X0001" rspLayout="X0001R"
                   protocol="tcp"/>
        <interface id="BNKX0002" service="xService" operation="list" layout="X0002" protocol="http"/>
      </mci>
      """;

  private static final String LAYOUT =
      """
      <layout id="X0001" direction="request" length="30">
          <field name="custNo" length="10" type="AN"/>
          <field name="acctNm" length="20"/>
      </layout>
      """;

  private static final String SERVICE =
      """
      package b;
      import java.util.Map;
      public class XService {
          public String open(Map in) { return (String) in.get("custNo") + in.get("memo"); }
          public String list(Map in) { return null; }
      }
      """;

  private static final String BEANS = "<beans><bean id=\"xService\" class=\"b.XService\"/></beans>";

  @Test
  void 고정길이_전문은_채널이_박은_길이와_백엔드가_쓰는_필드를_레이아웃에_잇고_불일치를_남긴다() {
    var r =
        analyze(
            "ch/src/main/java/c/Tg.java",
            BUILDER,
            "ch/src/main/java/c/OpenCtl.java",
            """
            package c;
            public class OpenCtl {
                private Mci mci;
                void open(String a, String b) {
                    byte[] body = new Tg().text(a, 10)
                        .pad(b, 3)
                        .text(b, 15).toBytes();
                    mci.send("BNKX0001", body);
                }
                void list() { mci.send("BNKX0002", null); }
            }
            """,
            "ch/src/main/java/c/Mci.java",
            "package c; public class Mci { public byte[] send(String id, byte[] b) { return b; } }",
            "core/src/main/java/b/XService.java",
            SERVICE,
            "core/src/main/resources/ctx.xml",
            BEANS,
            "core/src/main/resources/mci/mci-interface.xml",
            MCI_TABLE,
            "core/src/main/resources/mci/layout/X0001.xml",
            LAYOUT,
            "core/src/main/resources/mci/layout/X0001R.xml",
            "<layout id=\"X0001R\" direction=\"response\"><field name=\"acctNo\" length=\"14\"/></layout>");
    String layout = "file:core/src/main/resources/mci/layout/X0001.xml";
    // 응답 개별부 레이아웃(D-031): 표의 rspLayout 은 경계 엣지에, 방향은 레이아웃 노드에
    assertThat(node(r, "file:core/src/main/resources/mci/layout/X0001R.xml").attributes())
        .containsEntry("telegram.direction", "response")
        .containsEntry("telegram.fields", "acctNo:14");
    assertThat(
            edge(r, "java:c.OpenCtl#open", EdgeKind.ROUTES_TO, "java:b.XService#open").attributes())
        .containsEntry("mci.layout", "X0001")
        .containsEntry("mci.layout.response", "X0001R");
    assertThat(node(r, layout).attributes())
        .containsEntry("container.type", "telegram.layout")
        .containsEntry("telegram.direction", "request")
        .containsEntry("telegram.fields", "custNo:10,acctNm:20")
        .containsEntry("telegram.types", "custNo:AN,acctNm:")
        .containsEntry("telegram.length", "30")
        .containsEntry("telegram.declared.length", "30");
    assertThat(edge(r, "java:c.OpenCtl#open", EdgeKind.DEPENDS_ON, layout).attributes())
        .containsEntry("location", "ch/src/main/java/c/OpenCtl.java:5")
        .containsEntry("mci.id", "BNKX0001")
        .containsEntry("mci.protocol", "tcp")
        .containsEntry("telegram.code.fields", "10,15") // pad 의 count 는 길이 매개변수가 아니다
        .containsEntry("telegram.code.length", "25")
        .containsEntry("telegram.match", "false")
        .containsEntry("telegram.mismatch", "2번째 acctNm 코드 15 · 레이아웃 20")
        .containsEntry("change.together", "true");
    assertThat(edge(r, "java:b.XService#open", EdgeKind.DEPENDS_ON, layout).attributes())
        .containsEntry("telegram.keys", "custNo")
        .containsEntry("location", "core/src/main/java/b/XService.java:4");
    assertThat(
            edge(r, "java:c.OpenCtl#list", EdgeKind.ROUTES_TO, "java:b.XService#list").attributes())
        .containsEntry("mci.protocol", "http")
        .containsEntry("mci.layout", "X0002");
    assertThat(edges(r, EdgeKind.DEPENDS_ON)).hasSize(2); // 레이아웃 파일이 없는 X0002 는 잇지 않는다
  }

  @Test
  void 채널이_응답을_자르는_위치를_응답_레이아웃_필드에_맞추고_헤더는_건너뛴다() {
    var r =
        analyze(
            "ch/src/main/java/c/OpenCtl.java",
            """
            package c;
            public class OpenCtl {
                static final int HEAD = 20;
                private Mci mci;
                String open(String a) {
                    byte[] rsp = mci.send("BNKX0001", null);
                    return parse(new String(rsp));
                }
                private String parse(String all) {
                    String code = all.substring(18, 20);
                    String acct = all.substring(HEAD, HEAD + 14);
                    return code + acct + all.substring(HEAD + 14, HEAD + 26);
                }
                String list(String all) { mci.send("BNKX0002", null); return all.substring(20); }
            }
            """,
            "ch/src/main/java/c/Mci.java",
            "package c; public class Mci { public byte[] send(String id, byte[] b) { return b; } }",
            "core/src/main/java/b/XService.java",
            """
            package b;
            import java.util.Map;
            import java.util.HashMap;
            public class XService {
                public Map open(Map in) { Map out = new HashMap(); out.put("acctNo", in.get("custNo")); return out; }
                public String list(Map in) { return null; }
            }
            """,
            "core/src/main/resources/ctx.xml",
            BEANS,
            "core/src/main/resources/mci/mci-interface.xml",
            MCI_TABLE,
            "core/src/main/resources/mci/layout/X0001R.xml",
            "<layout id=\"X0001R\" direction=\"response\"><field name=\"acctNo\" length=\"14\"/>"
                + "<field name=\"openDtm\" length=\"14\"/></layout>");
    String rsp = "file:core/src/main/resources/mci/layout/X0001R.xml";
    // 상수 헤더 길이(HEAD) 를 더한 위치를 풀고, 헤더(18~20) 읽기는 빼고, 같은 타입의 도우미 메서드까지 따라간다(D-033)
    assertThat(edge(r, "java:c.OpenCtl#parse", EdgeKind.DEPENDS_ON, rsp).attributes())
        .containsEntry("location", "ch/src/main/java/c/OpenCtl.java:11")
        .containsEntry("mci.id", "BNKX0001")
        .containsEntry("telegram.code.offset", "20")
        .containsEntry("telegram.code.reads", "0-14,14-26")
        .containsEntry("telegram.read.fields", "acctNo")
        .containsEntry("telegram.match", "false")
        .containsEntry("telegram.mismatch", "본문 14~26 가 레이아웃 필드 경계와 다름")
        .containsEntry("change.together", "true")
        .doesNotContainKey("telegram.read.open");
    // 백엔드가 응답 필드 이름을 반환 Map 키로 쓴다
    assertThat(edge(r, "java:b.XService#open", EdgeKind.DEPENDS_ON, rsp).attributes())
        .containsEntry("telegram.keys", "acctNo");
    // 응답 레이아웃이 없는 인터페이스(BNKX0002)의 자르기는 잇지 않는다
    assertThat(edges(r, EdgeKind.DEPENDS_ON)).hasSize(2);
  }

  @Test
  void 필드가_없거나_길이가_숫자가_아닌_layout_뿌리는_레이아웃이_아니다() {
    var r =
        analyze(
            "m/src/main/resources/a.xml",
            "<layout id=\"A\"><region name=\"top\"/></layout>",
            "m/src/main/resources/b.xml",
            "<layout id=\"B\"><field name=\"x\" length=\"wide\"/></layout>");
    // 코드 보안 점검 표식(sast-scan:)은 훑은 파일 수만 남긴다
    assertThat(r.nodes()).filteredOn(n -> !n.id().startsWith("sast-scan:")).isEmpty();
  }
}
