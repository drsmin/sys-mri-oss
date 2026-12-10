package com.bank.modern.ac0101;

/** 계좌 상태 코드(원본 상수 인터페이스 AccountStatus 를 enum 으로). */
public enum AccountStatus {
  ACTIVE("01"),
  DORMANT("02"),
  CLOSED("09");

  private final String code;

  AccountStatus(String code) {
    this.code = code;
  }

  public String code() {
    return code;
  }
}
