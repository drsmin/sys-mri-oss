package com.vbank.modern.inquiryanswer;

import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InquiryAnswerService {

  /** 원본 AuditAspect 가 SqlSessionTemplate.update 에 넣던 기본 작성자. */
  static final String ANONYMOUS = "ANONYMOUS";

  private final InquiryRepository repository;

  public InquiryAnswerService(InquiryRepository repository) {
    this.repository = repository;
  }

  @Transactional
  public int answer(Map<String, Object> params) {
    if (params == null || params.get("inqNo") == null) {
      throw new BizException("E004", "inqNo");
    }
    Object user = params.get("uptUserId");
    int n =
        repository.updateAnswer(
            String.valueOf(params.get("inqNo")),
            (String) params.get("answer"),
            user == null ? ANONYMOUS : String.valueOf(user));
    if (n == 0) {
      throw new BizException("E003", String.valueOf(params.get("inqNo")));
    }
    return n;
  }
}
