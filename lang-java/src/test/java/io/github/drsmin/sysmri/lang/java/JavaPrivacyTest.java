package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.privacy.PiiScan;
import io.github.drsmin.sysmri.core.privacy.Privacy;
import io.github.drsmin.sysmri.core.privacy.PrivacyConfig;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Java 플러그인 개인정보 흐름(D-120): 원문 사실(화면·URL·외부 전송·마스킹), 매퍼 타입 핸들러, DDL 주석 → 판정까지. */
class JavaPrivacyTest {

  private static List<CodeNode> scan(String path, String src) {
    String name = path.substring(path.lastIndexOf('/') + 1);
    return JavaPrivacy.scan(new SourceFile(path, src), JavaSourceKind.of(name));
  }

  private static List<String> facts(List<CodeNode> ns) {
    return ns.stream()
        .map(
            n ->
                n.attributes().get(PiiScan.FACT)
                    + "/"
                    + n.attributes().getOrDefault(PiiScan.VARIANT, "")
                    + "/"
                    + n.attributes().getOrDefault(PiiScan.KIND, "")
                    + "/"
                    + n.attributes().getOrDefault(PiiScan.CERTAINTY, "")
                    + "@"
                    + n.location().substring(n.location().lastIndexOf(':') + 1))
        .toList();
  }

  @Test
  void javaSourceFactsGetParamsExternalSendsAndMasking() {
    List<CodeNode> ns =
        scan(
            "src/main/java/a/CustController.java",
            """
            class CustController {
              @GetMapping("/cust")
              String find(@RequestParam String juminNo, @RequestParam String page) {
                String masked = MaskUtil.maskRrn(juminNo);
                CustVo vo = dao.find(juminNo);
                String body = vo.getCardNo();
                restTemplate.postForObject(URL, body, String.class);
                sheet.getRow(1).getCell(0).setCellValue(vo.getAcctNo());
                return "redirect:/cust/view.do?hpNo=" + vo.getHpNo();
              }
              // restTemplate.postForObject(URL, vo.getJuminNo(), String.class);
            }
            """);
    assertThat(facts(ns))
        .containsExactly(
            "url/get/rrn/statement@3",
            "mask///@4",
            "external/http/card/inferred@7",
            "external/file/account/statement@8",
            "url/query/phone/statement@9");
  }

  @Test
  void jspAndThymeleafOutputsWithoutMasking() {
    List<CodeNode> jsp =
        scan(
            "src/main/webapp/WEB-INF/jsp/cust.jsp",
            """
            <%@ page contentType="text/html" %>
            <c:if test="${not empty c.juminNo}">
              <td>${c.juminNo}</td>
              <td><c:out value="${c.custNm}"/></td>
              <td>${fn:maskName(c.custNm)}</td>
              <input type="hidden" name="acct" value="${c.acctNo}"/>
              <%= vo.getCardNo() %>
            </c:if>
            """);
    assertThat(facts(jsp))
        .containsExactly(
            "screen/el/rrn/statement@3",
            "screen/el/name/statement@4",
            "mask///@5",
            "screen/hidden/account/statement@6",
            "screen/scriptlet/card/statement@7");
    List<CodeNode> tpl =
        scan(
            "src/main/resources/templates/cust.html",
            """
            <html xmlns:th="http://www.thymeleaf.org">
            <span th:text="${cust.email}"></span>
            <span th:if="${cust.rrn}">x</span>
            """);
    assertThat(facts(tpl)).containsExactly("screen/thymeleaf/email/statement@2");
  }

  @Test
  void mapperHandlersAndDdlCommentsReachTheVerdict() {
    LanguageAnalyzer.Pipeline<JavaAnalyzer.Parsed> p = new JavaAnalyzer().pipeline();
    List<JavaAnalyzer.Parsed> parsed = new ArrayList<>();
    parsed.add(
        p.parse(
            new SourceFile(
                "db/schema.sql",
                """
                CREATE TABLE TB_CUST (CUST_NO VARCHAR2(10), RES_ID VARCHAR2(13), CARD_NO VARCHAR2(16));
                """)));
    parsed.add(
        p.parse(
            new SourceFile("db/comments.sql", "COMMENT ON COLUMN TB_CUST.RES_ID IS '주민등록번호';\n")));
    parsed.add(
        p.parse(
            new SourceFile(
                "src/main/resources/mapper/cust.xml",
                """
                <mapper namespace="cust">
                  <resultMap id="custMap" type="Cust">
                    <result column="RES_ID" property="resId" typeHandler="com.bank.MaskTypeHandler"/>
                  </resultMap>
                  <insert id="insert">
                    INSERT INTO TB_CUST (CUST_NO, RES_ID, CARD_NO)
                    VALUES (#{custNo}, #{resId, typeHandler=com.bank.EncryptTypeHandler}, #{cardNo})
                  </insert>
                  <select id="find" resultMap="custMap">SELECT CUST_NO, RES_ID FROM TB_CUST</select>
                </mapper>
                """)));
    LanguageAnalyzer.Result r = p.link(parsed);
    CodeGraph g = new CodeGraph(r.nodes(), r.edges());
    assertThat(g.nodes().get("table:TB_CUST").attributes())
        .containsEntry("table.comments", "RES_ID=주민등록번호")
        .containsEntry(
            "table.columns", "CUST_NO VARCHAR2(10);RES_ID VARCHAR2(13);CARD_NO VARCHAR2(16)");
    assertThat(g.nodes().get("sqlmap:cust.insert").attributes())
        .containsEntry("sql.handlers", "resId=com.bank.EncryptTypeHandler");
    assertThat(g.nodes().get("sqlmap:cust.find").attributes())
        .containsEntry("sql.handlers", "RES_ID=com.bank.MaskTypeHandler");
    Privacy v = Privacy.of(g, PrivacyConfig.defaults());
    assertThat(v.columns())
        .extracting(c -> c.key() + "/" + c.basis() + "/" + c.stored())
        .containsExactly("TB_CUST.CARD_NO/이름/없음", "TB_CUST.RES_ID/주석 \"주민등록번호\"/타입 핸들러");
    assertThat(v.findings())
        .extracting(f -> f.rule() + " " + f.evidence())
        .containsExactly(
            "STORE_PLAIN TB_CUST.CARD_NO ← ?  [카드번호]",
            "DDL_PLAIN TB_CUST.CARD_NO VARCHAR2(16)  [카드번호]");
  }
}
