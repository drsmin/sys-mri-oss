package com.bank.modern.tr0201;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * [TR0201] 계좌 이체. 원본 TransferServiceImpl#transfer 를 옮긴 것. 트랜잭션은 원본 tx:advice(*ServiceImpl.*, rollback-for=Exception)처럼
 * 메서드 하나 — 잔액을 바꾼 뒤 내역 저장이 실패하면 잔액도 되돌린다.
 * 출금 알림은 원본처럼 내역 저장 뒤 포트로 보낸다.
 */
@Service
public class TransferService {

  private static final String ACTIVE = "01";

  private final TransferRepository repo;
  private final NoticeSender notice;

  public TransferService(TransferRepository repo, NoticeSender notice) {
    this.repo = repo;
    this.notice = notice;
  }

  @Transactional(rollbackFor = Exception.class)
  public TransferResult transfer(TransferRequest in) {
    String from = trimOr(in.fromAcctNo(), "");
    String to = trimOr(in.toAcctNo(), "");
    long amount = Long.parseLong(trimOr(in.amount(), "0"));
    if (amount <= 0) {
      throw new TransferException("E1001", "이체 금액이 올바르지 않습니다.");
    }
    if (from.equals(to)) {
      throw new TransferException("E1002", "같은 계좌로 이체할 수 없습니다.");
    }
    TransferRepository.Account fromAcct = repo.findForUpdate(from).orElse(null);
    TransferRepository.Account toAcct = repo.findForUpdate(to).orElse(null);
    checkActive(fromAcct, "출금");
    checkActive(toAcct, "입금");
    long fee = repo.fee(amount);
    if (fromAcct.balance() < amount + fee) {
      throw new TransferException("E1003", "잔액이 부족합니다.");
    }
    repo.addBalance(from, -(amount + fee));
    repo.addBalance(to, amount);
    long seq = repo.nextTrnSeq();
    repo.insertHist(seq, from, to, amount, in.memo());
    notice.send(from, "출금 " + amount + "원 (수수료 " + fee + "원)");
    return new TransferResult(seq, fee, fromAcct.balance() - amount - fee);
  }

  private static void checkActive(TransferRepository.Account acct, String label) {
    if (acct == null) {
      throw new TransferException("E1004", label + " 계좌가 없습니다.");
    }
    if (!ACTIVE.equals(acct.status())) {
      throw new TransferException("E1005", label + " 계좌가 정상 상태가 아닙니다.");
    }
  }

  /** 원본 StringUtil.nvl: null·공백만이면 기본값, 아니면 앞뒤 공백을 자른 값. */
  private static String trimOr(String s, String fallback) {
    return s == null || s.isBlank() ? fallback : s.strip();
  }
}
