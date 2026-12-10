package com.vbank.modern.inquiryanswer;

/** 업무 오류. 코드는 messages/message.properties 의 키. */
public class BizException extends RuntimeException {

  private final String code;
  private final transient Object[] args;

  public BizException(String code, Object... args) {
    super(code);
    this.code = code;
    this.args = args;
  }

  public String code() {
    return code;
  }

  public Object[] args() {
    return args;
  }
}
