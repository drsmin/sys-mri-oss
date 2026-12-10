package com.bank.modern.ac0101;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 화면용 REST 엔드포인트(원본: JSP → 채널 컨트롤러 → 거래코드 AC0101). */
@RestController
public class AccountListController {

  private final AccountListService service;

  public AccountListController(AccountListService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/accounts")
  public List<AccountSummary> list(@RequestParam(required = false) String custNo) {
    return service.getAccountList(new AccountListRequest(custNo));
  }
}
