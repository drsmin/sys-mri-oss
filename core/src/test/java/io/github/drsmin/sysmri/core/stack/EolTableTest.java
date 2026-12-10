package io.github.drsmin.sysmri.core.stack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EolTableTest {

  @ParameterizedTest
  @CsvSource({
    "*, -, true",
    "*, 1.2, true",
    "1.6, 1.6, true",
    "1.6, 1.6.0_45, true",
    "1.6, 1.60, false",
    "4.3, 4.3.30.RELEASE, true",
    "1., 1.8.3, true",
    "1., 10.1, false",
    "<5.3, 4.3.30.RELEASE, true",
    "<5.3, 5.3.1, false",
    "<1.10, 1.9.9, true",
    "<2.6.7.1, 2.6.7, true",
    "<2.6.7.1, 2.6.7.1, false",
    "1.6, -, false"
  })
  void 버전_칸은_전부_미만_앞부분_일치를_가른다(String spec, String version, boolean expected) {
    assertThat(EolTable.matches(spec, version)).isEqualTo(expected);
  }

  @Test
  void 이름과_버전에_맞는_줄을_모두_돌려준다() {
    EolTable t =
        EolTable.parse(
            "# as-of = 2026-11-27\n"
                + "jQuery\t<1.9\tvulnerable\t2012\tXSS\n"
                + "jQuery\t1.\tEOL\t2016\t1.x 종료\n"
                + "Java\t1.6\tEOL\t2013-02\t\n");
    assertThat(t.asOf()).containsExactly("2026-11-27");
    assertThat(t.lookup("jquery", "1.8.3"))
        .extracting(EolStatus::status)
        .containsExactly("VULNERABLE", "EOL");
    assertThat(t.lookup("jQuery", "3.7.1")).isEmpty();
    assertThat(t.lookup("Java", "-")).isEmpty();
  }

  @Test
  void 칸이_모자라면_줄_번호와_함께_거절한다() {
    assertThatThrownBy(() -> EolTable.parse("Java\t1.6\n"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(":1");
  }
}
