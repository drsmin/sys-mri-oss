package com.acme.deposit.transfer;

import com.acme.deposit.account.AccountStatus;
import com.acme.deposit.common.BusinessException;
import com.acme.deposit.common.ErrorCode;
import com.acme.deposit.notify.NotificationPort;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 계좌 이체(AS-IS 거래 TR0201 TransferServiceImpl#transfer 를 옮겼다). 수수료는 금액 구간 표. */
@Service
public class TransferService {

  private final JdbcClient jdbc;
  private final NotificationPort notification;

  public TransferService(JdbcClient jdbc, NotificationPort notification) {
    this.jdbc = jdbc;
    this.notification = notification;
  }

  private record Account(String number, long balance, String status) {}

  @Transactional(rollbackFor = Exception.class)
  public TransferResult transfer(TransferRequest req) {
    String from = trim(req.fromAccount());
    String to = trim(req.toAccount());
    long amount = Long.parseLong(trim(req.amount()).isEmpty() ? "0" : trim(req.amount()));
    if (amount <= 0) {
      throw new BusinessException(ErrorCode.INVALID_AMOUNT);
    }
    if (from.equals(to)) {
      throw new BusinessException(ErrorCode.SAME_ACCOUNT);
    }
    Account src = active(lock(from), "출금");
    active(lock(to), "입금");
    long fee = fee(amount);
    if (src.balance() < amount + fee) {
      throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE);
    }
    move(from, -(amount + fee));
    move(to, amount);
    long seq = jdbc.sql("SELECT SEQ_TRANSFER.NEXTVAL FROM DUAL").query(Long.class).single();
    jdbc.sql(
            """
            INSERT INTO TB_TRANSFER_HIST (TRN_SEQ, FROM_ACCT_NO, TO_ACCT_NO, AMOUNT, MEMO, TRN_DTM)
            VALUES (:seq, :from, :to, :amount, :memo, CURRENT_TIMESTAMP)
            """)
        .param("seq", seq)
        .param("from", from)
        .param("to", to)
        .param("amount", amount)
        .param("memo", req.memo())
        .update();
    notification.notifyWithdrawal(from, "출금 " + amount + "원 (수수료 " + fee + "원)");
    return new TransferResult(seq, fee, src.balance() - amount - fee);
  }

  private static String trim(String s) {
    return s == null ? "" : s.strip();
  }

  private Optional<Account> lock(String number) {
    return jdbc.sql("SELECT ACCT_NO, BALANCE, STATUS FROM TB_ACCOUNT WHERE ACCT_NO = :no FOR UPDATE")
        .param("no", number)
        .query((rs, i) -> new Account(rs.getString(1), rs.getLong(2), rs.getString(3)))
        .optional();
  }

  private static Account active(Optional<Account> a, String label) {
    Account acct = a.orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND, label));
    if (!AccountStatus.ACTIVE.dbCode().equals(acct.status())) {
      throw new BusinessException(ErrorCode.ACCOUNT_NOT_ACTIVE, label);
    }
    return acct;
  }

  private long fee(long amount) {
    return jdbc.sql("SELECT FEE_AMT FROM TB_FEE_RULE WHERE :amount BETWEEN MIN_AMT AND MAX_AMT")
        .param("amount", amount)
        .query(Long.class)
        .optional()
        .orElse(0L);
  }

  private void move(String number, long delta) {
    jdbc.sql("UPDATE TB_ACCOUNT SET BALANCE = BALANCE + :delta, LAST_TRN_DTM = CURRENT_TIMESTAMP WHERE ACCT_NO = :no")
        .param("delta", delta)
        .param("no", number)
        .update();
  }
}
