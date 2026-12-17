package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code sysmri modern-brief}(D-156): 벤치 은행 앱으로 거래별 Boot 3 현대화 브리프를 만든다 — 현대화 순서, 대표 거래코드의 백엔드만, 원문
 * 전후 예시(서비스·SQL·입구·record), AS-IS 회귀 테스트로 먼저 고정, 영어 판.
 */
class ModernBriefCommandTest {

  @TempDir Path tmp;

  @Test
  void 벤치_앱으로_거래별_브리프를_현대화_순서로_쓴다() throws IOException {
    CliHarness h = CliHarness.withInput("");
    Path out = tmp.resolve("briefs");
    assertThat(h.run("modern-brief", "--src", "../benchmark", "--out", out.toString()))
        .as(h.err())
        .isZero();
    assertThat(h.err()).contains("현대화 브리프 7개");
    String readme = Files.readString(out.resolve("README.md"), StandardCharsets.UTF_8);
    assertThat(readme)
        .contains("# 거래별 현대화 브리프", "## 첫 거래 추천", "| 1 | [briefs/01-")
        .contains("JdbcClient", "MyBatis 3");
    assertThat(out.resolve("briefs.json")).content().contains("sysmri-modern-brief/1");

    String tx = read(out.resolve("briefs"), "tr0201");
    assertThat(tx)
        .contains("# 현대화 브리프 — TR0201 계좌 이체")
        .contains("같은 화면이 거래코드 `AC0101` 도 부른다")
        .contains("| SERVICE | `TransferServiceImpl#transfer` |")
        .doesNotContain("AccountServiceImpl#getAccountList")
        .contains("## 바꿀 것 한눈에", "설정자 주입(setXxx)", "XML 트랜잭션 선언(tx:advice)")
        .contains("src/main/java/com/bank/modern/tr0201/", "service/TransferService.java")
        .contains("| iBATIS SqlMap 2.3.4.726 |", "Java 21");
    assertThat(tx)
        .as("전: 원본 서비스·빈 정의 / 후: 생성자 주입·@Transactional·record")
        .contains("public Map transfer(Map input) {", "<property name=\"feePolicy\"")
        .contains(
            "public TransferService(TransferRepository transferRepository, FeePolicy feePolicy, NoticeSender noticeSender)")
        .contains("@Transactional(rollbackFor = Exception.class)")
        .contains("public TransferResponse transfer(TransferRequest req) {")
        .contains("String fromAcctNo = req.fromAcctNo();")
        .contains(
            "public record TransferRequest(String fromAcctNo, String toAcctNo, String amount, String memo) {}")
        .contains("public record TransferResponse(long trnSeq, long fee, long balance) {}");
    assertThat(tx)
        .as("SQL: 문장 그대로, 바인딩만 — JdbcClient")
        .contains("#fromAcctNo#", ".param(\"fromAcctNo\", fromAcctNo)", "VALUES (", ":fromAcctNo")
        .contains(".update();")
        .contains("@PostMapping", "@RestController");
    assertThat(tx)
        .contains("## 옮기는 순서", "sysmri asis-tests TR0201 --src <원문 폴더> --project bank-core")
        .contains("sysmri tobe-tests --record <기록 폴더>/records/TR0201")
        .contains("## 옮기며 함께 볼 소견", "## 하지 않을 것", "## 완료 기준");

    String list = read(out.resolve("briefs"), "accountlist");
    assertThat(list)
        .as("동적 SQL 이 있으면 MyBatis 3 매퍼")
        .contains("@Mapper", "<if test=\"excludeStatus != null and excludeStatus != ''\">")
        .contains("@Transactional(readOnly = true)", "@GetMapping", "List<AccountRow>");
  }

  @Test
  void AS_IS_회귀_테스트가_있으면_그_테스트로_먼저_고정한다() throws IOException {
    Path src = tmp.resolve("bank");
    copy(Path.of("../benchmark"), src);
    Path res = src.resolve("bank-core/src/test/resources/sysmri/asis/tr0201");
    Files.createDirectories(res);
    Files.writeString(res.resolve("asis.properties"), "sysmri.tx=TR0201\n", StandardCharsets.UTF_8);
    Path java = src.resolve("bank-core/src/test/java/sysmri/asis");
    Files.createDirectories(java);
    Files.writeString(
        java.resolve("TR0201AsIsRegressionTest.java"),
        "package sysmri.asis;\nclass TR0201AsIsRegressionTest {\n"
            + "  private static final AsIsRun RUN = AsIsRun.load(\"tr0201\");\n}\n",
        StandardCharsets.UTF_8);
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("modern-brief", "--src", src.toString(), "--id", "TR0201"))
        .as(h.err())
        .isZero();
    assertThat(h.out())
        .contains("cd bank-core && mvn -q test -Dtest='sysmri.asis.TR0201AsIsRegressionTest'")
        .doesNotContain("sysmri asis-tests TR0201");
    assertThat(h.err()).contains("AS-IS 회귀 테스트 있음 1");
  }

  @Test
  void zip_과_영어_판() throws IOException {
    CliHarness h = CliHarness.withInput("");
    Path zip = tmp.resolve("b.zip");
    assertThat(
            h.run("modern-brief", "--src", "../benchmark", "--out", zip.toString(), "--lang", "en"))
        .as(h.err())
        .isZero();
    List<String> names = new ArrayList<>();
    String readme = "";
    String brief = "";
    try (ZipInputStream z = new ZipInputStream(Files.newInputStream(zip), StandardCharsets.UTF_8)) {
      for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
        names.add(e.getName());
        String body = new String(z.readAllBytes(), StandardCharsets.UTF_8);
        if (e.getName().equals("README.md")) {
          readme = body;
        } else if (e.getName().endsWith("tr0201.md")) {
          brief = body;
        }
      }
    }
    assertThat(names).contains("README.md", "briefs.json").anyMatch(n -> n.startsWith("briefs/"));
    assertThat(readme)
        .contains("# Per-transaction modernization briefs", "## How to use")
        .doesNotContain("쓰는 법");
    assertThat(brief)
        .contains("## Goal", "## What changes at a glance", "## Target structure (TO-BE)")
        .contains("// Constructor injection instead of setter injection", "## Done when")
        .doesNotContain("## 목표", "옮기는 순서", "설정자 주입 대신");
    assertThat(h.err()).contains("Modernization briefs: 7");
  }

  private static String read(Path dir, String part) throws IOException {
    try (Stream<Path> s = Files.list(dir)) {
      Path p = s.filter(x -> x.getFileName().toString().contains(part)).findFirst().orElseThrow();
      return Files.readString(p, StandardCharsets.UTF_8);
    }
  }

  private static void copy(Path from, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(from)) {
      for (Path p : s.toList()) {
        Path d = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(d);
        } else {
          Files.copy(p, d);
        }
      }
    }
  }
}
