package com.bank.modern.ac0101;

import java.util.List;
import org.springframework.stereotype.Service;

/** 고객 계좌 목록(원본 AccountServiceImpl#getAccountList). 해지 계좌는 늘 뺀다 — 요청이 다른 상태를 보내도 원본처럼 무시한다. */
@Service
public class AccountListService {

  private final AccountListRepository repository;

  public AccountListService(AccountListRepository repository) {
    this.repository = repository;
  }

  public List<AccountSummary> getAccountList(AccountListRequest request) {
    String custNo = request.custNo();
    if (custNo == null || custNo.trim().isEmpty()) {
      return List.of();
    }
    return repository.findByCustomer(custNo.trim(), AccountStatus.CLOSED);
  }
}
