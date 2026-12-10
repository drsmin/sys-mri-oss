package com.acme.deposit.account;

/** 계좌 상태. DB 에는 AS-IS 코드(01·02·09) 그대로 있다. */
public enum AccountStatus {
  ACTIVE("01"),
  DORMANT("02"),
  CLOSED("09");

  private final String dbCode;

  AccountStatus(String dbCode) {
    this.dbCode = dbCode;
  }

  public String dbCode() {
    return dbCode;
  }

  public static AccountStatus ofDb(String code) {
    for (AccountStatus s : values()) {
      if (s.dbCode.equals(code)) {
        return s;
      }
    }
    throw new IllegalArgumentException("모르는 계좌 상태: " + code);
  }
}
