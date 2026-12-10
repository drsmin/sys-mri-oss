package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlTextsTest {

  @Test
  void iBATIS_와_MyBatis_바인드_변수와_비교_컬럼을_읽는다() {
    String src =
        """
        <select id="x">
          SELECT * FROM T A WHERE A.CUST_NO = #custNo#
          <isNotEmpty property="s"> AND A.STATUS &lt;&gt; #excludeStatus:CHAR# </isNotEmpty>
          AND B.REG_DT >= #{fromDt, jdbcType=CHAR} AND #custNo# IS NOT NULL
        </select>
        """;
    assertThat(SqlTexts.params(src))
        .containsExactly(
            new SqlParam("custNo", "CUST_NO"),
            new SqlParam("excludeStatus", "STATUS"),
            new SqlParam("fromDt", "REG_DT"));
  }

  @Test
  void 스크립트를_주석과_문자열을_지키며_나눈다() {
    List<String> st =
        SqlTexts.statements(
            "-- 머리말\nCREATE TABLE T (A CHAR(1)); -- 꼬리\nINSERT INTO T (A, B) VALUES ('x;--y', 'it''s');\n");
    assertThat(st)
        .containsExactly(
            "CREATE TABLE T (A CHAR(1))", "INSERT INTO T (A, B) VALUES ('x;--y', 'it''s')");
  }

  @Test
  void H2_별칭의_Java_원문_속_세미콜론은_문장_끝이_아니다() {
    List<String> st =
        SqlTexts.statements(
            "CREATE ALIAS F AS $$\nString f(String a) { return a; } -- 끝\n$$;\nSELECT F('x') FROM DUAL;");
    assertThat(st)
        .containsExactly(
            "CREATE ALIAS F AS $$\nString f(String a) { return a; } -- 끝\n$$",
            "SELECT F('x') FROM DUAL");
  }

  @Test
  void INSERT_값을_컬럼별로_모으고_NULL_과_함수는_뺀다() {
    Map<String, List<String>> v =
        SqlTexts.insertedValues(
            List.of(
                "INSERT INTO T (CUST_NO, AMT, NM) VALUES ('C1', 100, NULL)",
                "INSERT INTO U (CUST_NO, DT) VALUES ('C2', TO_CHAR(SYSDATE, 'YYYY'))",
                "INSERT INTO T (CUST_NO, AMT, NM) VALUES ('C1', -5, 'a, b')"));
    assertThat(v)
        .containsEntry("CUST_NO", List.of("C1", "C2"))
        .containsEntry("AMT", List.of("100", "-5"));
    assertThat(v).containsEntry("NM", List.of("a, b")).doesNotContainKey("DT");
  }
}
