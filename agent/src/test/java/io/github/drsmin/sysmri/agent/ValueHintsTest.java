package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** LIKE·범위 비교를 매퍼 원문에서 찾고 부분 일치·경계 값 케이스를 더한다(D-098). */
class ValueHintsTest {

  @Test
  void findsLikeAndRangeComparisonsInMyBatisAndIbatisMappers() {
    ValueHints h =
        ValueHints.of(
            List.of(
                """
                SELECT * FROM TC_ROLE
                <where>
                  <if test="roleNm != null">AND ROLE_NM LIKE CONCAT('%', #{roleNm}, '%')</if>
                  <if test="useYn != null">AND USE_YN = #{useYn}</if>
                  AND REG_DT BETWEEN #{fromDt} AND #{toDt}
                  AND AMT &gt;= #{vo.minAmt}
                </where>
                """,
                "SELECT * FROM TB_CUST WHERE CUST_NM LIKE '%' || #custNm# || '%' AND CUST_NO = #custNo#",
                "<![CDATA[ SELECT * FROM T WHERE SEQ < #{lastSeq} AND NM = #{nm} ]]>"));

    assertThat(h.like()).containsExactlyInAnyOrder("roleNm", "custNm");
    assertThat(h.range())
        .containsExactlyInAnyOrder("fromDt", "toDt", "vo.minAmt", "minAmt", "lastSeq");
    assertThat(h.isLike("ROLENM")).isTrue();
    assertThat(h.isRange("useYn")).isFalse();
  }

  @Test
  void partialAndBoundaryValues() {
    assertThat(ValueHints.likeValues("roleNm", "관리자권한"))
        .containsExactly(
            Map.entry("roleNm 앞부분(부분 일치)", "관리"),
            Map.entry("roleNm 가운데 일부(부분 일치)", "리자권"),
            Map.entry("roleNm 와일드카드 %", "%"));
    assertThat(ValueHints.rangeValues("fromDt", List.of("20261103", "20261020", "20261101")))
        .containsValues("20261020", "20261019", "20261103", "20261104");
    assertThat(ValueHints.rangeValues("amt", List.of("100", "5")))
        .containsValues("5", "4", "100", "101");
    assertThat(ValueHints.rangeValues("nm", List.of("ABC"))).isEmpty();
  }

  @Test
  void transactionCasesGetPartialMatchAndBoundaryInputs() {
    List<InputKey> keys =
        List.of(new InputKey("custNm", "CUST_NM", false), new InputKey("baseDt", "OPEN_DT", false));
    Map<String, List<String>> seed =
        Map.of("CUST_NM", List.of("홍길동", "김철수"), "OPEN_DT", List.of("20260101", "20261231"));
    ValueHints hints =
        ValueHints.of(List.of("WHERE CUST_NM LIKE #custNm# || '%' AND OPEN_DT <= #baseDt#"));

    List<CharacterizationCase> plain = InputCases.derive(keys, seed, List.of());
    List<CharacterizationCase> probed = InputCases.derive(keys, seed, List.of(), hints);

    assertThat(probed).hasSizeGreaterThan(plain.size());
    assertThat(probed).extracting(c -> c.input().get("custNm")).contains("홍", "길", "%");
    assertThat(probed)
        .extracting(c -> c.input().get("baseDt"))
        .contains("20251231", "20260101", "20261231", "20270101");
    assertThat(probed).extracting(CharacterizationCase::label).contains("custNm 앞부분(부분 일치)");
  }
}
