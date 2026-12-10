package com.bank.modern.bnktrh0301;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * [BNKTRH0301] 이체 내역 조회. 원본 TransferHistServiceImpl#getTransferHistList 를 옮긴 것(MCI HTTP 허브 뒤). 허브는 반환값을 Java 직렬화로
 * 채널에 보내고 채널은 새 클래스를 모르므로, 행을 JDK 타입(LinkedHashMap)으로 돌려준다.
 */
@Service
public class TransferHistService {

  private final TransferHistRepository repo;

  public TransferHistService(TransferHistRepository repo) {
    this.repo = repo;
  }

  public List<Map<String, Object>> getTransferHistList(TransferHistRequest in) {
    String acctNo = or(in.acctNo(), "");
    if (acctNo.isEmpty()) {
      throw new TransferHistException("E2001", "계좌번호를 입력하세요.");
    }
    return repo.find(acctNo, or(in.fromDt(), "19000101"), or(in.toDt(), "99991231")).stream()
        .map(TransferHistService::row)
        .toList();
  }

  private static Map<String, Object> row(TransferHist h) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("trnSeq", h.trnSeq());
    m.put("fromAcctNo", h.fromAcctNo());
    m.put("toAcctNo", h.toAcctNo());
    m.put("amount", h.amount());
    m.put("memo", h.memo());
    return m;
  }

  /** 원본 StringUtil.nvl: null·공백만이면 기본값, 아니면 앞뒤 공백을 자른 값. */
  private static String or(String s, String fallback) {
    return s == null || s.isBlank() ? fallback : s.strip();
  }
}
