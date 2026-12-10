package com.bank.modern.ac0101;

import java.util.List;
import org.springframework.stereotype.Service;

/** 고객 계좌 목록(원본 AccountServiceImpl#getAccountList). */
@Service
public class AccountListService {

  private final AccountListRepository repository;

  public AccountListService(AccountListRepository repository) {
    this.repository = repository;
  }

  public List<AccountSummary> getAccountList(AccountListRequest request) {
    String custNo = request.custNo();
    if (custNo == null || custNo.isBlank()) {
      return List.of();
    }
    return repository.findByCustomer(custNo, AccountStatus.CLOSED);
  }
}
