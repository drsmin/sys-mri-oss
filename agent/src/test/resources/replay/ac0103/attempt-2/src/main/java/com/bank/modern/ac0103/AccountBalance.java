package com.bank.modern.ac0103;

import java.time.LocalDateTime;

/** 잔액 한 건(원본 selectBalance 결과 Map 과 같은 키). */
public record AccountBalance(String acctNo, long balance, LocalDateTime lastTrnDtm) {}
