package com.acme.deposit.common;

/** 업무 오류. 컨트롤러 조언이 422 {code, message} 로 바꾼다. */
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
