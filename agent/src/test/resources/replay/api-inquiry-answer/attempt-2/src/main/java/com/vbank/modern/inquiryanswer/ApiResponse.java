package com.vbank.modern.inquiryanswer;

/** 원본 공통 응답(rtnCd 00 = 정상)과 같은 JSON 모양. */
public record ApiResponse<T>(String rtnCd, String rtnMsg, T rtnData, int totalCount) {

  public static <T> ApiResponse<T> ok(T data) {
    return new ApiResponse<>("00", "", data, 0);
  }

  public static ApiResponse<Object> error(String code, String message) {
    return new ApiResponse<>(code, message, null, 0);
  }
}
