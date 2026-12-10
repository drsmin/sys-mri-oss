package com.bank.modern.ac0103;

import org.springframework.stereotype.Service;

/** 잔액 조회. 원본은 서비스 없이 DAO 직행이라 서비스를 새로 세웠다 — 입력 정리와 "계좌 없음" 오류를 여기서 한다. */
@Service
public class BalanceService {

  private final AccountBalanceRepository repository;

  public BalanceService(AccountBalanceRepository repository) {
    this.repository = repository;
  }

  public AccountBalance selectBalance(BalanceRequest request) {
    String acctNo = request.acctNo() == null ? "" : request.acctNo().trim();
    if (acctNo.isEmpty()) {
      throw new BalanceException("E1001", "계좌번호가 없다");
    }
    return repository
        .find(acctNo)
        .orElseThrow(() -> new BalanceException("E1001", "계좌가 없다: " + acctNo));
  }
}
