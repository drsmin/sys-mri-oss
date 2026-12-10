package com.bank.common.code;

/**
 * 계좌 상태 코드.
 * (enum 도입 전 관행: 상수 인터페이스. 분석기는 이것을 TYPE 으로만 보고 CALLS 를 만들지 않는다.)
 */
public interface AccountStatus {

    /** 정상 */
    String ACTIVE = "01";

    /** 휴면 */
    String DORMANT = "02";

    /** 해지 */
    String CLOSED = "09";
}
