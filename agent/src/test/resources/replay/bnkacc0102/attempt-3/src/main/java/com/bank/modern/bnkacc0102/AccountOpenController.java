package com.bank.modern.bnkacc0102;

import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 계좌 개설 REST(나중에 채널이 MCI 전문을 걷어 낼 때 쓴다). 검증은 서비스로 한다(MCI 수신부는 서비스를 부른다). */
@RestController
public class AccountOpenController {

  private final AccountOpenService service;

  public AccountOpenController(AccountOpenService service) {
    this.service = service;
  }

  @PostMapping("/api/accounts")
  public Map<String, String> open(@RequestBody OpenAccountRequest request) {
    return service.openAccount(request);
  }
}
