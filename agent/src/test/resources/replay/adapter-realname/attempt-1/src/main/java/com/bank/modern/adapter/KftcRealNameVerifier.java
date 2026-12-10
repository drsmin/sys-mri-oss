package com.bank.modern.adapter;

import com.bank.modern.bnkacc0102.RealNameVerifier;
import org.springframework.stereotype.Component;

/** 대외계 실명확인 운영 어댑터(원본 com.bank.common.realname.KftcRealNameVerifier). 대외 기관 연동은 원본처럼 가상이다. */
@Component
public class KftcRealNameVerifier implements RealNameVerifier {

  @Override
  public String verify(String custNo) {
    char last = custNo.charAt(custNo.length() - 1);
    if (last == '9') {
      return "01";
    }
    return last == '8' ? "02" : "00";
  }
}
