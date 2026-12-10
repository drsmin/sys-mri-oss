package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InputCasesTest {

  @Test
  void 기준에서_키_하나씩만_바꾸고_같은_입력은_한_번만_둔다() {
    List<CharacterizationCase> cases =
        InputCases.derive(
            List.of(new InputKey("custNo", "CUST_NO", false), new InputKey("memo", null, false)),
            Map.of("CUST_NO", List.of("C1", "C2")));
    assertThat(cases.get(0).input()).isEqualTo(Map.of("custNo", "C1", "memo", "X"));
    assertThat(cases)
        .extracting(CharacterizationCase::label)
        .contains("custNo = C2", "custNo 앞뒤 공백", "custNo 보내지 않음", "memo 없는 값");
    assertThat(
            cases.stream()
                .filter(c -> c.label().equals("custNo 보내지 않음"))
                .findFirst()
                .orElseThrow()
                .input())
        .isEqualTo(Map.of("memo", "X"));
    assertThat(cases).extracting(CharacterizationCase::input).doesNotHaveDuplicates();
    assertThat(cases).extracting(CharacterizationCase::id).startsWith("c01", "c02");
  }
}
