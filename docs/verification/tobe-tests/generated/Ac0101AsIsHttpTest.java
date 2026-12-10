package com.acme.deposit.asis;

import com.acme.deposit.DepositApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/**
 * [AC0101] 계좌 조회 — AS-IS 기준 TO-BE 회귀 테스트(SYS-MRI 생성, LLM 없음).
 *
 * <p>기대값은 AS-IS {@code com.bank.account.service.impl.AccountServiceImpl#getAccountList} 를 실제로 돌려 기록한 응답 그대로다(케이스 9개). 대상: TO-BE 컨트롤러 {@code GET /api/v1/accounts}(MockMvc).
 * 이름·오류 코드 대응과 가림 규칙은 {@code src/test/resources/asis/ac0101/mapping.properties}.
 * 비교: 응답(errCode·data). 빼는 것: errMsg, ext.
 *
 * <p>고치는 법: 호출 모양이 바뀌면 {@code call(…)}, 이름 대응이 바뀌면 매핑 파일. 기대값 블록을 고치는 것은 AS-IS 와 다르게 가기로 한
 * 결정이다 — 그 케이스에 사유를 주석으로 남긴다. 다시 생성하면({@code sysmri tobe-tests}) 이 파일은 덮인다.
 */
@SpringBootTest(
    classes = DepositApplication.class,
    properties = {
      "spring.datasource.url=" + Ac0101AsIsHttpTest.DB,
      "spring.datasource.username=sa",
      "spring.datasource.password=",
      "spring.sql.init.mode=never",
      "spring.flyway.enabled=false"
    })
@AutoConfigureMockMvc
class Ac0101AsIsHttpTest {

  static final String DB = "jdbc:h2:mem:asis_ac0101_http;MODE=Oracle;DB_CLOSE_DELAY=-1";
  private static final AsIsCheck CHECK = AsIsCheck.load("/asis/ac0101", DB);

  @Autowired private MockMvc mvc;

  @Test
  @DisplayName("c01 기준(모든 키 = 첫 값)")
  void c01() {
    CHECK.verifyHttp("c01", mvc,
        """
        {"custNo":"C000000001"}
        """,
        """
        {
          "data": [
            {"acctNm":"급여통장","acctNo":"11000000000001","balance":320000,"custNm":"김가상","custNo":"C000000001","openDt":"20200101","status":"01"},
            {"acctNm":"보통예금","acctNo":"11000000000003","balance":1500000,"custNm":"김가상","custNo":"C000000001","openDt":"20200102","status":"01"},
            {"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}
          ],
          "errCode": "0000"
        }
        """);
  }

  @Test
  @DisplayName("c02 custNo = C000000002")
  void c02() {
    CHECK.verifyHttp("c02", mvc,
        """
        {"custNo":"C000000002"}
        """,
        """
        {
          "data": [
            {"acctNm":"보통예금","acctNo":"11000000000005","balance":99000000000,"custNm":"이가상","custNo":"C000000002","openDt":"20210316","status":"01"}
          ],
          "errCode": "0000"
        }
        """);
  }

  @Test
  @DisplayName("c03 custNo = C000000003")
  void c03() {
    CHECK.verifyHttp("c03", mvc,
        """
        {"custNo":"C000000003"}
        """,
        """
        {"data":[],"errCode":"0000"}
        """);
  }

  @Test
  @DisplayName("c04 custNo = C000000004")
  void c04() {
    CHECK.verifyHttp("c04", mvc,
        """
        {"custNo":"C000000004"}
        """,
        """
        {"data":[],"errCode":"0000"}
        """);
  }

  @Test
  @DisplayName("c05 custNo 앞뒤 공백")
  void c05() {
    CHECK.verifyHttp("c05", mvc,
        """
        {"custNo":" C000000001 "}
        """,
        """
        {
          "data": [
            {"acctNm":"급여통장","acctNo":"11000000000001","balance":320000,"custNm":"김가상","custNo":"C000000001","openDt":"20200101","status":"01"},
            {"acctNm":"보통예금","acctNo":"11000000000003","balance":1500000,"custNm":"김가상","custNo":"C000000001","openDt":"20200102","status":"01"},
            {"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}
          ],
          "errCode": "0000"
        }
        """);
  }

  @Test
  @DisplayName("c06 custNo 빈 문자열")
  void c06() {
    CHECK.verifyHttp("c06", mvc,
        """
        {"custNo":""}
        """,
        """
        {"data":[],"errCode":"0000"}
        """);
  }

  @Test
  @DisplayName("c07 custNo 공백만")
  void c07() {
    CHECK.verifyHttp("c07", mvc,
        """
        {"custNo":"   "}
        """,
        """
        {"data":[],"errCode":"0000"}
        """);
  }

  @Test
  @DisplayName("c08 custNo 보내지 않음")
  void c08() {
    CHECK.verifyHttp("c08", mvc,
        """
        {}
        """,
        """
        {"data":[],"errCode":"0000"}
        """);
  }

  @Test
  @DisplayName("c09 custNo 없는 값")
  void c09() {
    CHECK.verifyHttp("c09", mvc,
        """
        {"custNo":"ZZ_NOT_FOUND"}
        """,
        """
        {"data":[],"errCode":"0000"}
        """);
  }
}
