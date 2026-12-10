package com.bank.common.realname;

/**
 * 실명확인(대외계 연동). 계좌 개설 전에 고객 실명을 바깥 기관에 조회한다 — 결과 코드를 돌려받는다.
 * 구현체(대외계 어댑터)는 빈 정의(context-service.xml)로 정한다.
 */
public interface RealNameVerifier {

    /** 결과 코드: 00 일치, 01 불일치, 02 확인 불가. */
    String verify(String custNo);
}
