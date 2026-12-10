package com.bank.modern.bnktrh0301;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 원본 Transfer_SqlMap selectTransferHistList 를 옮긴 것. */
@Repository
public class TransferHistRepository {

  private final JdbcClient jdbc;

  public TransferHistRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public List<TransferHist> find(String acctNo, String fromDt, String toDt) {
    return jdbc.sql(
            """
            SELECT H.TRN_SEQ, H.FROM_ACCT_NO, H.TO_ACCT_NO, H.AMOUNT, H.MEMO
              FROM TB_TRANSFER_HIST H
             WHERE (H.FROM_ACCT_NO = :acctNo OR H.TO_ACCT_NO = :acctNo)
               AND H.TRN_DTM >= TO_DATE(:fromDt, 'YYYYMMDD')
               AND H.TRN_DTM <  TO_DATE(:toDt, 'YYYYMMDD') + 1
             ORDER BY H.TRN_SEQ DESC
            """)
        .param("acctNo", acctNo)
        .param("fromDt", fromDt)
        .param("toDt", toDt)
        .query(
            (rs, n) ->
                new TransferHist(
                    rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5)))
        .list();
  }
}
