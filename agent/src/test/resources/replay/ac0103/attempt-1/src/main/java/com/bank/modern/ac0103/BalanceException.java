package com.bank.modern.ac0103;

/** 잔액 조회 업무 오류. */
public class BalanceException extends RuntimeException {

  private static final long serialVersionUID = 1L;
  private final String code;

  public BalanceException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
