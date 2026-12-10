package io.github.drsmin.sysmri.core.vuln;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VulnVersionTest {

  @Test
  void 숫자_마디는_수로_한정자는_정식보다_앞() {
    assertThat(VulnVersion.compare("1.10", "1.9")).isPositive();
    assertThat(VulnVersion.compare("2.6.7", "2.6.7.1")).isNegative();
    assertThat(VulnVersion.compare("4.3.30.RELEASE", "4.3.30")).isZero();
    assertThat(VulnVersion.compare("2.0-beta9", "2.0")).isNegative();
    assertThat(VulnVersion.compare("2.15.0-rc1", "2.15.0")).isNegative();
    assertThat(VulnVersion.compare("2.15.0-rc1", "2.14.1")).isPositive();
    assertThat(VulnVersion.compare("1.0-alpha", "1.0-beta")).isNegative();
    assertThat(VulnVersion.compare("1.0-sp1", "1.0")).isPositive();
    assertThat(VulnVersion.compare("1.0-sp1", "1.0.1")).isNegative();
    assertThat(VulnVersion.compare("v3.5.0", "3.5.0")).isZero();
    assertThat(VulnVersion.compare("2.3.4.726", "2.3.0")).isPositive();
  }

  @Test
  void CVSS3_기본_점수와_등급() {
    assertThat(Cvss3.baseScore("CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H")).isEqualTo(9.8);
    assertThat(Cvss3.baseScore("CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:C/C:L/I:L/A:N")).isEqualTo(6.1);
    assertThat(Cvss3.baseScore("CVSS:3.0/AV:N/AC:H/PR:N/UI:N/S:U/C:H/I:N/A:N")).isEqualTo(5.9);
    assertThat(Cvss3.baseScore("AV:N/AC:L/Au:N/C:P/I:P/A:P")).isEqualTo(-1);
    assertThat(Cvss3.rating(9.8)).isEqualTo("CRITICAL");
    assertThat(Cvss3.rating(6.1)).isEqualTo("MEDIUM");
  }
}
