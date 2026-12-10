package com.bank.modern.tr0201;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이체 SQL(원본 Account_SqlMap·Transfer_SqlMap 을 옮긴 것). */
@Repository
public class TransferRepository {

  /** 이체가 보는 계좌 상태. */
  public record Account(String acctNo, long balance, String status) {}

  private final JdbcClient jdbc;

  public TransferRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** 행 잠금(SELECT … FOR UPDATE). */
  public Optional<Account> findForUpdate(String acctNo) {
    return jdbc.sql(
            "SELECT ACCT_NO, BALANCE, STATUS FROM TB_ACCOUNT WHERE ACCT_NO = :acctNo FOR UPDATE")
        .param("acctNo", acctNo)
        .query((rs, n) -> new Account(rs.getString(1), rs.getLong(2), rs.getString(3)))
        .optional();
  }

  /** amount 가 음수면 출금, 양수면 입금. */
  public void addBalance(String acctNo, long amount) {
    jdbc.sql(
            "UPDATE TB_ACCOUNT SET BALANCE = BALANCE + :amount, LAST_TRN_DTM = SYSDATE"
                + " WHERE ACCT_NO = :acctNo")
        .param("amount", amount)
        .param("acctNo", acctNo)
        .update();
  }

  /** 금액 구간 수수료(TB_FEE_RULE). 구간이 없으면 0. */
  public long fee(long amount) {
    return jdbc.sql("SELECT FEE_AMT FROM TB_FEE_RULE WHERE :amount BETWEEN MIN_AMT AND MAX_AMT")
        .param("amount", amount)
        .query(Long.class)
        .optional()
        .orElse(0L);
  }

  public long nextTrnSeq() {
    return jdbc.sql("SELECT SEQ_TRANSFER.NEXTVAL FROM DUAL").query(Long.class).single();
  }

  public void insertHist(long trnSeq, String fromAcctNo, String toAcctNo, long amount, String memo) {
    jdbc.sql(
            "INSERT INTO TB_TRANSFER_HIST (TRN_SEQ, FROM_ACCT_NO, TO_ACCT_NO, AMOUNT, MEMO, TRN_DTM)"
                + " VALUES (:trnSeq, :fromAcctNo, :toAcctNo, :amount, :memo, SYSDATE)")
        .param("trnSeq", trnSeq)
        .param("fromAcctNo", fromAcctNo)
        .param("toAcctNo", toAcctNo)
        .param("amount", amount)
        .param("memo", memo)
        .update();
  }
}
