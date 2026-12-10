package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 생성 폴더 빌드 확인(D-039): 종료 코드와 Surefire 요약을 읽는다. */
class BuildCheckTest {

  @Test
  void 마지막_Surefire_요약에서_테스트_수와_실패를_읽는다() {
    String log =
        """
        [INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.2 s -- in a.B
        [ERROR] Tests run: 20, Failures: 1, Errors: 2, Skipped: 0
        """;
    assertThat(BuildCheck.tests(log)).containsExactly(20, 3);
    assertThat(BuildCheck.tests("BUILD SUCCESS")).containsExactly(-1, -1);
  }

  @Test
  void 생성_폴더에서_명령을_돌려_종료_코드를_적는다(@TempDir Path dir) throws IOException {
    BuildCheck.Result ok =
        BuildCheck.run(
            List.of("sh", "-c", "pwd; echo 'Tests run: 5, Failures: 0, Errors: 0'"),
            dir,
            dir.resolve("a/build-check.log"));
    assertThat(ok.ok()).isTrue();
    assertThat(ok.testsRun()).isEqualTo(5);
    assertThat(ok.log()).content().contains(dir.toRealPath().toString());

    BuildCheck.Result bad =
        BuildCheck.run(List.of("sh", "-c", "exit 3"), dir, dir.resolve("b.log"));
    assertThat(bad.ok()).isFalse();
    assertThat(bad.exitCode()).isEqualTo(3);

    BuildCheck.Result missing =
        BuildCheck.run(List.of("no-such-build-tool-xyz"), dir, dir.resolve("c.log"));
    assertThat(missing.exitCode()).isEqualTo(127);
    assertThat(missing.log()).content().contains("시작하지 못했다");
  }
}
