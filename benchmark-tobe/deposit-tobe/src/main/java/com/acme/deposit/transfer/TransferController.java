package com.acme.deposit.transfer;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** POST /api/v1/transfers {fromAccount, toAccount, amount, memo} → {transactionNo, fee, balanceAfter}. */
@RestController
public class TransferController {

  private final TransferService service;

  public TransferController(TransferService service) {
    this.service = service;
  }

  @PostMapping("/api/v1/transfers")
  public TransferResult transfer(@RequestBody TransferRequest req) {
    return service.transfer(req);
  }
}
