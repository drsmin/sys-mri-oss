package io.github.drsmin.sysmri.core.size;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 시스템 규모(D-128) core: 줄 세기·쓰임새·기능 수·기능점수 근사·기준 키. */
class SizeTest {

  @Test
  void 자바_줄_세기는_문자열_안_주석_표시를_무시한다() {
    String java =
        """
        package a; // 꼬리 주석은 코드 줄

        /*
         * 블록 주석
         */
        class A {
          String u = "http://x/*y*/"; /* 뒤 주석 */
          // 줄 주석
        }
        """;
    SizeCount c = SizeCount.of(java, SizeLang.of("A.java").syntax());
    assertThat(c).isEqualTo(new SizeCount(9, 4, 4, 1));
  }

  @Test
  void 파이썬_JSP_COBOL_SQL() {
    String py = "\"\"\"모듈 설명\n둘째 줄\"\"\"\nimport os  # 꼬리\n\n# 주석\nx = '#아님'\n";
    assertThat(SizeCount.of(py, SizeLang.of("a.py").syntax())).isEqualTo(new SizeCount(6, 2, 3, 1));
    String jsp = "<%-- 머리 --%>\n<html>\n<!-- 설명\n 끝 -->\n<body/>\n";
    assertThat(SizeCount.of(jsp, SizeLang.of("WEB-INF/a.jsp").syntax()))
        .isEqualTo(new SizeCount(5, 2, 3, 0));
    String cobol =
        "000100 IDENTIFICATION DIVISION.\n000200* 주석\n       *> 자유 주석\n000300 PROGRAM-ID. A.\n";
    assertThat(SizeCount.of(cobol, SizeLang.of("A.cbl").syntax()))
        .isEqualTo(new SizeCount(4, 2, 2, 0));
    String sql = "-- 조회\nSELECT 'a--b' FROM T /* x */\nWHERE 1=1;\n";
    assertThat(SizeCount.of(sql, SizeLang.of("q.sql").syntax()))
        .isEqualTo(new SizeCount(3, 2, 1, 0));
  }

  @Test
  void 확장자와_매퍼_가르기() {
    assertThat(SizeLang.of("a/b.min.js")).isNull();
    assertThat(SizeLang.of("README.md")).isNull();
    assertThat(SizeLang.of("x.d.ts")).isNull();
    SizeLang xml = SizeLang.of("m.xml");
    assertThat(SizeLang.refine(xml, "<?xml?><mapper namespace=\"a\">").label())
        .isEqualTo("SQL 매퍼(XML)");
    assertThat(SizeLang.refine(xml, "<beans/>").group()).isEqualTo(SizeLang.CONFIG);
  }

  @Test
  void 쓰임새와_모듈별로_모은다() {
    List<CodeNode> ns =
        SizeScan.scan(
            List.of(
                new SizeScan.Text("core/src/main/java/A.java", "class A {}\n"),
                new SizeScan.Text("core/src/main/java/B.java", "class B {}\n// c\n"),
                new SizeScan.Text("core/src/test/java/ATest.java", "class ATest {}\n"),
                new SizeScan.Text("core/src/main/resources/m.xml", "<mapper>\n</mapper>\n"),
                new SizeScan.Text("web/static/lib/jquery.js", "var a;\n"),
                new SizeScan.Text("gen/generated/G.java", "class G {}\n"),
                new SizeScan.Text("docs/a.md", "# x\n")));
    assertThat(ns)
        .extracting(CodeNode::id)
        .containsExactly(
            "size:external:(전체):js",
            "size:generated:(전체):java",
            "size:main:core:java",
            "size:main:core:mapper",
            "size:test:core:java");
    assertThat(ns).allMatch(n -> n.location().isEmpty());
    Size s = Size.of(new CodeGraph(ns, List.of()), SizeConfig.defaults(), null);
    assertThat(s.total(SizeFact.MAIN)).isEqualTo(new SizeCount(5, 4, 1, 0));
    assertThat(s.files(SizeFact.MAIN)).isEqualTo(3);
    assertThat(s.byGroup().get(SizeLang.SQL).code()).isEqualTo(2);
    assertThat(s.modules()).extracting(Size.Module::name).containsExactly("core", "(전체)");
  }

