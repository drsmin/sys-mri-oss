package io.github.drsmin.sysmri.core.contrib;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** git 실행부: 표준 오류를 임시 파일 없이 파이프로 비운다(12-17 윈도우 "sysmri-git*.err 다른 프로세스가 사용 중" 오류). */
class GitRunnerTest {

  private static boolean windows() {
    return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
  }

  @Test
  void 실패하면_git_오류_첫_줄을_붙이고_임시_err_파일을_남기지_않는다(@TempDir Path dir) throws Exception {
    Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
    long before = errFiles(tmp);
    // 저장소가 아닌 폴더 → git 이 표준 오류에 fatal 을 쓰고 128 로 끝난다
    assertThatThrownBy(() -> GitRunner.run(dir, List.of("rev-parse", "HEAD")))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("종료 코드 128")
        .hasMessageContaining("fatal");
    assertThat(errFiles(tmp)).isLessThanOrEqualTo(before);
  }

  @Test
  void 표준_오류와_출력이_둘_다_많아도_막히지_않고_끝까지_받는다(@TempDir Path dir) throws Exception {
    assumeFalse(windows(), "가짜 git 은 sh 스크립트");
    Path fake = dir.resolve("fake-git");
    // 파이프 버퍼(수십 KB)를 훨씬 넘는 표준 오류를 먼저 쏟고 나서 표준 출력을 쓴다 — 한쪽만 읽으면 서로 기다리다 멈춘다
    Files.writeString(
        fake,
        "#!/bin/sh\n"
            + "i=0; while [ $i -lt 20000 ]; do echo \"warning: line $i ....................\" >&2;"
            + " i=$((i+1)); done\n"
            + "i=0; while [ $i -lt 20000 ]; do echo \"out $i\"; i=$((i+1)); done\n"
            + "[ \"$FAKE_FAIL\" = 1 ] && exit 3\nexit 0\n",
        StandardCharsets.UTF_8);
    Files.setPosixFilePermissions(fake, PosixFilePermissions.fromString("rwx------"));
    System.setProperty("sysmri.git", fake.toString());
    try {
      String out = GitRunner.run(dir, List.of("log"));
      assertThat(out.lines().count()).isEqualTo(20000);
      assertThat(out).startsWith("out 0\n").endsWith("out 19999\n");
    } finally {
      System.clearProperty("sysmri.git");
    }
  }

  @Test
  void 오류를_많이_내도_남기는_건_앞부분뿐이다() {
    byte[] big = "x".repeat(100_000).getBytes(StandardCharsets.UTF_8);
    GitRunner.StderrDrain d = new GitRunner.StderrDrain(new java.io.ByteArrayInputStream(big));
    d.run();
    assertThat(d.text()).hasSize(GitRunner.StderrDrain.KEEP);
  }

  @Test
  void 임시_파일_지우기는_없는_파일이어도_실패로_멈추지_않는다(@TempDir Path dir) throws Exception {
    Path f = Files.writeString(dir.resolve("a.txt"), "x");
    assertThat(GitRunner.quietDelete(f)).isTrue();
    assertThat(f).doesNotExist();
    assertThat(GitRunner.quietDelete(f)).isTrue();
  }

  private static long errFiles(Path tmp) throws IOException {
    try (Stream<Path> s = Files.list(tmp)) {
      return s.filter(p -> p.getFileName().toString().matches("sysmri-git.*\\.err")).count();
    }
  }
}
