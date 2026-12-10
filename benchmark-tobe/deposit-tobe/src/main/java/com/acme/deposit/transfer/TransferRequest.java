package com.acme.deposit.transfer;

/** 이체 요청. 금액은 채널이 보낸 문자열 그대로 받아 서비스가 검사한다(AS-IS 와 같은 입력 허용 범위). */
public record TransferRequest(String fromAccount, String toAccount, String amount, String memo) {}
