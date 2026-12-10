package io.github.drsmin.sysmri.core.vuln;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class VulnExceptionsTest {

  private static final LocalDate TODAY = LocalDate.parse("2026-11-28");

  private static final Advisory JACKSON =
      new Advisory(
          "Maven",
          "com.fasterxml.jackson.core:jackson-databind",
          "GHSA-qxxx",
          List.of("CVE-2017-7525"),
          "CRITICAL",
          List.of(),
          List.of("2.6.7"),
          "deser");

  private static VulnMatch hit(String coord, String version) {
    return new VulnMatch(JACKSON, coord, version, "", !coord.startsWith("Maven::"));
  }

  private static final String LIST =
      """
      # format = sysmri-vuln-exceptions/1
      # 공지	대상	만료일	승인자	사유
      CVE-2017-7525	Maven:com.fasterxml.jackson.core:jackson-databind@2.6.7	2026-12-15	보안팀 김OO	기본 타이핑 꺼 둠(설정 확인), 차기 현대화 때 교체
      GHSA-qxxx	*	2026-10-31	보안팀 이OO	지난 분기 일괄 예외
      CVE-1999-0001	npm:jquery	2027-01-01	보안팀	오타 예시
      """;

  @Test
  void CVE_별칭과_좌표_버전으로_맞추고_유효한_것을_먼저_고른다() {
    VulnExceptions ex = VulnExceptions.parse(LIST, "bank.tsv", TODAY);
    VulnExceptions.Applied a =
        ex.find(hit("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.7")).orElseThrow();
    assertThat(a.active()).isTrue();
    assertThat(a.daysLeft()).isEqualTo(17);
    assertThat(a.expiresSoon()).isTrue();
    assertThat(a.entry().approver()).isEqualTo("보안팀 김OO");
    assertThat(a.entry().location()).isEqualTo("bank.tsv:3");
    // group 모르는 추정 좌표도 artifactId 로 같다고 본다
    assertThat(ex.find(hit("Maven::jackson-databind", "2.6.7")).orElseThrow().active()).isTrue();
    // 다른 버전이면 좁은 줄은 안 맞고 넓은 줄(만료)만 맞는다 → 만료로 다시 보인다
    VulnExceptions.Applied other =
        ex.find(hit("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.6")).orElseThrow();
    assertThat(other.state()).isEqualTo(VulnExceptions.State.EXPIRED);
    assertThat(other.daysLeft()).isNegative();
  }

  @Test
  void 만료일_당일까지는_유효하다() {
    VulnExceptions ex = VulnExceptions.parse(LIST, "bank.tsv", LocalDate.parse("2026-12-15"));
    assertThat(
            ex.find(hit("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.7"))
                .orElseThrow()
                .active())
        .isTrue();
    VulnExceptions next = VulnExceptions.parse(LIST, "bank.tsv", LocalDate.parse("2026-12-16"));
    assertThat(
            next.find(hit("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.7"))
                .orElseThrow()
                .active())
        .isFalse();
  }

  @Test
  void 다섯_칸이_다_있어야_하고_날짜_형식이_맞아야_한다() {
    assertThatThrownBy(() -> VulnExceptions.parse("CVE-1\t*\t2026-12-01\t\t사유\n", "b.tsv", TODAY))
        .hasMessageContaining("b.tsv:1")
        .hasMessageContaining("다섯 칸");
    assertThatThrownBy(() -> VulnExceptions.parse("CVE-1\t*\t12/01\t나\t사유\n", "b.tsv", TODAY))
        .hasMessageContaining("yyyy-MM-dd");
    assertThatThrownBy(
            () -> VulnExceptions.parse("CVE-1\tjackson\t2026-12-01\t나\t사유\n", "b.tsv", TODAY))
        .hasMessageContaining("대상");
    assertThatThrownBy(() -> VulnExceptions.parse("# format = x/1\n", "b.tsv", TODAY))
        .hasMessageContaining("모르는 형식");
  }

  private static final String SCOPED =
      """
      # format = sysmri-vuln-exceptions/1
      CVE-2017-7525	Maven:com.fasterxml.jackson.core:jackson-databind[bank-batch, ops/tools/]	2027-03-31	보안팀	내부 배치만 — 외부 입력 없음
      CVE-2017-7525	*	2026-12-10	보안팀	전체 단기 예외
      """;

  @Test
  void 모듈_범위가_있으면_그_모듈_근거만_가리고_더_좁은_것으로_먼저_고른다() {
    VulnExceptions ex = VulnExceptions.parse(SCOPED, "bank.tsv", TODAY);
    VulnExceptions.Entry scoped = ex.entries().get(0);
    assertThat(scoped.modules()).containsExactly("bank-batch", "ops/tools");
    assertThat(scoped.coordTarget()).isEqualTo("Maven:com.fasterxml.jackson.core:jackson-databind");
    VulnMatch m = hit("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.6");
    assertThat(ex.find(m, "bank-batch/pom.xml:12").orElseThrow().entry()).isEqualTo(scoped);
    assertThat(ex.find(m, "ops/tools/lib/x.jar").orElseThrow().entry()).isEqualTo(scoped);
    // 경로 앞부분이 같아도 폴더가 다르면 아니다
    assertThat(ex.find(m, "bank-batch2/pom.xml:3").orElseThrow().entry().target()).isEqualTo("*");
    assertThat(ex.find(m, "bank-channel/pom.xml:9").orElseThrow().entry().target()).isEqualTo("*");
    // 위치를 모르면 범위 있는 줄은 맞지 않는다
    assertThat(ex.find(m).orElseThrow().entry().target()).isEqualTo("*");
  }

  @Test
  void 모듈_이름의_별표는_폴더_한_칸_두_별표는_여러_칸이다() {
    assertThat(VulnExceptions.inModule("bank-batch/pom.xml", "bank-*")).isTrue();
    assertThat(VulnExceptions.inModule("bank-batch/lib/a.jar", "bank-*")).isTrue();
    assertThat(VulnExceptions.inModule("ops/bank-batch/pom.xml", "bank-*")).isFalse();
    assertThat(VulnExceptions.inModule("apps/pay/web/pom.xml", "apps/*/web")).isTrue();
    assertThat(VulnExceptions.inModule("apps/pay/api/pom.xml", "apps/*/web")).isFalse();
    assertThat(VulnExceptions.inModule("apps/a/b/web/pom.xml", "apps/**/web")).isTrue();
    assertThat(VulnExceptions.inModule("apps.x/pom.xml", "apps.*")).isTrue();
    assertThat(VulnExceptions.inModule("appsAx/pom.xml", "apps.*")).isFalse();
    VulnExceptions ex =
        VulnExceptions.parse(
            "CVE-2017-7525\t*[bank-*]\t2027-01-01\t보안팀\t은행 모듈 전부\n", "w.tsv", TODAY);
    VulnMatch m = hit("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.6");
    assertThat(ex.find(m, "bank-core/pom.xml:1")).isPresent();
    assertThat(ex.find(m, "ops/pom.xml:1")).isEmpty();
  }

  @Test
  void 루트_모듈과_옛_형식_파일은_그대로_읽는다() {
    VulnExceptions ex =
        VulnExceptions.parse("CVE-2017-7525\t*[.]\t2027-01-01\t보안팀\t루트만\n", "root.tsv", TODAY);
    VulnMatch m = hit("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.6");
    assertThat(ex.find(m, "pom.xml:1")).isPresent();
    assertThat(ex.find(m, "bank-core/pom.xml:1")).isEmpty();
    assertThat(VulnExceptions.parse(LIST, "old.tsv", TODAY).entries())
        .allSatisfy(e -> assertThat(e.modules()).isEmpty());
  }

  @Test
  void 잘못된_모듈_범위는_파일_줄로_거절한다() {
    for (String bad :
        List.of("npm:jquery[]", "npm:jquery[a,,b]", "npm:jquery[a] x", "[a]", "npm:jquery[a b]")) {
      assertThatThrownBy(
              () ->
                  VulnExceptions.parse(
                      "CVE-1\t" + bad + "\t2027-01-01\t보안팀\t사유\n", "bad.tsv", TODAY))
          .as(bad)
          .hasMessageStartingWith("bad.tsv:1");
    }
  }

  @Test
  void 만료_임박_날수를_바꿀_수_있다() {
    VulnExceptions ex = VulnExceptions.parse(LIST, "bank.tsv", TODAY);
    VulnMatch m = hit("Maven:com.fasterxml.jackson.core:jackson-databind", "2.6.7");
    assertThat(ex.find(m).orElseThrow().expiresSoon()).isTrue();
    assertThat(ex.withSoonDays(7).find(m).orElseThrow().expiresSoon()).isFalse();
    assertThat(ex.withSoonDays(7).soonDays()).isEqualTo(7);
    assertThatThrownBy(() -> ex.withSoonDays(-1)).isInstanceOf(IllegalArgumentException.class);
  }
}
