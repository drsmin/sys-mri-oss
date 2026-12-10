package com.bank.modern.bnkacc0102;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * [BNKACC0102] 계좌 개설. 원본 AccountServiceImpl#openAccount 를 옮긴 것(MCI TCP 수신부 뒤). 반환 = acctNo·openDtm Map — 수신부가 응답
 * 레이아웃 ACC0102R 로 조립한다. 트랜잭션은 원본 tx:advice(*ServiceImpl.*, rollback-for=Exception)처럼 메서드 하나.
 */
@Service
public class AccountOpenService {

  private static final String ACTIVE = "01";

  private final AccountOpenRepository repo;

  public AccountOpenService(AccountOpenRepository repo) {
    this.repo = repo;
  }

  @Transactional(rollbackFor = Exception.class)
  public Map<String, String> openAccount(OpenAccountRequest in) {
    String custNo = or(in.custNo(), "");
    if (!repo.customerExists(custNo)) {
      throw new AccountOpenException("E3001", "고객이 없습니다: " + custNo);
    }
    String acctNo = repo.nextAcctNo();
    long balance = Long.parseLong(or(in.initAmt(), "0"));
    repo.insert(acctNo, custNo, or(in.acctNm(), "보통예금"), balance, ACTIVE);
    Map<String, String> out = new LinkedHashMap<>();
    out.put("acctNo", acctNo);
    out.put("openDtm", LocalDateTime.now().toString());
    return out;
  }

  /** 안 보낸 값이면 기본값. */
  private static String or(String s, String fallback) {
    return s == null ? fallback : s.strip();
  }
}
