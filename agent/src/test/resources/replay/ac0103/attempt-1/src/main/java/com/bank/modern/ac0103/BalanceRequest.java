package com.bank.modern.ac0103;

/** 잔액 조회 요청(원본 거래 AC0103 입력). */
public record BalanceRequest(String acctNo) {}