  @Test
  void 짝으로_알아보는_생성물() {
    List<CodeNode> ns =
        SizeScan.scan(
            List.of(
                new SizeScan.Text("src/main/scss/site.scss", "a { b: c; }\n"),
                new SizeScan.Text("src/main/resources/static/css/site.css", "a{b:c}\n"),
                new SizeScan.Text("src/main/resources/static/css/mine.css", "a{b:c}\n"),
                new SizeScan.Text("m/src/main/java/model/Help.java", "class Help {}\n"),
                new SizeScan.Text(
                    "m/src/main/java/model/HelpExample.java",
                    "class HelpExample {\n  protected abstract static class GeneratedCriteria {}\n}\n"),
                new SizeScan.Text(
                    "m/src/main/java/mapper/HelpMapper.java",
                    "interface HelpMapper {\n  long countByExample(HelpExample e);\n}\n"),
                new SizeScan.Text(
                    "m/src/main/resources/HelpMapper.xml",
                    "<mapper>\n<sql id=\"Example_Where_Clause\">\n</sql>\n</mapper>\n")));
    assertThat(ns)
        .extracting(n -> n.id() + "=" + n.attributes().get(SizeFact.FILES))
        .containsExactly(
            "size:generated:.:css=1",
            "size:generated:m:java=3",
            "size:generated:m:mapper=1",
            "size:main:.:css=2");
  }

  private static CodeNode fn(String id, String loc) {
    return new CodeNode(
        id, NodeKind.FUNCTION, "java", id.substring(id.indexOf('#') + 1), loc, Map.of());
  }

  private static CodeGraph bank() {
    List<CodeNode> ns = new ArrayList<>();
    ns.add(
        new CodeNode(
            "api:/acct/open",
            NodeKind.ENTRYPOINT,
            "java",
            "POST /acct/open",
            "c/A.java:1",
            Map.of("entry.type", "api")));
    ns.add(
        new CodeNode(
            "api:/acct/list",
            NodeKind.ENTRYPOINT,
            "java",
            "GET /acct/list",
            "c/A.java:2",
            Map.of("entry.type", "api")));
    ns.add(
        new CodeNode(
            "api:/stat",
            NodeKind.ENTRYPOINT,
            "java",
            "GET /stat",
            "c/A.java:3",
            Map.of("entry.type", "api")));
    ns.add(
        new CodeNode(
            "api:/form",
            NodeKind.ENTRYPOINT,
            "java",
            "GET /form",
            "c/A.java:4",
            Map.of("entry.type", "api")));
    ns.add(
        new CodeNode(
            "agent:g",
            NodeKind.ENTRYPOINT,
            "python",
            "g",
            "g.py:1",
            Map.of("entry.type", "agent")));
    ns.add(
        new CodeNode(
            "jsp:/branch.jsp",
            NodeKind.ENTRYPOINT,
            "java",
            "지점",
            "b.jsp:1",
            Map.of("entry.type", "jsp")));
    ns.add(fn("c#open", "c/src/main/java/A.java:10"));
    ns.add(fn("c#list", "c/src/main/java/A.java:20"));
    ns.add(fn("c#stat", "c/src/main/java/A.java:30"));
    ns.add(fn("c#form", "c/src/main/java/A.java:40"));
    ns.add(fn("core#open", "core/src/main/java/S.java:5"));
    ns.add(new CodeNode("q:ins", NodeKind.QUERY, "sql", "ins", "m.xml:1", Map.of()));
    ns.add(new CodeNode("q:sel", NodeKind.QUERY, "sql", "sel", "m.xml:2", Map.of()));
    ns.add(
        new CodeNode(
            "q:agg",
            NodeKind.QUERY,
            "sql",
            "agg",
            "m.xml:3",
            Map.of("text.sql", "SELECT BR, SUM(AMT) FROM TB_ACCT GROUP BY BR")));
    ns.add(new CodeNode("q:br", NodeKind.QUERY, "sql", "br", "b.jsp:3", Map.of()));
    for (String t : List.of("TB_ACCT", "TB_CUST", "TB_BRANCH", "TB_CODE")) {
      ns.add(new CodeNode("table:" + t, NodeKind.TABLE, "sql", t, "", Map.of()));
    }
    return new CodeGraph(ns, edges());
  }

