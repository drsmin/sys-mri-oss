package io.github.drsmin.sysmri.core.vuln;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** D-078: 예외 목록 파일을 웹에서 고칠 때 — 원본 보존·같은 검증·충돌·이력. */
class VulnExceptionStoreTest {

  private static final LocalDate TODAY = LocalDate.parse("2026-11-28");
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-28T05:00:00Z"), ZoneId.of("Asia/Seoul"));

  private static final String TEXT =
      "# format = sysmri-vuln-exceptions/1\r\n"
          + "# 은행 예외 목록 — 주석은 그대로 남아야 한다\r\n"
          + "CVE-2015-9251\tnpm:jquery@1.8.3\t2027-03-31\t보안팀\t검토서 A\r\n"
          + "\r\n"
          + "# 아래는 만료됨\r\n"
          + "CVE-2020-11022\tnpm:jquery\t2026-10-31\t보안팀\t분기 재검토";

  private static VulnExceptionEdit.Fields fields(String id, String target, String expires) {
    return new VulnExceptionEdit.Fields(id, target, expires, "정보보호팀 가상", "검토서 B");
  }

  private static VulnExceptionStore store(Path f, boolean writable) throws IOException {
    return new VulnExceptionStore(List.of(f), TODAY, writable, CLOCK);
  }

  private static String version(VulnExceptionStore s) {
    return s.files().get(0).version();
  }

  @Test
  void 더하기는_끝에_붙이고_나머지_바이트는_그대로다() {
    String next =
        VulnExceptionEdit.add(
            TEXT,
            fields(
                "CVE-2017-7525",
                "Maven:com.fasterxml.jackson.core:jackson-databind",
                "2027-01-31"));
    assertThat(next)
        .startsWith(TEXT + "\r\n")
        .endsWith(
            "CVE-2017-7525\tMaven:com.fasterxml.jackson.core:jackson-databind\t2027-01-31\t정보보호팀 가상\t검토서 B\r\n");
  }

  @Test
  void 바꾸기와_지우기는_그_줄만_건드린다() {
    String ext =
        VulnExceptionEdit.replace(TEXT, 6, fields("CVE-2020-11022", "npm:jquery", "2027-02-28"));
    assertThat(ext)
        .isEqualTo(TEXT.replace("2026-10-31\t보안팀\t분기 재검토", "2027-02-28\t정보보호팀 가상\t검토서 B"));
    String del = VulnExceptionEdit.delete(TEXT, 3);
    assertThat(del)
        .isEqualTo(TEXT.replace("CVE-2015-9251\tnpm:jquery@1.8.3\t2027-03-31\t보안팀\t검토서 A\r\n", ""));
    assertThatThrownBy(() -> VulnExceptionEdit.delete(TEXT, 2)).hasMessageContaining("예외 줄이 아니다");
    assertThatThrownBy(() -> VulnExceptionEdit.delete(TEXT, 9)).hasMessageContaining("9번째 줄이 없다");
  }

  @Test
  void 칸_검사는_필수_모양_지난_만료일을_거절한다() {
    assertThatThrownBy(
            () ->
                VulnExceptionEdit.check(
                    new VulnExceptionEdit.Fields("CVE-1-1", "*", "2027-01-01", " ", "x"), TODAY))
        .hasMessageContaining("승인자은(는) 꼭 적는다");
    assertThatThrownBy(
            () ->
                VulnExceptionEdit.check(
                    new VulnExceptionEdit.Fields("CVE-1-1", "*", "2027-01-01", "a", "b\tc"), TODAY))
        .hasMessageContaining("탭");
    assertThatThrownBy(
            () -> VulnExceptionEdit.check(fields("CVE-1-1", "jquery", "2027-01-01"), TODAY))
        .hasMessageContaining("대상은 *");
    assertThatThrownBy(() -> VulnExceptionEdit.check(fields("CVE-1-1", "*", "2027/01/01"), TODAY))
        .hasMessageContaining("yyyy-MM-dd");
    assertThatThrownBy(() -> VulnExceptionEdit.check(fields("CVE-1-1", "*", "2026-11-27"), TODAY))
        .hasMessageContaining("이미 만료된");
    VulnExceptionEdit.check(fields("CVE-1-1", "*", "2026-11-28"), TODAY);
  }

