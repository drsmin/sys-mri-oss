package com.acme.inquiry.common;

import org.springframework.http.HttpStatus;

/** 업무 오류 — AS-IS 는 HTTP 200 + rtnCd, TO-BE 는 HTTP 상태로 나눴다. */
public enum ErrorCode {
  NO_INQUIRY(HttpStatus.NOT_FOUND, "조회된 문의가 없습니다."),
  INQUIRY_NOT_FOUND(HttpStatus.NOT_FOUND, "문의(%s)를 찾을 수 없습니다."),
  NOT_ANSWERABLE(HttpStatus.CONFLICT, "답변할 수 없는 문의입니다: %s"),
  REQUIRED_VALUE(HttpStatus.BAD_REQUEST, "필수 값이 없습니다: %s");

  private final HttpStatus status;
  private final String message;

  ErrorCode(HttpStatus status, String message) {
    this.status = status;
    this.message = message;
  }

  public HttpStatus status() {
    return status;
  }

  public String message(Object... args) {
    return String.format(message, args);
  }
}
