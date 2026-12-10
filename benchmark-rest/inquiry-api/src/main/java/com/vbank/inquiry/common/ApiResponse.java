package com.vbank.inquiry.common;

import lombok.Getter;
import lombok.Setter;

/** 모든 API 의 공통 응답. rtnCd 00 = 정상. */
@Getter
@Setter
public class ApiResponse<T> {

  private String rtnCd = "00";
  private String rtnMsg = "";
  private T rtnData;
  private int totalCount = 0;

  public static <T> ApiResponse<T> of(T data) {
    ApiResponse<T> r = new ApiResponse<T>();
    r.setRtnData(data);
    return r;
  }
}
