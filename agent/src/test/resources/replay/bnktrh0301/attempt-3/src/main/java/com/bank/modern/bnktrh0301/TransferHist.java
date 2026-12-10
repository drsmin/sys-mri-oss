package com.bank.modern.bnktrh0301;

/** 이체 내역 한 건(원본 TransferVO 의 조회 필드). */
public record TransferHist(long trnSeq, String fromAcctNo, String toAcctNo, long amount, String memo) {}
