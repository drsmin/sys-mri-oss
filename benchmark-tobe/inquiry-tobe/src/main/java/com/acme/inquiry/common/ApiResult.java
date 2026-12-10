package com.acme.inquiry.common;

/** TO-BE 공통 응답 {code, message, data} — AS-IS 의 rtnCd·rtnMsg·rtnData·totalCount 봉투를 바꿨다. */
public record ApiResult<T>(String code, String message, T data) {

  public static <T> ApiResult<T> ok(T data) {
    return new ApiResult<>("SUCCESS", null, data);
  }
}
