package com.bank.modern.adapter;

import com.bank.modern.bnkacc0102.RealNameVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 대외계 실명확인 운영 어댑터(원본 com.bank.common.realname.KftcRealNameVerifier). 결과 코드: 00 일치, 01 불일치, 02 확인 불가. 대외 기관
 * 연동은 원본처럼 가상이라 고객번호 끝자리로 정한다 — 실제 전문 송수신은 {@code endpoint} 로 바꿔 끼운다.
 */
@Component
public class KftcRealNameVerifier implements RealNameVerifier {

  private final String endpoint;

  public KftcRealNameVerifier(@Value("${sysmri.kftc.endpoint:tcp://kftc.example:7001}") String endpoint) {
    this.endpoint = endpoint;
  }

  @Override
  public String verify(String custNo) {
    // 대외 기관 전문 송수신 자리(가상) — endpoint
    if (custNo == null || custNo.isEmpty()) {
      return "02";
    }
    char last = custNo.charAt(custNo.length() - 1);
    if (last == '9') {
      return "01";
    }
    return last == '8' ? "02" : "00";
  }

  String endpoint() {
    return endpoint;
  }
}
