package com.bank.modern.tr0201;

/** 이체 결과: 거래 일련번호, 수수료, 출금 뒤 잔액. */
public record TransferResult(long trnSeq, long fee, long balance) {}
