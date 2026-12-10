package com.bank.modern.tr0201;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 이체 화면용 REST. 검증은 서비스로 한다. */
@RestController
public class TransferController {

  private final TransferService service;

  public TransferController(TransferService service) {
    this.service = service;
  }

  @PostMapping("/api/transfers")
  public TransferResult transfer(@RequestBody TransferRequest request) {
    return service.transfer(request);
  }
}
