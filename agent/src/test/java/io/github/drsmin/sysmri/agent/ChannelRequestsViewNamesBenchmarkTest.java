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
 * 판정 요청 목록의 뷰 연결(D-055)이 벤치 채널의 다른 꼴에서도 같은지(D-058). 벤치 원본은 그대로 두고 사본만 바꾼다: ① 뷰 이름을 상수·지역 변수·삼항·도우미
 * 메서드로 정한 컨트롤러 ② 스크립트를 JSP include 조각으로 뺀 화면 ③ {@code spring.thymeleaf.prefix} 를 바꾸고 Thymeleaf 조각으로
 * 나눈 템플릿.
 */
class ChannelRequestsViewNamesBenchmarkTest {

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

  private static void edit(Path file, String from, String to) throws IOException {
    String s = Files.readString(file);
    assertThat(s).contains(from);
    Files.writeString(file, s.replace(from, to));
  }

  @Test
  void 뷰_이름을_상수_변수_삼항_도우미로_정해도_뷰_연결이_원본과_같다(@TempDir Path copy) throws IOException {
    copyTree(BENCH, copy);
    Path acct = copy.resolve(CH + "java/com/bank/channel/account/web/AccountController.java");
    edit(
        acct,
        "    @RequestMapping(\"/list.do\")",
        "    private static final String LIST_VIEW = \"account/accountList\";\n\n"
            + "    @RequestMapping(\"/list.do\")");
    edit(
        acct,
        "        return \"account/accountList\";",
        "        String view = LIST_VIEW;\n        return view;");
    edit(
        acct,
        "        return \"account/balance\";",
        "        return result.get(\"errMsg\") == null ? AccountViews.BALANCE : AccountViews.DIR + \"balance\";");
    Files.writeString(
        acct.resolveSibling("AccountViews.java"),
        """
        package com.bank.channel.account.web;

        public interface AccountViews {
            String DIR = "account/";
            String BALANCE = "account/balance";
        }
        """);
    Path hist = copy.resolve(CH + "java/com/bank/channel/transfer/web/TransferHistController.java");
    edit(
        hist,
        "        return \"transfer/transferHistList\";\n    }",
        "        return viewOf(\"hist\");\n    }\n\n"
            + "    private String viewOf(String kind) {\n"
            + "        if (\"hist\".equals(kind)) {\n"
            + "            return \"transfer/transferHistList\";\n"
            + "        }\n"
            + "        return \"redirect:/main.do\";\n"
            + "    }");
    ChannelRequests.Result before = requests(BENCH);
    ChannelRequests.Result r = requests(copy);
    assertThat(lines(r)).isEqualTo(lines(before));
    assertThat(r.views()).isEqualTo(before.views());
    assertThat(r.views())
        .containsEntry("/WEB-INF/jsp/account/balance.jsp", List.of("account-balance"));
  }

  @Test
  void 스크립트를_JSP_include_조각으로_빼도_조각까지_뷰로_덮는다(@TempDir Path copy) throws IOException {
    copyTree(BENCH, copy);
    Path jsp = copy.resolve(WEB + "jsp/transfer/transferHistList.jsp");
    String page = Files.readString(jsp);
    int open = page.indexOf("<script type=\"text/javascript\">");
    int close = page.indexOf("</script>", open) + "</script>".length();
    Files.writeString(jsp.resolveSibling("histScript.jspf"), page.substring(open, close) + "\n");
    Files.writeString(
        jsp,
        page.substring(0, open)
            + "<%@ include file=\"histScript.jspf\" %>"
            + page.substring(close));

    ChannelRequests.Result r = requests(copy);
    assertThat(lines(r)).isEqualTo(lines(requests(BENCH)));
    assertThat(r.views())
        .containsEntry("/WEB-INF/jsp/transfer/transferHistList.jsp", List.of("transfer-histForm"))
        .containsEntry("/WEB-INF/jsp/transfer/histScript.jspf", List.of("transfer-histForm"));
  }

  @Test
  void 템플릿_위치를_설정_파일로_바꾸고_조각으로_나눠도_조각까지_뷰로_덮는다(@TempDir Path copy) throws IOException {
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
                "url: \"${ctx}/transfer/histList.json\"",
                "url: /*[[@{/transfer/histList.json}]]*/ \"/transfer/histList.json\"");
    int open = html.indexOf("<script type=\"text/javascript\">");
    int close = html.indexOf("</script>", open) + "</script>".length();
    String script =
        html.substring(open, close)
            .replace(
                "<script type=\"text/javascript\">",
                "<script type=\"text/javascript\" th:inline=\"javascript\" th:fragment=\"histScript\">");
    html =
        html.substring(0, open)
            + "<th:block th:replace=\"~{fragments/histScript :: histScript}\"></th:block>"
            + html.substring(close);
    Files.delete(jsp);
    Path views = copy.resolve(CH + "resources/views");
    Files.createDirectories(views.resolve("transfer"));
    Files.createDirectories(views.resolve("fragments"));
    Files.writeString(views.resolve("transfer/transferHistList.html"), html);
    Files.writeString(
        views.resolve("fragments/histScript.html"),
        "<html xmlns:th=\"http://www.thymeleaf.org\">\n" + script + "\n</html>\n");
    Files.writeString(
        copy.resolve(CH + "resources/application.properties"),
        "spring.thymeleaf.prefix=classpath:/views/\nspring.thymeleaf.suffix=.html\n");

    CodeGraph g = ProjectAnalyzer.installed().analyze(copy).graph();
    assertThat(g.edges())
        .anyMatch(
            e ->
                e.from().equals("tpl:classpath:/views/fragments/histScript.html")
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
            "classpath:/views/transfer/transferHistList.html", List.of("transfer-histForm"))
        .containsEntry("classpath:/views/fragments/histScript.html", List.of("transfer-histForm"));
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
