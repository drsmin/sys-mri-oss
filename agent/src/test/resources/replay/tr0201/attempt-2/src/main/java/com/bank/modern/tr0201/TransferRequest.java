package com.bank.modern.tr0201;

/** 이체 입력(게이트웨이가 넘기는 문자열 그대로). */
public record TransferRequest(String fromAcctNo, String toAcctNo, String amount, String memo) {}
