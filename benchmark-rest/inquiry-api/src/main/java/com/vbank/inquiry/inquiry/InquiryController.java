package com.vbank.inquiry.inquiry;

import com.vbank.inquiry.common.ApiResponse;
import com.vbank.inquiry.common.BizException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Resource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 고객 문의. 서비스 계층 없이 SqlSessionTemplate 을 바로 부른다(현장에 흔한 비정형 P08). */
@RestController
public class InquiryController {

  @Resource(name = "sqlSessionTemplate")
  private SqlSessionTemplate dao;

  /** 문의 목록. 상태·고객번호로 거르고, 결과가 없으면 업무 오류 E001. */
  @PostMapping("/inquiry/list")
  public ApiResponse<Map<String, Object>> list(
      @RequestBody(required = false) Map<String, String> params) throws BizException {
    if (params == null) {
      params = new HashMap<String, String>();
    }
    List<Map<String, Object>> rows = dao.selectList("inquiry.selectInquiryList", params);
    if (rows == null || rows.isEmpty()) {
      throw new BizException("E001");
    }
    Map<String, Object> data = new HashMap<String, Object>();
    data.put("list", rows);
    ApiResponse<Map<String, Object>> r = ApiResponse.of(data);
    r.setTotalCount(rows.size());
    return r;
  }

  /** 문의 한 건. 없으면 E002(문의번호를 메시지에 넣는다). */
  @GetMapping("/inquiry/{inqNo}")
  public ApiResponse<Map<String, Object>> detail(@PathVariable("inqNo") String inqNo)
      throws BizException {
    Map<String, Object> row = dao.selectOne("inquiry.selectInquiry", inqNo);
    if (row == null) {
      throw new BizException("E002", inqNo);
    }
    return ApiResponse.of(row);
  }

  /** 답변 등록. 상태를 ANSWERED 로 바꾼다. 바뀐 행이 없으면 E003. */
  @PostMapping("/inquiry/answer")
  public ApiResponse<Map<String, Object>> answer(
      @RequestBody(required = false) Map<String, Object> params) throws BizException {
    if (params == null || params.get("inqNo") == null) {
      throw new BizException("E004", "inqNo");
    }
    int n = dao.update("inquiry.updateAnswer", params);
    if (n == 0) {
      throw new BizException("E003", String.valueOf(params.get("inqNo")));
    }
    Map<String, Object> data = new HashMap<String, Object>();
    data.put("updated", n);
    return ApiResponse.of(data);
  }
}
