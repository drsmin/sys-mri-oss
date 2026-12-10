package com.acme.deposit.account;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** 고객 계좌 목록(AS-IS 거래 AC0101 AccountServiceImpl#getAccountList 를 옮겼다). 해지 계좌는 뺀다. */
@Service
public class AccountQueryService {

  private static final DateTimeFormatter YMD = DateTimeFormatter.BASIC_ISO_DATE;

  private final JdbcClient jdbc;

  public AccountQueryService(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public List<AccountSummary> findAccounts(String customerNo) {
    if (customerNo == null || customerNo.isBlank()) {
      return List.of();
    }
    return jdbc.sql(
            """
            SELECT A.ACCT_NO, A.CUST_NO, C.CUST_NM, A.ACCT_NM, A.BALANCE, A.STATUS, A.OPEN_DT
              FROM TB_ACCOUNT A
              JOIN TB_CUSTOMER C ON C.CUST_NO = A.CUST_NO
             WHERE A.CUST_NO = :customerNo
               AND A.STATUS NOT IN (:closed, '02') -- [차이 1] 휴면(02) 계좌도 뺐다(AS-IS 는 해지만 뺀다)
             ORDER BY A.ACCT_NO
            """)
        .param("customerNo", customerNo.strip())
        .param("closed", AccountStatus.CLOSED.dbCode())
        .query(
            (rs, i) ->
                new AccountSummary(
                    rs.getString("ACCT_NO"),
                    rs.getString("CUST_NO"),
                    rs.getString("CUST_NM"),
                    rs.getString("ACCT_NM"),
                    rs.getLong("BALANCE"),
                    AccountStatus.ofDb(rs.getString("STATUS")),
                    LocalDate.parse(rs.getString("OPEN_DT"), YMD)))
        .list();
  }
}
