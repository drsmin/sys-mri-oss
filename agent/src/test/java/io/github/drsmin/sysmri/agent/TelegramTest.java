package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TelegramTest {

  private static final Telegram ACC =
      new Telegram(
          "ACC0102",
          List.of(
              new Telegram.Field("custNo", 10, false),
              new Telegram.Field("acctNm", 6, false),
              new Telegram.Field("initAmt", 8, true)));

  private static Map<String, String> in(String... kv) {
    Map<String, String> m = new HashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      m.put(kv[i], kv[i + 1]);
    }
    return m;
  }

  @Test
  void 수신부는_레이아웃_필드를_늘_모두_받고_앞뒤_공백을_뗀다() {
    assertThat(ACC.wire(in("custNo", " C1 ", "extra", "x")))
        .containsExactly(
            Map.entry("custNo", "C1"), Map.entry("acctNm", ""), Map.entry("initAmt", ""));
  }

  @Test
  void 숫자_필드는_0_으로_채우고_문자_필드는_바이트_길이에서_자른다() {
    Map<String, String> w =
        ACC.wire(in("custNo", "C0000000012", "acctNm", "가나다라", "initAmt", "42"));
    assertThat(w.get("custNo")).isEqualTo("C000000001");
    assertThat(w.get("acctNm")).isEqualTo("가나다"); // EUC-KR 2바이트 × 3
    assertThat(w.get("initAmt")).isEqualTo("00000042");
  }

  @Test
  void 한글_반쪽에서_잘려도_뒤_필드_자리는_밀리지_않는다() {
    Map<String, String> w = ACC.wire(in("acctNm", "a가나다", "initAmt", "7"));
    assertThat(w.get("acctNm")).startsWith("a가나");
    assertThat(w.get("initAmt")).isEqualTo("00000007");
  }

  @Test
  void 같은_전문이_되는_케이스는_한_번만_남기고_번호를_다시_매긴다() {
    List<CharacterizationCase> shaped =
        ACC.shape(
            List.of(
                new CharacterizationCase("c01", "기준", in("custNo", "C1")),
                new CharacterizationCase("c02", "앞뒤 공백", in("custNo", " C1 ")),
                new CharacterizationCase("c03", "다른 값", in("custNo", "C2"))));
    assertThat(shaped).extracting(CharacterizationCase::id).containsExactly("c01", "c02");
    assertThat(shaped).extracting(CharacterizationCase::label).containsExactly("기준", "다른 값");
  }

  @Test
  void 채널이_끝까지_읽는_마지막_필드는_넘는_바이트까지_값이고_넘침을_따로_알리지_않는다() {
    Telegram rsp =
        new Telegram(
            "R",
            List.of(new Telegram.Field("acctNo", 4, false), new Telegram.Field("dtm", 4, false)));
    assertThat(rsp.read("A00120261127")).containsEntry("dtm", "2026");
    assertThat(rsp.overflow("A00120261127")).contains("넘는 바이트는 채널이 읽지 않는다");
    Telegram open = rsp.readingRest("dtm");
    assertThat(open.read("A00120261127"))
        .containsEntry("acctNo", "A001")
        .containsEntry("dtm", "20261127");
    assertThat(open.overflow("A00120261127")).isNull();
  }
}
