package com.bank.modern.bnktrh0301;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 이체 내역 화면용 REST. 검증은 서비스로 한다(MCI 허브는 서비스를 부른다). */
@RestController
public class TransferHistController {

  private final TransferHistService service;

  public TransferHistController(TransferHistService service) {
    this.service = service;
  }

  @GetMapping("/api/transfer-hist")
  public List<Map<String, Object>> list(
      @RequestParam String acctNo,
      @RequestParam(required = false) String fromDt,
      @RequestParam(required = false) String toDt) {
    return service.getTransferHistList(new TransferHistRequest(acctNo, fromDt, toDt));
  }
}
