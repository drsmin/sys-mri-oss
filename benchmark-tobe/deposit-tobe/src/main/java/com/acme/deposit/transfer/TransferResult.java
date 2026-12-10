package com.acme.deposit.transfer;

/** 이체 결과. AS-IS 응답 trnSeq·fee·balance 에 해당한다. */
public record TransferResult(long transactionNo, long fee, long balanceAfter) {}
