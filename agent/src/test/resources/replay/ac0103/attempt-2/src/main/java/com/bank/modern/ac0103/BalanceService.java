package com.bank.modern.ac0103;

import org.springframework.stereotype.Service;

/**
 * 잔액 조회. 원본은 서비스 없이 DAO 직행(비정형)이라 서비스를 새로 세워 계층만 바로잡았다 — 동작은 DAO 그대로: 입력을 다듬지 않고, 계좌가 없으면
 * null(업무 오류 아님).
 */
@Service
public class BalanceService {

  private final AccountBalanceRepository repository;

  public BalanceService(AccountBalanceRepository repository) {
    this.repository = repository;
  }

  public AccountBalance selectBalance(BalanceRequest request) {
    return repository.find(request.acctNo()).orElse(null);
  }
}
