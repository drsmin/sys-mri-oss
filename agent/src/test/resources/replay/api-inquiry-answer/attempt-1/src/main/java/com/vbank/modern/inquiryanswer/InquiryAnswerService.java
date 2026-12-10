package com.vbank.modern.inquiryanswer;

import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InquiryAnswerService {

  private final InquiryRepository repository;

  public InquiryAnswerService(InquiryRepository repository) {
    this.repository = repository;
  }

  @Transactional
  public int answer(Map<String, Object> params) {
    if (params == null || params.get("inqNo") == null) {
      throw new BizException("E004", "inqNo");
    }
    int n =
        repository.updateAnswer(
            String.valueOf(params.get("inqNo")),
            (String) params.get("answer"),
            (String) params.get("uptUserId"));
    if (n == 0) {
      throw new BizException("E003", String.valueOf(params.get("inqNo")));
    }
    return n;
  }
}
