package com.bank.modern.ac0103;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 원본 AccountDao#selectBalance(iBATIS account.selectBalance) 를 JdbcClient 로. 거래가 없던 계좌는 실행 시각을 낸다. */
@Repository
public class AccountBalanceRepository {

  private static final String SQL =
      """
      SELECT ACCT_NO, BALANCE, NVL(LAST_TRN_DTM, SYSDATE) AS LAST_TRN_DTM
        FROM TB_ACCOUNT
       WHERE ACCT_NO = :acctNo
      """;

  private final JdbcClient jdbc;

  public AccountBalanceRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<AccountBalance> find(String acctNo) {
    return jdbc.sql(SQL)
        .param("acctNo", acctNo)
        .query(
            (rs, i) ->
                new AccountBalance(
                    rs.getString("ACCT_NO"),
                    rs.getLong("BALANCE"),
                    rs.getObject("LAST_TRN_DTM", LocalDateTime.class)))
        .optional();
  }
}