  @Test
  void 쓰기는_기본으로_꺼져_있다(@TempDir Path dir) throws IOException {
    Path f = dir.resolve("bank.tsv");
    Files.writeString(f, TEXT, StandardCharsets.UTF_8);
    VulnExceptionStore s = store(f, false);
    assertThatThrownBy(
            () ->
                s.apply(
                    new VulnExceptionStore.Change(
                        VulnExceptionStore.Action.DELETE, f.toString(), 3, version(s), null, "홍길동"),
                    "127.0.0.1"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("--vuln-exceptions-writable");
    assertThat(Files.readString(f, StandardCharsets.UTF_8)).isEqualTo(TEXT);
  }

  @Test
  void 연장하면_파일에_쓰고_다시_읽고_이력을_남긴다(@TempDir Path dir) throws IOException {
    Path f = dir.resolve("bank.tsv");
    Files.writeString(f, TEXT, StandardCharsets.UTF_8);
    VulnExceptionStore s = store(f, true);
    assertThat(s.exceptions().entries().get(1).expires()).isEqualTo(LocalDate.parse("2026-10-31"));
    VulnExceptionStore.Result r =
        s.apply(
            new VulnExceptionStore.Change(
                VulnExceptionStore.Action.EXTEND,
                f.toString(),
                6,
                version(s),
                fields("CVE-2020-11022", "npm:jquery", "2027-02-28"),
                "홍길동"),
            "127.0.0.1");
    assertThat(r.location()).isEqualTo(f + ":6");
    assertThat(r.exceptions().entries().get(1).expires()).isEqualTo(LocalDate.parse("2027-02-28"));
    assertThat(Files.readString(f, StandardCharsets.UTF_8))
        .contains("# 은행 예외 목록 — 주석은 그대로 남아야 한다\r\n")
        .endsWith("CVE-2020-11022\tnpm:jquery\t2027-02-28\t정보보호팀 가상\t검토서 B");
    List<VulnExceptionStore.HistoryEntry> h = s.history(10);
    assertThat(h).hasSize(1);
    assertThat(h.get(0).at()).isEqualTo("2026-11-28T14:00+09:00");
    assertThat(h.get(0).by()).isEqualTo("홍길동");
    assertThat(h.get(0).action()).isEqualTo("extend");
    assertThat(h.get(0).before()).isEqualTo("CVE-2020-11022\tnpm:jquery\t2026-10-31\t보안팀\t분기 재검토");
    assertThat(Files.readString(VulnExceptionStore.historyOf(f), StandardCharsets.UTF_8))
        .startsWith("# format = sysmri-vuln-exceptions-history/1\n");
    // 연장은 공지·대상을 못 바꾼다
    assertThatThrownBy(
            () ->
                s.apply(
                    new VulnExceptionStore.Change(
                        VulnExceptionStore.Action.EXTEND,
                        f.toString(),
                        6,
                        r.version(),
                        fields("CVE-2020-11022", "*", "2027-02-28"),
                        "홍길동"),
                    "127.0.0.1"))
        .hasMessageContaining(":6 연장은");
  }

  @Test
  void 그사이_파일이_바뀌면_충돌로_거절한다(@TempDir Path dir) throws IOException {
    Path f = dir.resolve("bank.tsv");
    Files.writeString(f, TEXT, StandardCharsets.UTF_8);
    VulnExceptionStore s = store(f, true);
    String seen = version(s);
    Files.writeString(
        f, TEXT + "\r\nCVE-2021-44228\t*\t2027-06-30\t보안팀\t손으로 더함", StandardCharsets.UTF_8);
    assertThatThrownBy(
            () ->
                s.apply(
                    new VulnExceptionStore.Change(
                        VulnExceptionStore.Action.DELETE, f.toString(), 3, seen, null, "홍길동"),
                    "127.0.0.1"))
        .isInstanceOf(VulnExceptionStore.Conflict.class)
        .hasMessageContaining("그사이 바뀌었다");
    // 손으로 고친 것은 다음 refresh 에 들어온다
    assertThat(s.exceptions().entries()).hasSize(3);
    assertThat(s.files().get(0).version()).isNotEqualTo(seen);
  }

  @Test
  void 손으로_틀리게_고치면_파일_줄_오류를_보이고_앞의_목록을_쓴다(@TempDir Path dir) throws IOException {
    Path f = dir.resolve("bank.tsv");
    Files.writeString(f, TEXT, StandardCharsets.UTF_8);
    VulnExceptionStore s = store(f, true);
    Files.writeString(f, TEXT + "\nCVE-1\t*\t내일\t보안팀\t틀림", StandardCharsets.UTF_8);
    assertThat(s.refresh()).isFalse();
    assertThat(s.files().get(0).error()).isEqualTo(f + ":7 만료일은 yyyy-MM-dd: 내일");
    assertThat(s.exceptions().entries()).hasSize(2);
    assertThatThrownBy(
            () ->
                s.apply(
                    new VulnExceptionStore.Change(
                        VulnExceptionStore.Action.ADD,
                        f.toString(),
                        0,
                        version(s),
                        fields("CVE-2021-44228", "*", "2027-06-30"),
                        "홍길동"),
                    "127.0.0.1"))
        .hasMessageContaining("먼저 고친다");
  }

  @Test
  void 같은_공지_대상의_유효한_예외는_다시_더하지_않고_변경자는_필수다(@TempDir Path dir) throws IOException {
    Path f = dir.resolve("bank.tsv");
    Files.writeString(f, TEXT, StandardCharsets.UTF_8);
    VulnExceptionStore s = store(f, true);
    assertThatThrownBy(
            () ->
                s.apply(
                    new VulnExceptionStore.Change(
                        VulnExceptionStore.Action.ADD,
                        f.toString(),
                        0,
                        version(s),
                        fields("cve-2015-9251", "npm:jquery@1.8.3", "2027-06-30"),
                        "홍길동"),
                    "127.0.0.1"))
        .hasMessageContaining(f + ":3 에 같은 공지·대상의 유효한 예외가 이미 있다");
    assertThatThrownBy(
            () ->
                s.apply(
                    new VulnExceptionStore.Change(
                        VulnExceptionStore.Action.DELETE, f.toString(), 3, version(s), null, " "),
                    "127.0.0.1"))
        .hasMessageContaining("변경자");
    // 만료된 줄과 같은 공지·대상은 새로 더할 수 있다(연장 대신 새 승인)
    VulnExceptionStore.Result r =
        s.apply(
            new VulnExceptionStore.Change(
                VulnExceptionStore.Action.ADD,
                f.toString(),
                0,
                version(s),
                fields("CVE-2020-11022", "npm:jquery", "2027-06-30"),
                "홍길동"),
            "127.0.0.1");
    assertThat(r.location()).isEqualTo(f + ":7");
  }

  @Test
  void 모듈_범위를_붙인_줄을_더하고_전역_줄과_따로_본다(@TempDir Path dir) throws IOException {
    Path f = dir.resolve("bank.tsv");
    Files.writeString(f, TEXT, StandardCharsets.UTF_8);
    VulnExceptionStore s = store(f, true).soonDays(7);
    VulnExceptionStore.Result r =
        s.apply(
            new VulnExceptionStore.Change(
                VulnExceptionStore.Action.ADD,
                f.toString(),
                0,
                version(s),
                fields("CVE-2015-9251", "npm:jquery@1.8.3[bank-batch]", "2026-12-01"),
                "홍길동"),
            "127.0.0.1");
    VulnExceptions.Entry added = r.exceptions().entries().get(2);
    assertThat(added.modules()).containsExactly("bank-batch");
    assertThat(r.exceptions().soonDays()).isEqualTo(7);
    assertThat(r.exceptions().state(added).expiresSoon()).isTrue();
    assertThat(s.exceptions().soonDays()).isEqualTo(7);
    assertThatThrownBy(
            () ->
                s.apply(
                    new VulnExceptionStore.Change(
                        VulnExceptionStore.Action.ADD,
                        f.toString(),
                        0,
                        version(s),
                        fields("CVE-2015-9251", "npm:jquery[bank batch]", "2027-01-01"),
                        "홍길동"),
                    "127.0.0.1"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("빈칸");
  }
}
