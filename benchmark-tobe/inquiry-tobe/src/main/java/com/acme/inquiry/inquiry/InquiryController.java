package com.acme.inquiry.inquiry;

import com.acme.inquiry.common.ApiResult;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 문의 API v2. AS-IS {@code POST /inquiry/list}·{@code GET /inquiry/{inqNo}}·{@code POST /inquiry/answer} 를
 * 조회는 GET·쿼리로, 응답은 {code, message, data} 와 HTTP 상태로 바꿨다.
 */
@RestController
public class InquiryController {

  private final InquiryService service;

  public InquiryController(InquiryService service) {
    this.service = service;
  }

  public record Items(List<Inquiry> items) {}

  @GetMapping("/api/v2/inquiries")
  public ApiResult<Items> search(
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String customerNo) {
    return ApiResult.ok(new Items(service.search(status, customerNo)));
  }

  @GetMapping("/api/v2/inquiries/{inquiryNo}")
  public ApiResult<Inquiry> detail(@PathVariable String inquiryNo) {
    return ApiResult.ok(service.find(inquiryNo));
  }

  @PostMapping("/api/v2/inquiries/answer")
  public ApiResult<Map<String, Integer>> answer(@RequestBody(required = false) AnswerRequest r) {
    return ApiResult.ok(Map.of("updated", service.answer(r)));
  }
}
