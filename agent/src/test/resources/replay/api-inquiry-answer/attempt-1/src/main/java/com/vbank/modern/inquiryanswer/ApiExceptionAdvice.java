package com.vbank.modern.inquiryanswer;

import java.util.Locale;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 원본 ApiExceptionAdvice 그대로: 업무 오류 200 + 코드, 그 밖의 예외 500 + 99. */
@RestControllerAdvice
public class ApiExceptionAdvice {

  private final MessageSource messages;

  public ApiExceptionAdvice(MessageSource messages) {
    this.messages = messages;
  }

  @ExceptionHandler(BizException.class)
  public ResponseEntity<ApiResponse<Object>> biz(BizException e) {
    String text = messages.getMessage(e.code(), e.args(), Locale.KOREA);
    return ResponseEntity.ok(ApiResponse.error(e.code(), "[" + e.code() + "] " + text));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ApiResponse<Object>> system(Exception e) {
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(ApiResponse.error("99", messages.getMessage("SYS999", null, Locale.KOREA)));
  }
}
