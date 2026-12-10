package com.bank.modern.bnkacc0102;

/** 업무 오류. code() 가 원본 메시지 코드(E3001)다. */
public class AccountOpenException extends RuntimeException {

  private final String code;

  public AccountOpenException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
