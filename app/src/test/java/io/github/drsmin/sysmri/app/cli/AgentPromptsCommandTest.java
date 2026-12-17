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
 * {@code sysmri agent-prompts}(D-155): 벤치 은행 앱으로 거래별·소견별 프롬프트 묶음을 만들고, AS-IS 회귀 테스트(D-098)가 있는 거래는
 * 그 테스트로 동작을 고정하게, 없는 거래는 asis-tests 로 먼저 만들게 한다.
 */
class AgentPromptsCommandTest {

  @TempDir Path tmp;

  @Test
  void 벤치_앱으로_거래별_소견별_프롬프트를_폴더에_쓴다() throws IOException {
    CliHarness h = CliHarness.withInput("");
    Path out = tmp.resolve("prompts");
    assertThat(h.run("agent-prompts", "--src", "../benchmark", "--out", out.toString()))
        .as(h.err())
        .isZero();
    assertThat(h.err()).contains("프롬프트 거래별", "소견별");
    String readme = Files.readString(out.resolve("README.md"), StandardCharsets.UTF_8);
    assertThat(readme).contains("# 작업 단위 프롬프트 묶음", "## 거래별", "## 소견별", "transactions/01-");
    assertThat(out.resolve("prompts.json")).content().contains("sysmri-agent-prompts/1");

    String tx = read(out.resolve("transactions"), "tr0201");
    assertThat(tx)
        .contains("# 거래 TR0201 계좌 이체 — 소견")
        .contains("## 거래 흐름", "SCREEN_RIA", "## 관련 파일", "## 먼저: 지금 동작 고정")
        .contains("sysmri asis-tests TR0201 --src <원문 폴더> --project bank-core")
        .contains("## 고칠 소견(고칠 순서)", "## 완료 기준", "--prev fix-plan.json", "<ID>: 해소");

    String f = read(out.resolve("findings"), "sast-deserialize");
    assertThat(f)
        .contains("## 목표", "## 관련 파일", "## 닿는 거래", "## 지시", "## 완료 기준")
        .contains("sysmri sast --src ../benchmark --rule deserialize")
        .contains("`mvn -q test`");
  }

  @Test
  void AS_IS_회귀_테스트가_있으면_그_테스트로_동작을_고정한다() throws IOException {
    Path src = tmp.resolve("bank");
    copy(Path.of("../benchmark"), src);
    Path res = src.resolve("bank-core/src/test/resources/sysmri/asis/tr0201");
    Files.createDirectories(res);
    Files.writeString(
        res.resolve("asis.properties"),
        "# 원본 (com.bank.transfer.service.impl.TransferServiceImpl#transfer)\nsysmri.tx=TR0201\n",
        StandardCharsets.UTF_8);
    Path java = src.resolve("bank-core/src/test/java/sysmri/asis");
    Files.createDirectories(java);
    Files.writeString(
        java.resolve("TR0201AsIsRegressionTest.java"),
        "package sysmri.asis;\nclass TR0201AsIsRegressionTest {\n"
            + "  private static final AsIsRun RUN = AsIsRun.load(\"tr0201\");\n}\n",
        StandardCharsets.UTF_8);
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "agent-prompts",
                "--src",
                src.toString(),
                "--unit",
                "transaction",
                "--id",
                "TR0201"))
        .as(h.err())
        .isZero();
    assertThat(h.out())
        .contains("bank-core/src/test/resources/sysmri/asis/tr0201")
        .contains("cd bank-core && mvn -q test -Dtest='sysmri.asis.TR0201AsIsRegressionTest'")
        .doesNotContain("sysmri asis-tests TR0201");
    assertThat(h.err()).contains("AS-IS 회귀 테스트 있음 1");
  }

  @Test
  void zip_과_영어_판() throws IOException {
    CliHarness h = CliHarness.withInput("");
    Path zip = tmp.resolve("p.zip");
    assertThat(
            h.run(
                "agent-prompts",
                "--src",
                "../benchmark",
                "--out",
                zip.toString(),
                "--lang",
                "en",
                "--level",
                "high"))
        .as(h.err())
        .isZero();
    List<String> names = new ArrayList<>();
    String readme = "";
    String txt = "";
    try (ZipInputStream z = new ZipInputStream(Files.newInputStream(zip), StandardCharsets.UTF_8)) {
      for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
        names.add(e.getName());
        String body = new String(z.readAllBytes(), StandardCharsets.UTF_8);
        if (e.getName().equals("README.md")) {
          readme = body;
        } else if (e.getName().startsWith("transactions/") && txt.isEmpty()) {
          txt = body;
        }
      }
    }
    assertThat(names)
        .contains("README.md", "prompts.json")
        .anyMatch(n -> n.startsWith("findings/"));
    assertThat(readme)
        .contains("# Work-unit prompt bundle", "## How to use")
        .doesNotContain("쓰는 법");
    assertThat(txt)
        .contains(
            "## Goal", "## Related files", "## First: lock the current behavior", "## Done when")
        .doesNotContain("## 목표", "완료 기준", "고칠 소견");
    assertThat(h.err()).contains("Prompts:");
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
