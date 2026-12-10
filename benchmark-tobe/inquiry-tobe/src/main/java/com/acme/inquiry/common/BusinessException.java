package com.acme.inquiry.common;

/** 업무 오류. */
public class BusinessException extends RuntimeException {

  private final ErrorCode code;

  public BusinessException(ErrorCode code, Object... args) {
    super(code.message(args));
    this.code = code;
  }

  public ErrorCode getCode() {
    return code;
  }
}
