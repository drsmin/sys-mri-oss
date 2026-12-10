package com.acme.inquiry.inquiry;

import com.acme.inquiry.common.BusinessException;
import com.acme.inquiry.common.ErrorCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 고객 문의(AS-IS InquiryController 가 SqlSessionTemplate 을 바로 부르던 것을 서비스로 옮겼다). */
@Service
public class InquiryService {

  private static final DateTimeFormatter YMD = DateTimeFormatter.BASIC_ISO_DATE;

  private final JdbcClient jdbc;

  public InquiryService(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** 상태·고객번호로 거른다(빈 문자열은 조건 없음 — AS-IS 매퍼의 test 식). 없으면 NO_INQUIRY. */
  public List<Inquiry> search(String status, String customerNo) {
    boolean byStatus = status != null && !status.isEmpty();
    boolean byCustomer = customerNo != null && !customerNo.isEmpty();
    String sql =
        "SELECT INQ_NO, CUST_NO, TITLE, STATUS, REG_DT FROM TB_INQUIRY WHERE 1 = 1"
            + (byStatus ? " AND STATUS = :status" : "")
            + (byCustomer ? " AND CUST_NO = :customerNo" : "")
            // [차이 1] 정렬을 문의번호로만 — AS-IS 는 등록일 내림차순이 먼저
            + " ORDER BY INQ_NO";
    JdbcClient.StatementSpec q = jdbc.sql(sql);
    if (byStatus) {
      q = q.param("status", status);
    }
    if (byCustomer) {
      q = q.param("customerNo", customerNo);
    }
    List<Inquiry> rows =
        q.query(
                (rs, i) ->
                    new Inquiry(
                        rs.getString("INQ_NO"),
                        rs.getString("CUST_NO"),
                        rs.getString("TITLE"),
                        null,
                        rs.getString("STATUS"),
                        null,
                        day(rs)))
            .list();
    if (rows.isEmpty()) {
      throw new BusinessException(ErrorCode.NO_INQUIRY);
    }
    return rows;
  }

  public Inquiry find(String inquiryNo) {
    return jdbc.sql(
            "SELECT INQ_NO, CUST_NO, TITLE, CONTENT, STATUS, ANSWER, REG_DT FROM TB_INQUIRY WHERE INQ_NO = :no")
        .param("no", inquiryNo)
        .query(
            (rs, i) ->
                new Inquiry(
                    rs.getString("INQ_NO"),
                    rs.getString("CUST_NO"),
                    rs.getString("TITLE"),
                    rs.getString("CONTENT"),
                    rs.getString("STATUS"),
                    rs.getString("ANSWER"),
                    day(rs)))
        .optional()
        // [차이 2] 없는 문의를 오류 대신 빈 성공으로 — AS-IS 는 E002
        .orElse(null);
  }

  /** 열린 문의에만 답한다. */
  @Transactional
  public int answer(AnswerRequest r) {
    if (r == null || r.inquiryNo() == null) {
      throw new BusinessException(ErrorCode.REQUIRED_VALUE, "inqNo");
    }
    int n =
        jdbc.sql(
                """
                UPDATE TB_INQUIRY
                   SET ANSWER = :answer, STATUS = 'ANSWERED', UPT_USER_ID = :by, UPT_TS = CURRENT_TIMESTAMP
                 WHERE INQ_NO = :no AND STATUS = 'OPEN'
                """)
            .param("answer", r.answer())
            // [차이 3] 작성자 기본값 ANONYMOUS 누락 — AS-IS 는 AuditAspect 가 넣었다(컨트롤러만 보면 안 보인다)
            .param("by", r.answeredBy())
            .param("no", r.inquiryNo())
            .update();
    if (n == 0) {
      throw new BusinessException(ErrorCode.NOT_ANSWERABLE, r.inquiryNo());
    }
    return n;
  }

  private static LocalDate day(ResultSet rs) throws SQLException {
    return LocalDate.parse(rs.getString("REG_DT"), YMD);
  }
}
