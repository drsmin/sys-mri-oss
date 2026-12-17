package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code sysmri agent-guide}(D-152): 벤치 은행 앱으로 AGENTS.md·CLAUDE.md 를 만들고, 다시 만들어도 사람이 적은 곳은 남긴다.
 */
class AgentGuideCommandTest {

  @TempDir Path tmp;

  @Test
  void 벤치_앱으로_지침_파일_둘을_만들고_사람이_적은_곳을_남긴다() throws IOException {
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("agent-guide", "--src", "../benchmark", "--out", tmp.toString()))
        .as(h.err())
        .isZero();
    String agents = Files.readString(tmp.resolve("AGENTS.md"), StandardCharsets.UTF_8);
    assertThat(agents)
        .contains("## 2. 빌드·시험", "`mvn -q test`", "bank-core/pom.xml")
        .contains("## 4. 거래 흐름", "CH_CONTROLLER AccountController.list", "TB_ACCOUNT(R)")
        .contains("**비밀값이 든 파일**", "jdbc.properties")
        .contains("**거래코드·연계 인터페이스 ID**", "`TR0201`")
        .contains("**여러 거래가 쓰는 테이블**", "`TB_ACCOUNT`")
        .contains("sysmri fix-plan --src ../benchmark");
    String claude = Files.readString(tmp.resolve("CLAUDE.md"), StandardCharsets.UTF_8);
    assertThat(claude).contains("@AGENTS.md", "trace_flow");

    Path f = tmp.resolve("AGENTS.md");
    Files.writeString(
        f,
        agents.replace("(팀 규칙·배포 절차·금지 사항·묻는 곳을 적는다. 이 두 표시 사이는 다시 만들어도 그대로 남는다.)", "운영 DB 접속 금지"),
        StandardCharsets.UTF_8);
    CliHarness again = CliHarness.withInput("");
    assertThat(again.run("agent-guide", "--src", "../benchmark", "--out", f.toString())).isZero();
    assertThat(Files.readString(f, StandardCharsets.UTF_8)).contains("운영 DB 접속 금지");
    assertThat(again.err()).contains("사람이 적는 곳은 그대로");
  }

  @Test
  void 영어_판은_한국어_문장이_없다() {
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("agent-guide", "--src", "../benchmark", "--lang", "en", "--file", "claude"))
        .isZero();
    assertThat(h.out()).contains("## In Claude Code", "@AGENTS.md").doesNotContainPattern("[가-힣]");
  }
}
