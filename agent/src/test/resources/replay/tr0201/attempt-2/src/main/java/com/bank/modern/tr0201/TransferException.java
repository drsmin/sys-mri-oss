package com.bank.modern.tr0201;

/** 업무 오류. code() 가 원본 메시지 코드(E1001…)다. */
public class TransferException extends RuntimeException {

  private final String code;

  public TransferException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
