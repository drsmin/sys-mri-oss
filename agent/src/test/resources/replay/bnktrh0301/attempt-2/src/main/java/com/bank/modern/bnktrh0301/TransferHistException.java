package com.bank.modern.bnktrh0301;

/** 업무 오류. code() 가 원본 메시지 코드(E2001)다. */
public class TransferHistException extends RuntimeException {

  private final String code;

  public TransferHistException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
