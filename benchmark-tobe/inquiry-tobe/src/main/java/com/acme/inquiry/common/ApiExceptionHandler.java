package com.acme.inquiry.common;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 업무 오류는 그 HTTP 상태 + {code, message}, 그 밖은 500 INTERNAL_ERROR. */
@RestControllerAdvice
public class ApiExceptionHandler {

  @ExceptionHandler(BusinessException.class)
  ResponseEntity<ApiResult<Void>> business(BusinessException e) {
    return ResponseEntity.status(e.getCode().status())
        .body(new ApiResult<>(e.getCode().name(), e.getMessage(), null));
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ApiResult<Void>> other(Exception e) {
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(new ApiResult<>("INTERNAL_ERROR", "처리 중 오류가 발생했습니다.", null));
  }
}
