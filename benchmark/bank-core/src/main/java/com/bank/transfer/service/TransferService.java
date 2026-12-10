package com.bank.transfer.service;

import java.util.Map;

/**
 * 이체 서비스.
 */
public interface TransferService {

    /**
     * [TR0201] 계좌 이체. 입력 fromAcctNo, toAcctNo, amount, memo. 출력 trnSeq, balance.
     */
    Map transfer(Map input);
}
