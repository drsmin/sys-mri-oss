package com.bank.modern.bnkacc0102;

/** 계좌 개설 입력 = 전문 ACC0102 개별부를 수신부가 잘라 읽은 값(고객번호 10 · 계좌명 50 · 최초입금액 15 숫자). */
public record OpenAccountRequest(String custNo, String acctNm, String initAmt) {}
