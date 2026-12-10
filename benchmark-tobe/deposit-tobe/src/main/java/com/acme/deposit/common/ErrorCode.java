package com.acme.deposit.common;

/** TO-BE 업무 오류 코드. AS-IS 메시지 코드(E1001…)와 이름이 다르다 — 대응은 검증 매핑 파일에 있다. */
public enum ErrorCode {
  INVALID_AMOUNT("이체 금액이 올바르지 않습니다."),
  SAME_ACCOUNT("같은 계좌로 이체할 수 없습니다."),
  INSUFFICIENT_BALANCE("잔액이 부족합니다."),
  ACCOUNT_NOT_FOUND("%s 계좌가 없습니다."),
  ACCOUNT_NOT_ACTIVE("%s 계좌가 정상 상태가 아닙니다.");

  private final String message;

  ErrorCode(String message) {
    this.message = message;
  }

  public String message(Object... args) {
    return String.format(message, args);
  }
}
