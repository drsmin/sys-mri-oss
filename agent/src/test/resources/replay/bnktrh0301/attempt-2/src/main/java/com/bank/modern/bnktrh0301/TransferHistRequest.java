package com.bank.modern.bnktrh0301;

/** 이체 내역 조회 입력(MCI 허브가 넘기는 요청 매개변수 그대로, yyyyMMdd). */
public record TransferHistRequest(String acctNo, String fromDt, String toDt) {}
