package com.bank.modern.ac0101;

/** 계좌 한 줄(원본 AccountVO 와 같은 필드 이름). */
public record AccountSummary(
    String acctNo,
    String custNo,
    String custNm,
    String acctNm,
    long balance,
    String status,
    String openDt) {}
