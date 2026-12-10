package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 판정 요청 목록(D-053·055)이 벤치 채널의 다른 꼴에서도 같은지(D-057). 벤치 원본은 줄 번호 정답 때문에 그대로 두고 사본만 바꾼다: ① 요청 값을 폼 객체로
 * 받는 컨트롤러 ② 타일즈 레이아웃 ③ Thymeleaf 템플릿.
 */
class ChannelRequestsVariantsBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String CH = "bank-channel/src/main/";
  private static final String WEB = CH + "webapp/WEB-INF/";
  private static final Map<String, String> VALUES =
      Map.of("custNo", "C000000001", "acctNo", "11000000000001", "acctNm", "새통장");

  private static ChannelRequests.Result requests(Path root) throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(root).graph();
    return ChannelRequests.of(g, "bank-channel", VALUES, StandardCharsets.UTF_8);
  }

  private static List<String> lines(ChannelRequests.Result r) {
    return r.requests().stream()
        .map(q -> q.name() + " " + q.method() + " " + q.path() + " " + q.body())
        .toList();
  }

  @Test
  void 요청_값을_폼_객체로_받아도_요청_목록이_원본과_같다(@TempDir Path copy) throws IOException {
    copyTree(BENCH, copy);
    Path hist = copy.resolve(CH + "java/com/bank/channel/transfer/web/TransferHistController.java");
    String src = Files.readString(hist);
    src =
        src.replace(
                """
                public Map histList(@RequestParam("acctNo") String acctNo,
                            @RequestParam(value = "fromDt", required = false) String fromDt,
                            @RequestParam(value = "toDt", required = false) String toDt) {""",
                """
                public Map histList(@ModelAttribute("histForm") TransferHistForm form) {
                        String acctNo = form.getAcctNo();
                        String fromDt = form.getFromDt();
                        String toDt = form.getToDt();""")
            .replace(
                "import org.springframework.web.bind.annotation.RequestParam;",
                "import org.springframework.web.bind.annotation.ModelAttribute;");
    assertThat(src).contains("TransferHistForm form");
    Files.writeString(hist, src);
    Files.writeString(
        hist.resolveSibling("TransferHistForm.java"),
        """
        package com.bank.channel.transfer.web;

        public class TransferHistForm {
            private String acctNo;
            private String fromDt;
            private String toDt;
            public String getAcctNo() { return acctNo; }
            public void setAcctNo(String acctNo) { this.acctNo = acctNo; }
            public String getFromDt() { return fromDt; }
            public void setFromDt(String fromDt) { this.fromDt = fromDt; }
            public String getToDt() { return toDt; }
            public void setToDt(String toDt) { this.toDt = toDt; }
        }
        """);
    // 애노테이션 없는 커맨드 객체(Spring 기본 @ModelAttribute)
    Path acct = copy.resolve(CH + "java/com/bank/channel/account/web/AccountController.java");
    String a = Files.readString(acct);
    a =
        a.replace(
                "public String balance(HttpServletRequest request, ModelMap model) {",
                "public String balance(BalanceForm form, ModelMap model) {")
            .replace(
                "input.put(\"acctNo\", request.getParameter(\"acctNo\"));",
                "input.put(\"acctNo\", form.getAcctNo());");
    assertThat(a).contains("BalanceForm form");
    Files.writeString(acct, a);
    Files.writeString(
        acct.resolveSibling("BalanceForm.java"),
        """
        package com.bank.channel.account.web;

        public class BalanceForm {
            private String acctNo;
            public String getAcctNo() { return acctNo; }
            public void setAcctNo(String acctNo) { this.acctNo = acctNo; }
        }
        """);
    assertThat(lines(requests(copy))).isEqualTo(lines(requests(BENCH)));
  }

  @Test
  void 타일즈_레이아웃이어도_뷰_화면을_덮고_레이아웃도_덮는다(@TempDir Path copy) throws IOException {
    copyTree(BENCH, copy);
    Path servlet = copy.resolve(WEB + "config/dispatcher-servlet.xml");
    String x = Files.readString(servlet);
    String jsp =
        "    <bean class=\"org.springframework.web.servlet.view.InternalResourceViewResolver\">";
    assertThat(x).contains(jsp);
    x =
        x.replace(
            jsp,
            """
                <bean id="tilesConfigurer" class="org.springframework.web.servlet.view.tiles3.TilesConfigurer">
                    <property name="definitions"><list><value>/WEB-INF/tiles/tiles-defs.xml</value></list></property>
                </bean>
                <bean class="org.springframework.web.servlet.view.tiles3.TilesViewResolver">
                    <property name="order" value="1"/>
                </bean>
            """
                + jsp);
    Files.writeString(servlet, x);
    Files.createDirectories(copy.resolve(WEB + "tiles"));
    Files.writeString(
        copy.resolve(WEB + "tiles/tiles-defs.xml"),
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tiles-definitions PUBLIC "-//Apache Software Foundation//DTD Tiles Configuration 3.0//EN"
            "http://tiles.apache.org/dtds/tiles-config_3_0.dtd">
        <tiles-definitions>
            <definition name="layout.default" template="/WEB-INF/layout/default.jsp">
                <put-attribute name="menu" value="/WEB-INF/layout/menu.jsp"/>
                <put-attribute name="body" value=""/>
            </definition>
            <definition name="*/*" extends="layout.default">
                <put-attribute name="body" value="/WEB-INF/jsp/{1}/{2}.jsp"/>
            </definition>
        </tiles-definitions>
        """);
    Files.createDirectories(copy.resolve(WEB + "layout"));
    Files.writeString(
        copy.resolve(WEB + "layout/default.jsp"),
        """
        <%@ taglib prefix="tiles" uri="http://tiles.apache.org/tags-tiles" %>
        <html><body><tiles:insertAttribute name="menu"/><tiles:insertAttribute name="body"/></body></html>
        """);
    Files.writeString(copy.resolve(WEB + "layout/menu.jsp"), "<div>메뉴</div>\n");

    ChannelRequests.Result r = requests(copy);
    assertThat(lines(r)).isEqualTo(lines(requests(BENCH)));
    List<String> all = List.of("account-balance", "account-list", "transfer-histForm");
    assertThat(r.views())
        .containsEntry("/WEB-INF/layout/default.jsp", all)
        .containsEntry("/WEB-INF/layout/menu.jsp", all)
        .containsEntry("/WEB-INF/jsp/account/accountList.jsp", List.of("account-list"))
        .containsEntry("/WEB-INF/jsp/account/balance.jsp", List.of("account-balance"))
        .containsEntry("/WEB-INF/jsp/transfer/transferHistList.jsp", List.of("transfer-histForm"));
  }

  @Test
  void Thymeleaf_템플릿이어도_뷰_화면을_덮고_템플릿의_자원과_Ajax_를_잇는다(@TempDir Path copy) throws IOException {
    copyTree(BENCH, copy);
    Path jsp = copy.resolve(WEB + "jsp/transfer/transferHistList.jsp");
    String page = Files.readString(jsp);
    String html =
        page.replaceAll("(?m)^<%@.*%>\\n", "")
            .replace("<c:set var=\"ctx\" value=\"${pageContext.request.contextPath}\"/>\n", "")
            .replace("<html>", "<html xmlns:th=\"http://www.thymeleaf.org\">")
            .replace(
                "src=\"${ctx}/js/jquery-1.8.3.min.js\"", "th:src=\"@{/js/jquery-1.8.3.min.js}\"")
            .replace("src=\"${ctx}/js/bank-common.js\"", "th:src=\"@{/js/bank-common.js}\"")
            .replace(
                "<script type=\"text/javascript\">",
                "<script type=\"text/javascript\" th:inline=\"javascript\">")
            .replace(
                "url: \"${ctx}/transfer/histList.json\"",
                "url: /*[[@{/transfer/histList.json}]]*/ \"/transfer/histList.json\"");
    assertThat(html).doesNotContain("${ctx}").contains("[[@{/transfer/histList.json}]]");
    Files.delete(jsp);
    Path tpl = copy.resolve(CH + "resources/templates/transfer/transferHistList.html");
    Files.createDirectories(tpl.getParent());
    Files.writeString(tpl, html);
    // 화면 둘(계좌)은 JSP 그대로 — 리졸버 체인: JSP 먼저, 없으면 Boot Thymeleaf 기본 위치

    CodeGraph g = ProjectAnalyzer.installed().analyze(copy).graph();
    String id = "tpl:classpath:/templates/transfer/transferHistList.html";
    assertThat(g.edges())
        .anyMatch(
            e ->
                e.from().equals(id)
                    && e.to()
                        .equals(
                            "java:com.bank.channel.transfer.web.TransferHistController#histList")
                    && "POST".equals(e.attributes().get("route.method")));
    ChannelRequests.Result r =
        ChannelRequests.of(g, "bank-channel", VALUES, StandardCharsets.UTF_8);
    // 정적 자원 순서만 다르다(화면을 웹 경로 순으로 돌고 classpath: 가 / 보다 앞)
    assertThat(lines(r)).containsExactlyInAnyOrderElementsOf(lines(requests(BENCH)));
    assertThat(r.views())
        .containsEntry(
            "classpath:/templates/transfer/transferHistList.html", List.of("transfer-histForm"))
        .doesNotContainKey("/WEB-INF/jsp/transfer/transferHistList.jsp");
  }

  private static void copyTree(Path from, Path to) throws IOException {
    try (Stream<Path> files = Files.walk(from)) {
      for (Path p : files.toList()) {
        Path t = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(t);
        } else {
          Files.copy(p, t);
        }
      }
    }
  }
}
