package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 문자열 속 실행 시각 가림(D-032): 형식은 남기고, 창 안의 순간만, 숫자 경계를 지킨다. */
class TimeTextTest {

  private static final LocalDateTime AT = LocalDateTime.of(2026, 11, 27, 12, 0, 30, 123_000_000);
  private static final Instant NOW = AT.atZone(ZoneId.systemDefault()).toInstant();
  private static final Instant SINCE = NOW.minusSeconds(2);
  private static final Instant TO = NOW.plusSeconds(2);

  private static String mask(String s) {
    return TimeText.mask(s, SINCE, TO);
  }

  @Test
  void 숫자만_시각은_형식을_남겨_가린다() {
    assertThat(mask("20261127120030")).isEqualTo("<실행 시각 yyyyMMddHHmmss>");
    assertThat(mask("20261127120030123")).isEqualTo("<실행 시각 yyyyMMddHHmmssSSS>");
    assertThat(mask("20261127")).isEqualTo("<실행 시각 yyyyMMdd>");
    // 본문 속에서도: String.valueOf(Map)
    assertThat(mask("{acctNo=11000000000101, openDtm=20261127120030}"))
        .isEqualTo("{acctNo=11000000000101, openDtm=<실행 시각 yyyyMMddHHmmss>}");
  }

  @Test
  void 창_밖이나_더_긴_숫자의_일부는_그대로다() {
    assertThat(mask("20261127115900")).isEqualTo("20261127115900"); // 1분 전 = 시드 값
    assertThat(mask("20261126")).isEqualTo("20261126");
    assertThat(mask("120261127120030")).isEqualTo("120261127120030"); // 15자리 숫자
    assertThat(mask("11000000000101")).isEqualTo("11000000000101"); // 날짜가 아닌 14자리
    assertThat(mask("20261340120030")).isEqualTo("20261340120030"); // 없는 날짜
  }

  @Test
  void 구분자_ISO_Date_toString_도_가리고_형식이_다르면_표지가_다르다() {
    assertThat(mask("2026-11-27 12:00:30")).isEqualTo("<실행 시각 yyyy-MM-dd HH:mm:ss>");
    assertThat(mask("2026-11-27 12:00:30.123")).isEqualTo("<실행 시각 yyyy-MM-dd HH:mm:ss.f>");
    assertThat(mask("2026/11/27")).isEqualTo("<실행 시각 yyyy/MM/dd>");
    assertThat(mask(AT.toString())).isEqualTo("<실행 시각 ISO-8601>");
    assertThat(mask(NOW.toString())).isEqualTo("<실행 시각 ISO-8601>");
    // LocalDateTime.toString 은 0 인 초를 뺀다 — 분 정밀도로 내린 창에 든다
    assertThat(mask(AT.withSecond(0).withNano(0).toString())).isEqualTo("<실행 시각 ISO-8601>");
    String date =
        new SimpleDateFormat("EEE MMM dd HH:mm:ss zzz yyyy", Locale.US).format(Date.from(NOW));
    assertThat(mask(date)).isEqualTo("<실행 시각 Date.toString>");
    assertThat(mask(AT.format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))))
        .isNotEqualTo(mask(AT.toString()));
  }

  @Test
  void Canonical_은_창이_있을_때만_문자열을_가린다() {
    Map<String, Object> v = Map.of("openDtm", "20261127120030", "memo", "x");
    assertThat(Canonical.of(v))
        .isEqualTo(new java.util.TreeMap<>(Map.of("openDtm", "20261127120030", "memo", "x")));
    assertThat(Canonical.of(v, SINCE, TO))
        .isEqualTo(
            new java.util.TreeMap<>(Map.of("openDtm", "<실행 시각 yyyyMMddHHmmss>", "memo", "x")));
  }
}
