package com.bank.modern.bnkacc0102;

/**
 * 대외계 실명확인 포트(원본 com.bank.common.realname.RealNameVerifier). 결과 코드: 00 일치, 01 불일치, 02 확인 불가. 구현(대외계 어댑터)은
 * 이 거래 밖에서 따로 옮긴다.
 */
public interface RealNameVerifier {

  String verify(String custNo);
}
