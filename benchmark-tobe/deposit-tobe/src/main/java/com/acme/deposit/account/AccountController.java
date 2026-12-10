package com.acme.deposit.account;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/v1/accounts?customerNo= → {"accounts": […]}. */
@RestController
public class AccountController {

  private final AccountQueryService service;

  public AccountController(AccountQueryService service) {
    this.service = service;
  }

  public record AccountList(List<AccountSummary> accounts) {}

  @GetMapping("/api/v1/accounts")
  public AccountList accounts(@RequestParam(required = false) String customerNo) {
    return new AccountList(service.findAccounts(customerNo));
  }
}
