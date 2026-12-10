package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 매핑 해석(D-096): 이름·값·날짜·오류 코드 대응, HTTP 요청 만들기, 가림. JUnit 과 리플레이가 같은 규칙을 쓴다. */
class ToBeMappingTest {

  private static ToBeMapping mapping(String text) throws Exception {
    return ToBeMapping.read(new StringReader(text));
  }

  @Test
  void 입력은_TO_BE_이름과_값으로_바꾸고_매핑에_없는_키는_그대로_넘긴다() throws Exception {
    ToBeMapping m =
        mapping(
            "in.custNo = customerNo\nin.chnl = -\nvalue.status.01 = ACTIVE\nin.status = state\n");
    Map<String, Object> in = new LinkedHashMap<>();
    in.put("custNo", "C1");
    in.put("chnl", "IB");
    in.put("status", "01");
    in.put("memo", "x");

    assertThat(m.input(in))
        .containsExactly(
            Map.entry("customerNo", "C1"), Map.entry("state", "ACTIVE"), Map.entry("memo", "x"));
  }

  @Test
  void GET_은_경로_변수와_쿼리로_POST_는_JSON_본문으로_공백은_퍼센트20() throws Exception {
    ToBeMapping get = mapping("tobe.http = GET /api/customers/{customerNo}/accounts\n");
    Map<String, Object> in = new LinkedHashMap<>();
    in.put("customerNo", " C1 ");
    in.put("status", "a b");
    ToBeMapping.Request r = get.request(in);
    assertThat(r.method()).isEqualTo("GET");
    assertThat(r.path()).isEqualTo("/api/customers/%20C1%20/accounts?status=a%20b");
    assertThat(r.body()).isNull();

    ToBeMapping post = mapping("tobe.http = POST /api/transfers\n");
    ToBeMapping.Request p = post.request(Map.of("amount", "10"));
    assertThat(p.path()).isEqualTo("/api/transfers");
    assertThat(p.body()).isEqualTo(Map.of("amount", "10"));
  }

  @Test
  void 응답은_AS_IS_이름_값_날짜로_되돌리고_HTTP_본문의_data_자리를_따른다() throws Exception {
    ToBeMapping m =
        mapping(
            "out.acctNo = accountNumber\nout.openDt = openedOn\nout.status = status\nout.data = accounts\n"
                + "value.status.01 = ACTIVE\ndate.openDt = yyyyMMdd\n");
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("accountNumber", "110");
    row.put("openedOn", "2020-01-02");
    row.put("status", "ACTIVE");

    assertThat(m.response(200, Map.of("accounts", List.of(row))))
        .isEqualTo(
            Map.of(
                "errCode",
                "0000",
                "data",
                List.of(Map.of("acctNo", "110", "openDt", "20200102", "status", "01"))));
    // 빈 메서드 결과에는 out.data 자리를 쓰지 않는다
    assertThat(m.returned(List.of(row)).get("data"))
        .isEqualTo(List.of(Map.of("acctNo", "110", "openDt", "20200102", "status", "01")));
  }

  @Test
  void 오류는_TO_BE_코드를_AS_IS_코드로_코드_없거나_시스템_오류면_메시지를_보지_않는다() throws Exception {
    ToBeMapping m =
        mapping(
            "err.E1001 = INVALID_AMOUNT, BAD_AMOUNT\nerr.SYSTEM_ERROR = INTERNAL_ERROR\nout.error = error.code\n");

    assertThat(m.response(422, Map.of("error", Map.of("code", "BAD_AMOUNT"), "message", "금액")))
        .isEqualTo(Map.of("errCode", "E1001", "errMsg", "금액"));
    assertThat(m.response(500, Map.of("error", Map.of("code", "INTERNAL_ERROR"), "message", "오류")))
        .isEqualTo(Map.of("errCode", "SYSTEM_ERROR"));
    assertThat(m.failed(null, "NumberFormatException"))
        .isEqualTo(Map.of("errCode", "SYSTEM_ERROR"));
    // 매핑에 없는 TO-BE 코드는 그대로 — 차이로 보인다
    assertThat(m.failed("NEW_CODE", null)).isEqualTo(Map.of("errCode", "NEW_CODE"));
  }

  @Test
  void 가림은_목록_원소마다와_중첩_경로를_빼고_외부_연동_매핑이_없으면_ext_도_뺀다() throws Exception {
    ToBeMapping m = mapping("ignore = errMsg, data[].lastDt, db.TB_LOG\n");
    Map<String, Object> v =
        Map.of(
            "errCode", "0000",
            "errMsg", "ok",
            "data", List.of(Map.of("a", BigDecimal.ONE, "lastDt", "x")),
            "db", Map.of("TB_LOG", Map.of(), "TB_A", Map.of()),
            "ext", List.of());

    assertThat(m.mask(v))
        .isEqualTo(
            Map.of(
                "errCode",
                "0000",
                "data",
                List.of(Map.of("a", BigDecimal.ONE)),
                "db",
                Map.of("TB_A", Map.of())));
    assertThat(mapping("ext.NoticeSender.send = a.b.Port#send\n").ignored()).doesNotContain("ext");
  }

  @Test
  void TODO_로_시작하는_값은_안_채운_것이다() throws Exception {
    ToBeMapping m = mapping("tobe.call = TODO.Service#method\ntobe.app = TODO.App\n");
    assertThat(m.callClass()).isEmpty();
    assertThat(m.get("tobe.app")).isEmpty();
  }
}
