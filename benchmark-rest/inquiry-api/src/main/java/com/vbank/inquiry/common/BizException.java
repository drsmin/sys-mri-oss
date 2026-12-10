package com.vbank.inquiry.common;

/** 업무 오류. 코드는 messages/message.properties 의 키. */
public class BizException extends Exception {

  private static final long serialVersionUID = 1L;
  private final String errCd;
  private final String[] args;

  public BizException(String errCd, String... args) {
    super(errCd);
    this.errCd = errCd;
    this.args = args;
  }

  public String getErrCd() {
    return errCd;
  }

  public String[] getArgs() {
    return args;
  }
}
