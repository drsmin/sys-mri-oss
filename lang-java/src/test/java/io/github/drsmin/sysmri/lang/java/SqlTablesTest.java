package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SqlTablesTest {

  @Test
  void 별칭으로_한정한_컬럼은_그_테이블에_붙는다() {
    SqlTables.Analysis a =
        SqlTables.analyze(
            "SELECT A.ACCT_NO, C.CUST_NM FROM TB_ACCOUNT A JOIN TB_CUSTOMER C ON C.CUST_NO = A.CUST_NO");
    assertThat(a.columnsOf("TB_ACCOUNT")).isEqualTo("ACCT_NO,CUST_NO");
    assertThat(a.columnsOf("TB_CUSTOMER")).isEqualTo("CUST_NM,CUST_NO");
  }

  @Test
  void 의사_컬럼과_시퀀스는_컬럼이_아니고_쓰기는_SET_과_INSERT_목록() {
    SqlTables.Analysis u =
        SqlTables.analyze(
            "UPDATE TB_ACCOUNT SET BALANCE = BALANCE + ?, LAST_TRN_DTM = SYSDATE WHERE ACCT_NO = ?");
    assertThat(u.columnsOf("TB_ACCOUNT")).isEqualTo("ACCT_NO,BALANCE,LAST_TRN_DTM");
    SqlTables.Analysis i =
        SqlTables.analyze("INSERT INTO TB_HIST (SEQ, MEMO) VALUES (SEQ_HIST.NEXTVAL, ?)");
    assertThat(i.columnsOf("TB_HIST")).isEqualTo("MEMO,SEQ");
    assertThat(SqlTables.crud(i.type(), true)).isEqualTo("C");
  }

  @Test
  void 별표는_전체이고_COUNT_별표는_아니다() {
    assertThat(SqlTables.analyze("SELECT * FROM TB_A WHERE X = ?").columnsOf("TB_A"))
        .isEqualTo("*,X");
    assertThat(SqlTables.analyze("SELECT COUNT(*) FROM TB_A WHERE X = ?").columnsOf("TB_A"))
        .isEqualTo("X");
  }

  @Test
  void 정규식으로_물러서면_컬럼은_모른다() {
    SqlTables.Analysis a = SqlTables.analyze("SELECT X FROM TB_A WHERE ((( broken");
    assertThat(a.parser()).isEqualTo("regex");
    assertThat(a.columnsOf("TB_A")).isNull();
  }
}
