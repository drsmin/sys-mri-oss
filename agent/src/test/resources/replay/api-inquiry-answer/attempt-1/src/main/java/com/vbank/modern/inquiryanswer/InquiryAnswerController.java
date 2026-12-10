package com.vbank.modern.inquiryanswer;

import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InquiryAnswerController {

  private final InquiryAnswerService service;

  public InquiryAnswerController(InquiryAnswerService service) {
    this.service = service;
  }

  @PostMapping("/inquiry/answer")
  public ApiResponse<Map<String, Object>> answer(
      @RequestBody(required = false) Map<String, Object> params) {
    return ApiResponse.ok(Map.of("updated", service.answer(params)));
  }
}
