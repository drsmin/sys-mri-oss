package com.bank.modern.bnkacc0102;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * [BNKACC0102] 계좌 개설. 원본 AccountServiceImpl#openAccount 를 옮긴 것(MCI TCP 수신부 뒤). 반환 = acctNo·openDtm Map — 수신부가 응답
 * 레이아웃 ACC0102R 로 조립한다. 고객 확인 뒤 대외계 실명확인(값을 돌려받는 포트)이 00 이 아니면 개설하지 않는다. 트랜잭션은 원본 tx:advice(*ServiceImpl.*, rollback-for=Exception)처럼 메서드 하나.
 */
@Service
public class AccountOpenService {

  private static final String ACTIVE = "01";

  /** 원본 개설 일시 형식 — 채널이 응답 레이아웃(openDtm 14)으로 읽는다. */
  private static final DateTimeFormatter OPEN_DTM = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

  private final AccountOpenRepository repo;
  private final RealNameVerifier realName;

  public AccountOpenService(AccountOpenRepository repo, RealNameVerifier realName) {
    this.repo = repo;
    this.realName = realName;
  }

  @Transactional(rollbackFor = Exception.class)
  public Map<String, String> openAccount(OpenAccountRequest in) {
    String custNo = or(in.custNo(), "");
    if (!repo.customerExists(custNo)) {
      throw new AccountOpenException("E3001", "고객이 없습니다: " + custNo);
    }
    String result = realName.verify(custNo);
    if (!"00".equals(result)) {
      throw new AccountOpenException("E3002", "실명확인 결과가 일치하지 않습니다(" + result + "): " + custNo);
    }
    String acctNo = repo.nextAcctNo();
    long balance = Long.parseLong(or(in.initAmt(), "0"));
    repo.insert(acctNo, custNo, or(in.acctNm(), "보통예금"), balance, ACTIVE);
    Map<String, String> out = new LinkedHashMap<>();
    out.put("acctNo", acctNo);
    out.put("openDtm", LocalDateTime.now().format(OPEN_DTM));
    return out;
  }

  /** 원본 StringUtil.nvl: null·공백만이면 기본값. MCI 전문에서는 안 보낸 값이 null 이 아니라 빈 문자열로 온다. */
  private static String or(String s, String fallback) {
    return s == null || s.isBlank() ? fallback : s.strip();
  }
}
