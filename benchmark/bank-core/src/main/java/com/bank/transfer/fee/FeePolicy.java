package com.bank.transfer.fee;

/**
 * 이체 수수료 정책. 구현체는 Spring XML 에서 고른다(transferService 의 feePolicy 속성).
 */
public interface FeePolicy {

    /** 출금 계좌·금액에 대한 수수료(원). */
    long calculate(String acctNo, long amount);
}
