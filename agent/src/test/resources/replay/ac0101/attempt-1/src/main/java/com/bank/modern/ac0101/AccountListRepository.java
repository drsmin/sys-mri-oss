package com.bank.modern.ac0101;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 원본 account.selectAccountList(iBATIS) 를 JdbcClient 로. 동적 조건(isNotEmpty)은 서비스가 늘 값을 넣어 고정 조건이 됐다. */
@Repository
public class AccountListRepository {

  private static final String SQL =
      """
      SELECT A.ACCT_NO, A.CUST_NO, A.ACCT_NM, A.BALANCE, A.STATUS, A.OPEN_DT, C.CUST_NM
        FROM TB_ACCOUNT A
       INNER JOIN TB_CUSTOMER C
          ON C.CUST_NO = A.CUST_NO
       WHERE A.CUST_NO = :custNo
         AND A.STATUS <> :excludeStatus
       ORDER BY A.ACCT_NO
      """;

  private final JdbcClient jdbc;

  public AccountListRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public List<AccountSummary> findByCustomer(String custNo, AccountStatus exclude) {
    return jdbc.sql(SQL)
        .param("custNo", custNo)
        .param("excludeStatus", exclude.code())
        .query(
            (rs, i) ->
                new AccountSummary(
                    rs.getString("ACCT_NO"),
                    rs.getString("CUST_NO"),
                    rs.getString("CUST_NM"),
                    rs.getString("ACCT_NM"),
                    rs.getLong("BALANCE"),
                    rs.getString("STATUS"),
                    rs.getString("OPEN_DT")))
        .list();
  }
}
