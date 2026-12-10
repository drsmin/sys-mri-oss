package com.bank.modern.bnkacc0102;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 원본 Account_SqlMap selectCustomerCount·selectNextAcctNo·insertAccount 를 옮긴 것. */
@Repository
public class AccountOpenRepository {

  private final JdbcClient jdbc;

  public AccountOpenRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public boolean customerExists(String custNo) {
    return jdbc.sql("SELECT COUNT(*) FROM TB_CUSTOMER WHERE CUST_NO = :custNo")
            .param("custNo", custNo)
            .query(Integer.class)
            .single()
        > 0;
  }

  /** 계좌번호 채번: 지점 3자리 + 시퀀스 11자리. */
  public String nextAcctNo() {
    return jdbc.sql("SELECT '110' || LPAD(SEQ_ACCOUNT.NEXTVAL, 11, '0') FROM DUAL")
        .query(String.class)
        .single();
  }

  public void insert(String acctNo, String custNo, String acctNm, long balance, String status) {
    jdbc.sql(
            """
            INSERT INTO TB_ACCOUNT (ACCT_NO, CUST_NO, ACCT_NM, BALANCE, STATUS, OPEN_DT)
            VALUES (:acctNo, :custNo, :acctNm, :balance, :status, TO_CHAR(SYSDATE, 'YYYYMMDD'))
            """)
        .param("acctNo", acctNo)
        .param("custNo", custNo)
        .param("acctNm", acctNm)
        .param("balance", balance)
        .param("status", status)
        .update();
  }
}
