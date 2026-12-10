package com.acme.deposit.account;

import java.time.LocalDate;

/** 고객 계좌 한 줄. AS-IS AccountVO(acctNo·acctNm·openDt CHAR(8)…)와 이름·타입이 다르다. */
public record AccountSummary(
    String accountNumber,
    String customerNo,
    String customerName,
    String nickname,
    long balance,
    AccountStatus status,
    LocalDate openedOn) {}
