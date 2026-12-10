package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTextTest {

  @Test
  void 에이전트가_쓴_JSON_을_같은_값으로_다시_읽는다() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("call", "RealNameVerifier.verify");
    m.put("args", Arrays.asList("C0\"01\n", null, new BigDecimal("10.50"), true));
    m.put("빈", List.of());
    m.put("중첩", Map.of("k", "값"));
    Object back = JsonText.parse(AgentJson.write(m));
    assertThat(back).isEqualTo(m);
    assertThat(((Map<?, ?>) back).keySet().stream().map(String::valueOf).toList())
        .containsExactly("call", "args", "빈", "중첩");
  }

  @Test
  void 깨진_JSON_은_위치와_함께_거절한다() {
    assertThatThrownBy(() -> JsonText.parse("{\"a\": 1,}")).hasMessageContaining("번째 글자");
    assertThatThrownBy(() -> JsonText.parse("[1] 2")).hasMessageContaining("남았다");
  }

  @Test
  void 어댑터_케이스_인자는_매개변수_타입으로_바뀌고_결과는_오류끼리_같다() {
    assertThat(AdapterCases.arg(new BigDecimal("7"), int.class)).isEqualTo(7);
    assertThat(AdapterCases.arg(null, long.class)).isEqualTo(0L);
    assertThat(AdapterCases.arg(new BigDecimal("1.0"), String.class)).isEqualTo("1.0");
    assertThat(AdapterCases.arg(null, String.class)).isNull();
    assertThatThrownBy(() -> AdapterCases.arg(BigDecimal.ONE, List.class))
        .hasMessageContaining("단순 타입");
    AdapterCases.Outcome a = new AdapterCases.Outcome(null, "NullPointerException: x");
    AdapterCases.Outcome b = new AdapterCases.Outcome(null, "IllegalArgumentException: y");
    assertThat(a.same(b)).isTrue();
    assertThat(a.same(new AdapterCases.Outcome("02", null))).isFalse();
    assertThat(new AdapterCases.Outcome("02", null).same(new AdapterCases.Outcome("02", null)))
        .isTrue();
  }
}
