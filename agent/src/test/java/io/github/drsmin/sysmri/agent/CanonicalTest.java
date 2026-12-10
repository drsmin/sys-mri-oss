package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CanonicalTest {

  /** 원본 쪽 JavaBean(VO) 흉내. */
  public static final class Vo {
    public String getAcctNo() {
      return "1";
    }

    public long getBalance() {
      return 1500000L;
    }

    public String getAcctNm() {
      return null;
    }
  }

  record Row(String acctNo, BigDecimal balance, String acctNm) {}

  @Test
  void JavaBean_과_record_가_같은_값이면_같은_모양이_된다() {
    Object legacy = Canonical.of(Map.of("errCode", "0000", "data", List.of(new Vo())));
    Object modern =
        Canonical.of(
            Map.of(
                "errCode",
                "0000",
                "data",
                List.of(new Row("1", new BigDecimal("1500000.00"), null))));
    assertThat(modern).isEqualTo(legacy);
    assertThat(AgentJson.write(legacy))
        .isEqualTo("{\"data\":[{\"acctNo\":\"1\",\"balance\":1500000}],\"errCode\":\"0000\"}");
  }

  @Test
  void 값이_다르면_다르다() {
    assertThat(Canonical.of(new Row("1", BigDecimal.ONE, "a")))
        .isNotEqualTo(Canonical.of(new Row("1", BigDecimal.ONE, "b")));
  }

  @Test
  void 실행_중에_찍힌_시각만_실행_시각_표지가_되고_타입은_묻지_않는다() {
    java.time.Instant now = java.time.Instant.now();
    java.time.Instant since = now.minusSeconds(2);
    java.time.Instant to = now.plusSeconds(2);
    Object legacy =
        Canonical.of(
            Map.of(
                "at",
                java.sql.Timestamp.from(now),
                "seed",
                java.sql.Timestamp.valueOf("2026-11-01 09:00:00")),
            since,
            to);
    Object target =
        Canonical.of(
            Map.of(
                "at",
                java.time.LocalDateTime.ofInstant(now, java.time.ZoneId.systemDefault()),
                "seed",
                java.sql.Timestamp.valueOf("2026-11-01 09:00:00")),
            since,
            to);
    assertThat(legacy).isEqualTo(target);
    assertThat(((Map<?, ?>) legacy).get("at")).isEqualTo(DbState.NOW);
    assertThat(((Map<?, ?>) legacy).get("seed")).isEqualTo("2026-11-01 09:00:00.0");
    // 창 없이 부르면 그대로 문자열
    assertThat(((Map<?, ?>) Canonical.of(Map.of("at", java.sql.Timestamp.from(now)))).get("at"))
        .isNotEqualTo(DbState.NOW);
  }
}
