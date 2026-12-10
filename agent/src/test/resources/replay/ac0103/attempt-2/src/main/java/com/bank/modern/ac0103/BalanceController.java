package com.bank.modern.ac0103;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 화면용 REST 엔드포인트(원본: JSP → 채널 AccountController#balance → 거래코드 AC0103). */
@RestController
public class BalanceController {

  private final BalanceService service;

  public BalanceController(BalanceService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/accounts/balance")
  public AccountBalance balance(@RequestParam(required = false) String acctNo) {
    return service.selectBalance(new BalanceRequest(acctNo));
  }
}
