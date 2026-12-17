package io.github.drsmin.sysmri.core.prompt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 현대화 브리프(D-156)의 "후" 코드 틀 재료: 이름 짓기·SQL 바인딩·iBATIS 동적 태그 → MyBatis 3. */
class BriefCodeTest {

  @Test
  void 이름은_에이전트와_같은_패키지_규칙과_서비스_클래스에서_딴다() {
    BriefCode.Names n =
        BriefCode.names("com.bank.transfer.service.impl.TransferServiceImpl", "transfer", "TR0201");
    assertThat(n.pkg()).isEqualTo("com.bank.modern.tr0201");
    assertThat(n.service()).isEqualTo("TransferService");
    assertThat(n.repository()).isEqualTo("TransferRepository");
    assertThat(n.request()).isEqualTo("TransferRequest");
    assertThat(BriefCode.names("", "", "/api/v1/x").pkg()).isEqualTo("app.modern.apiv1x");
  }

  @Test
  void iBATIS_바인딩은_JdbcClient_이름_바인딩으로_문장은_그대로() {
    String body =
        "\n        SELECT A.ACCT_NO AS acctNo\n          FROM TB_ACCOUNT A\n"
            + "         WHERE A.ACCT_NO = #acctNo# AND A.AMT &gt;= #{min,jdbcType=NUMERIC}\n    ";
    assertThat(BriefCode.named(body))
        .isEqualTo(
            "SELECT A.ACCT_NO AS acctNo\n  FROM TB_ACCOUNT A\n WHERE A.ACCT_NO = :acctNo AND A.AMT >= :min");
    assertThat(BriefCode.params(body)).containsExactly("acctNo", "min");
    assertThat(BriefCode.aliases(body)).containsExactly("acctNo");
    assertThat(BriefCode.dynamic(body)).isFalse();
  }

  @Test
  void 동적_태그는_MyBatis_3_로() {
    String body =
        "SELECT * FROM T\n<dynamic prepend=\"WHERE\">\n"
            + "<isNotEmpty property=\"st\" prepend=\"AND\">ST = #st#</isNotEmpty>\n"
            + "<isEqual property=\"k\" compareValue=\"Y\">AND K = 'Y'</isEqual>\n"
            + "<iterate property=\"ids\" open=\"AND ID IN (\" close=\")\" conjunction=\",\">#ids[]#</iterate>\n"
            + "</dynamic>\nORDER BY $col$";
    assertThat(BriefCode.dynamic(body)).isTrue();
    assertThat(BriefCode.substitutions(body)).containsExactly("col");
    String m = BriefCode.mybatis(body);
    assertThat(m)
        .contains("<where>", "</where>")
        .contains("<if test=\"st != null and st != ''\"> AND", "ST = #{st}</if>")
        .contains("<if test=\"k == 'Y'\">")
        .contains(
            "<foreach collection=\"ids\" item=\"item\" open=\"AND ID IN (\" separator=\",\" close=\")\">#{item}</foreach>")
        .contains("ORDER BY ${col}")
        .doesNotContain("isNotEmpty", "#st#");
  }

  @Test
  void 원본_메서드에서_입력_키_반환_모양_결과_키를_읽는다() {
    String m =
        "    public Map transfer(Map input) {\n"
            + "        String a = (String) input.get(\"fromAcctNo\");\n"
            + "        Map output = new HashMap();\n"
            + "        output.put(\"trnSeq\", x);\n"
            + "        return output;\n    }";
    assertThat(BriefCode.inputKeys(m)).containsExactly("fromAcctNo");
    assertThat(BriefCode.returnType(m)).isEqualTo("Map");
    assertThat(BriefCode.resultKeys(m)).containsExactly("trnSeq");
    BriefCode.Names n = BriefCode.names("a.b.c.XServiceImpl", "transfer", "T1");
    assertThat(BriefCode.newReturn("Map", n)).isEqualTo("TransferResponse");
    assertThat(BriefCode.newReturn("List", n)).isEqualTo("List<XRow>");
    assertThat(BriefCode.setters(List.of("  public void setAccountDao(AccountDao accountDao) {")))
        .singleElement()
        .satisfies(p -> assertThat(p).containsExactly("AccountDao", "accountDao"));
  }
}