  private static List<CodeEdge> edges() {
    return List.of(
        new CodeEdge("api:/acct/open", "c#open", EdgeKind.ROUTES_TO),
        new CodeEdge("api:/acct/list", "c#list", EdgeKind.ROUTES_TO),
        new CodeEdge("api:/stat", "c#stat", EdgeKind.ROUTES_TO),
        new CodeEdge("api:/form", "c#form", EdgeKind.ROUTES_TO),
        // 채널이 거래코드로 계정계를 부른다 — 계정계 처리는 따로 세지 않는다
        new CodeEdge(
            "c#open",
            "core#open",
            EdgeKind.ROUTES_TO,
            EdgeOrigin.STATIC,
            Map.of("tx.code", "AC0102")),
        new CodeEdge("core#open", "q:ins", EdgeKind.EXECUTES),
        new CodeEdge("q:ins", "table:TB_ACCT", EdgeKind.WRITES),
        new CodeEdge("core#open", "q:sel", EdgeKind.EXECUTES),
        new CodeEdge("q:sel", "table:TB_CUST", EdgeKind.READS),
        new CodeEdge("c#list", "q:sel", EdgeKind.EXECUTES),
        new CodeEdge("c#stat", "q:agg", EdgeKind.EXECUTES),
        new CodeEdge("q:agg", "table:TB_ACCT", EdgeKind.READS),
        new CodeEdge("jsp:/branch.jsp", "q:br", EdgeKind.EXECUTES),
        new CodeEdge("q:br", "table:TB_BRANCH", EdgeKind.READS));
  }

  @Test
  void 기능점수_간이법_근사() {
    Size s = Size.of(bank(), SizeConfig.defaults(), null);
    assertThat(s.units())
        .extracting(u -> u.name() + "=" + u.kind() + ":" + u.type())
        .containsExactly("form=API:NONE", "list=API:EQ", "open=API:EI", "stat=API:EO", "지점=화면:EQ");
    assertThat(s.units().get(2).entries()).contains("AC0102", "POST /acct/open");
    assertThat(s.data())
        .extracting(d -> d.table() + "=" + d.type())
        .containsExactly("TB_ACCT=ILF", "TB_BRANCH=EIF", "TB_CODE=ILF", "TB_CUST=EIF");
    // ILF 2×7.5 + EIF 2×5.4 + EI 4 + EO 5.2 + EQ 2×3.9 = 42.8
    assertThat(s.fp()).isEqualTo(42.8);
    assertThat(s.cost()).isEqualTo(Math.round(42.8 * 605_784));
    assertThat(s.features())
        .containsEntry("화면", 1L)
        .containsEntry("API", 4L)
        .containsEntry("거래코드", 1L)
        .containsEntry("에이전트", 1L)
        .containsEntry("처리 단위", 5L)
        .containsEntry("테이블", 4L);
    assertThat(SizeMaps.cost(s)).contains("42.8", "605,784원", "보정 전");
  }

  @Test
  void 기준으로_단가_보정_데이터없음_바꾸기() {
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\nsize.fp.price = 700000\nsize.fp.adjust = 1.1\nsize.fp.nodata = eq\nsize.fp.weight.eq = 4\n",
            "t");
    Size s = Size.of(bank(), SizeConfig.of(k), null);
    assertThat(s.units().get(0).type()).isEqualTo(SizeFp.Type.EQ);
    // 42.8 - 2×3.9 + 3×4 = 47.0
    assertThat(s.fp()).isEqualTo(47.0);
    assertThat(s.cost()).isEqualTo(Math.round(47.0 * 700_000 * 1.1));
    assertThat(SizeMaps.cost(s)).contains("보정 1.1").doesNotContain("보정 전");
    assertThatThrownBy(
            () ->
                MriCriteria.parse("format = sysmri-mri-criteria/1\nsize.fp.nodata = maybe\n", "t"))
        .hasMessageContaining("size.fp.nodata");
    assertThatThrownBy(
            () -> MriCriteria.parse("format = sysmri-mri-criteria/1\nsize.fp.what = 1\n", "t"))
        .hasMessageContaining("size.fp.what");
  }

  @Test
  void 답은_거르기와_한계를_싣는다() {
    Size s = Size.of(bank(), SizeConfig.defaults(), null);
    Map<String, Object> a = SizeMaps.answer(s, new SizeMaps.Filter("", "EI", ""), 10);
    assertThat(a.get("matched")).isEqualTo(1);
    assertThat(a.get("limits").toString()).contains("규모 측정(D-128) 전");
    assertThat(SizeMaps.sheets(s))
        .extracting(x -> x.title())
        .contains("언어별 소스량", "기능점수(추정)", "처리 단위", "데이터 기능");
  }
}
