package com.vbank.inquiry.common;

import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 업무 오류는 HTTP 200 + rtnCd 오류 코드, 그 밖의 예외는 500 + rtnCd 99. */
@RestControllerAdvice
public class ApiExceptionAdvice {

  @Autowired private MessageSource messageSource;

  @ExceptionHandler(BizException.class)
  public ResponseEntity<ApiResponse<Object>> biz(BizException e) {
    ApiResponse<Object> r = new ApiResponse<Object>();
    r.setRtnCd(e.getErrCd());
    r.setRtnMsg(
        "[" + e.getErrCd() + "] " + messageSource.getMessage(e.getErrCd(), e.getArgs(), Locale.KOREA));
    return new ResponseEntity<ApiResponse<Object>>(r, HttpStatus.OK);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ApiResponse<Object>> system(Exception e) {
    ApiResponse<Object> r = new ApiResponse<Object>();
    r.setRtnCd("99");
    r.setRtnMsg(messageSource.getMessage("SYS999", null, Locale.KOREA));
    return new ResponseEntity<ApiResponse<Object>>(r, HttpStatus.INTERNAL_SERVER_ERROR);
  }
}
