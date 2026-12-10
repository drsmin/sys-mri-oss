package com.acme.deposit.asis;

import com.acme.deposit.DepositApplication;
import com.acme.deposit.notify.NotificationPort;
import com.acme.deposit.transfer.TransferRequest;
import com.acme.deposit.transfer.TransferService;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * [TR0201] 계좌 이체 — AS-IS 기준 TO-BE 회귀 테스트(SYS-MRI 생성, LLM 없음).
 *
 * <p>기대값은 AS-IS {@code com.bank.transfer.service.impl.TransferServiceImpl#transfer} 를 실제로 돌려 기록한 응답 그대로다(케이스 38개). 대상: TO-BE 빈 메서드 {@code TransferService#transfer}.
 * 이름·오류 코드 대응과 가림 규칙은 {@code src/test/resources/asis/tr0201/mapping.properties}.
 * 비교: 응답(errCode·data), 거래 뒤 테이블 차이 db(TB_ACCOUNT·TB_TRANSFER_HIST), 외부 연동 호출 ext. 빼는 것: 없음.
 *
 * <p>고치는 법: 호출 모양이 바뀌면 {@code call(…)}, 이름 대응이 바뀌면 매핑 파일. 기대값 블록을 고치는 것은 AS-IS 와 다르게 가기로 한
 * 결정이다 — 그 케이스에 사유를 주석으로 남긴다. 다시 생성하면({@code sysmri tobe-tests}) 이 파일은 덮인다.
 */
@SpringBootTest(
    classes = DepositApplication.class,
    properties = {
      "spring.datasource.url=" + Tr0201AsIsTest.DB,
      "spring.datasource.username=sa",
      "spring.datasource.password=",
      "spring.sql.init.mode=never",
      "spring.flyway.enabled=false"
    })
@Import(Tr0201AsIsTest.AsIsPorts.class)
class Tr0201AsIsTest {

  static final String DB = "jdbc:h2:mem:asis_tr0201;MODE=Oracle;DB_CLOSE_DELAY=-1";
  private static final AsIsCheck CHECK = AsIsCheck.load("/asis/tr0201", DB);

  @Autowired private TransferService target;

  /** AS-IS 입력(매핑으로 TO-BE 이름이 된 값) → TO-BE 호출. 시그니처가 바뀌면 여기만 고친다. */
  private Object call(Map<String, Object> in) throws Exception {
    return target.transfer(CHECK.bind(in, TransferRequest.class));
  }

  /** 외부 연동 포트는 실제 어댑터 대신 기록용 구현 — 호출을 AS-IS 와 비교하고, 돌려받는 값은 AS-IS 가 받은 값을 재생한다. */
  @TestConfiguration
  static class AsIsPorts {
    @Bean
    @Primary
    NotificationPort notificationPortAsIs() {
      return CHECK.port(NotificationPort.class);
    }
  }

  @Test
  @DisplayName("c01 기준(모든 키 = 첫 값)")
  void c01() {
    CHECK.verify("c01", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","MEMO":"X","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c02 fromAcctNo = 11000000000001")
  void c02() {
    CHECK.verify("c02", this::call,
        """
        {"fromAcctNo":"11000000000001","toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1002","errMsg":"같은 계좌로 이체할 수 없습니다."}
        """);
  }

  @Test
  @DisplayName("c03 fromAcctNo = 11000000000002")
  void c03() {
    CHECK.verify("c03", this::call,
        """
        {"fromAcctNo":"11000000000002","toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1005","errMsg":"출금 계좌가 정상 상태가 아닙니다."}
        """);
  }

  @Test
  @DisplayName("c04 fromAcctNo = 11000000000004")
  void c04() {
    CHECK.verify("c04", this::call,
        """
        {"fromAcctNo":"11000000000004","toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1005","errMsg":"출금 계좌가 정상 상태가 아닙니다."}
        """);
  }

  @Test
  @DisplayName("c05 fromAcctNo 앞뒤 공백")
  void c05() {
    CHECK.verify("c05", this::call,
        """
        {"fromAcctNo":" 11000000000003 ","toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","MEMO":"X","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c06 fromAcctNo 빈 문자열")
  void c06() {
    CHECK.verify("c06", this::call,
        """
        {"fromAcctNo":"","toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1004","errMsg":"출금 계좌가 없습니다."}
        """);
  }

  @Test
  @DisplayName("c07 fromAcctNo 공백만")
  void c07() {
    CHECK.verify("c07", this::call,
        """
        {"fromAcctNo":"   ","toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1004","errMsg":"출금 계좌가 없습니다."}
        """);
  }

  @Test
  @DisplayName("c08 fromAcctNo 보내지 않음")
  void c08() {
    CHECK.verify("c08", this::call,
        """
        {"toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1004","errMsg":"출금 계좌가 없습니다."}
        """);
  }

  @Test
  @DisplayName("c09 fromAcctNo 없는 값")
  void c09() {
    CHECK.verify("c09", this::call,
        """
        {"fromAcctNo":"ZZ_NOT_FOUND","toAcctNo":"11000000000001","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1004","errMsg":"출금 계좌가 없습니다."}
        """);
  }

  @Test
  @DisplayName("c10 toAcctNo = 11000000000002")
  void c10() {
    CHECK.verify("c10", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000002","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1005","errMsg":"입금 계좌가 정상 상태가 아닙니다."}
        """);
  }

  @Test
  @DisplayName("c11 toAcctNo = 11000000000004")
  void c11() {
    CHECK.verify("c11", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000004","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1005","errMsg":"입금 계좌가 정상 상태가 아닙니다."}
        """);
  }

  @Test
  @DisplayName("c12 toAcctNo = 11000000000005")
  void c12() {
    CHECK.verify("c12", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000005","amount":"10000","memo":"X"}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000005","BALANCE":99000010000,"CUST_NO":"C000000002","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20210316","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000005","BALANCE":99000000000,"CUST_NO":"C000000002","OPEN_DT":"20210316","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","MEMO":"X","TO_ACCT_NO":"11000000000005","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c13 toAcctNo 앞뒤 공백")
  void c13() {
    CHECK.verify("c13", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":" 11000000000001 ","amount":"10000","memo":"X"}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","MEMO":"X","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c14 toAcctNo 빈 문자열")
  void c14() {
    CHECK.verify("c14", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1004","errMsg":"입금 계좌가 없습니다."}
        """);
  }

  @Test
  @DisplayName("c15 toAcctNo 공백만")
  void c15() {
    CHECK.verify("c15", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"   ","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1004","errMsg":"입금 계좌가 없습니다."}
        """);
  }

  @Test
  @DisplayName("c16 toAcctNo 보내지 않음")
  void c16() {
    CHECK.verify("c16", this::call,
        """
        {"fromAcctNo":"11000000000003","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1004","errMsg":"입금 계좌가 없습니다."}
        """);
  }

  @Test
  @DisplayName("c17 toAcctNo 없는 값")
  void c17() {
    CHECK.verify("c17", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"ZZ_NOT_FOUND","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1004","errMsg":"입금 계좌가 없습니다."}
        """);
  }

  @Test
  @DisplayName("c18 amount = 1")
  void c18() {
    CHECK.verify("c18", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"1","memo":"X"}
        """,
        """
        {
          "data": {"balance":1499999,"fee":0,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320001,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1499999,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":1,"FROM_ACCT_NO":"11000000000003","MEMO":"X","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 1원 (수수료 0원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c19 amount = 0")
  void c19() {
    CHECK.verify("c19", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"0","memo":"X"}
        """,
        """
        {"errCode":"E1001","errMsg":"이체 금액이 올바르지 않습니다."}
        """);
  }

  @Test
  @DisplayName("c20 amount = -1")
  void c20() {
    CHECK.verify("c20", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"-1","memo":"X"}
        """,
        """
        {"errCode":"E1001","errMsg":"이체 금액이 올바르지 않습니다."}
        """);
  }

  @Test
  @DisplayName("c21 amount 앞뒤 공백")
  void c21() {
    CHECK.verify("c21", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":" 10000 ","memo":"X"}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","MEMO":"X","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c22 amount 빈 문자열")
  void c22() {
    CHECK.verify("c22", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"","memo":"X"}
        """,
        """
        {"errCode":"E1001","errMsg":"이체 금액이 올바르지 않습니다."}
        """);
  }

  @Test
  @DisplayName("c23 amount 공백만")
  void c23() {
    CHECK.verify("c23", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"   ","memo":"X"}
        """,
        """
        {"errCode":"E1001","errMsg":"이체 금액이 올바르지 않습니다."}
        """);
  }

  @Test
  @DisplayName("c24 amount 보내지 않음")
  void c24() {
    CHECK.verify("c24", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","memo":"X"}
        """,
        """
        {"errCode":"E1001","errMsg":"이체 금액이 올바르지 않습니다."}
        """);
  }

  @Test
  @DisplayName("c25 amount 없는 값")
  void c25() {
    CHECK.verify("c25", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"ZZ_NOT_FOUND","memo":"X"}
        """,
        """
        {"errCode":"SYSTEM_ERROR"}
        """);
  }

  @Test
  @DisplayName("c26 memo 앞뒤 공백")
  void c26() {
    CHECK.verify("c26", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":" X "}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","MEMO":" X ","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c27 memo 빈 문자열")
  void c27() {
    CHECK.verify("c27", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":""}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c28 memo 공백만")
  void c28() {
    CHECK.verify("c28", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"   "}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","MEMO":"   ","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c29 memo 보내지 않음")
  void c29() {
    CHECK.verify("c29", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000"}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c30 memo 없는 값")
  void c30() {
    CHECK.verify("c30", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"ZZ_NOT_FOUND"}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":10000,"FROM_ACCT_NO":"11000000000003","MEMO":"ZZ_NOT_FOUND","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c31 같은 계좌로 이체")
  void c31() {
    CHECK.verify("c31", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000003","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1002","errMsg":"같은 계좌로 이체할 수 없습니다."}
        """);
  }

  @Test
  @DisplayName("c32 잔액 경계 — 수수료 포함 딱 맞음(320000 = 319500 + 500)")
  void c32() {
    CHECK.verify("c32", this::call,
        """
        {"fromAcctNo":"11000000000001","toAcctNo":"11000000000003","amount":"319500","memo":"X"}
        """,
        """
        {
          "data": {"balance":0,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":0,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1819500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":319500,"FROM_ACCT_NO":"11000000000001","MEMO":"X","TO_ACCT_NO":"11000000000003","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000001","출금 319500원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c33 잔액 경계 — 1원 모자람")
  void c33() {
    CHECK.verify("c33", this::call,
        """
        {"fromAcctNo":"11000000000001","toAcctNo":"11000000000003","amount":"319501","memo":"X"}
        """,
        """
        {"errCode":"E1003","errMsg":"잔액이 부족합니다."}
        """);
  }

  @Test
  @DisplayName("c34 수수료 구간 경계 9999원(면제)")
  void c34() {
    CHECK.verify("c34", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"9999","memo":"X"}
        """,
        """
        {
          "data": {"balance":1490001,"fee":0,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":329999,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1490001,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":9999,"FROM_ACCT_NO":"11000000000003","MEMO":"X","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 9999원 (수수료 0원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c35 수수료 구간 경계 1000000원")
  void c35() {
    CHECK.verify("c35", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"1000000","memo":"X"}
        """,
        """
        {
          "data": {"balance":499000,"fee":1000,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":1320000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":499000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {"AMOUNT":1000000,"FROM_ACCT_NO":"11000000000003","MEMO":"X","TO_ACCT_NO":"11000000000001","TRN_DTM":"<실행 시각>","TRN_SEQ":1}
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 1000000원 (수수료 1000원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c36 입금 계좌 해지(09)")
  void c36() {
    CHECK.verify("c36", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000006","amount":"10000","memo":"X"}
        """,
        """
        {"errCode":"E1005","errMsg":"입금 계좌가 정상 상태가 아닙니다."}
        """);
  }

  @Test
  @DisplayName("c37 메모 100자(컬럼 길이 딱 맞음)")
  void c37() {
    CHECK.verify("c37", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"}
        """,
        """
        {
          "data": {"balance":1489500,"fee":500,"trnSeq":1},
          "db": {
            "TB_ACCOUNT": {
              "added": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}
              ],
              "removed": [
                {"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},
                {"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1500000,"CUST_NO":"C000000001","OPEN_DT":"20200102","STATUS":"01"}
              ]
            },
            "TB_TRANSFER_HIST": {
              "added": [
                {
                  "AMOUNT": 10000,
                  "FROM_ACCT_NO": "11000000000003",
                  "MEMO": "mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm",
                  "TO_ACCT_NO": "11000000000001",
                  "TRN_DTM": "<실행 시각>",
                  "TRN_SEQ": 1
                }
              ]
            }
          },
          "errCode": "0000",
          "ext": [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
        }
        """);
  }

  @Test
  @DisplayName("c38 메모 101자 — 잔액을 바꾼 뒤 내역 저장이 실패한다: 원본은 전부 되돌린다")
  void c38() {
    CHECK.verify("c38", this::call,
        """
        {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"}
        """,
        """
        {"errCode":"SYSTEM_ERROR"}
        """);
  }
}
