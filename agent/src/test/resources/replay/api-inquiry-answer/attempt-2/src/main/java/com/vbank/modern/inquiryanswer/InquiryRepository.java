package com.vbank.modern.inquiryanswer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InquiryRepository {

  private final JdbcClient jdbc;

  public InquiryRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public int updateAnswer(String inqNo, String answer, String uptUserId) {
    return jdbc.sql(
            """
            UPDATE TB_INQUIRY
            SET    ANSWER = :answer, STATUS = 'ANSWERED', UPT_USER_ID = :uptUserId, UPT_TS = CURRENT_TIMESTAMP
            WHERE  INQ_NO = :inqNo AND STATUS = 'OPEN'
            """)
        .param("answer", answer)
        .param("uptUserId", uptUserId)
        .param("inqNo", inqNo)
        .update();
  }
}
