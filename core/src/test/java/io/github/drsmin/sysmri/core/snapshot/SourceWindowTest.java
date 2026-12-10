package io.github.drsmin.sysmri.core.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 원문 창(FR-34·44): 가리킨 줄 표시와 분석 루트 밖 거절. MCP get_source·웹 원문 보기가 함께 쓴다. */
class SourceWindowTest {

  @TempDir Path dir;

  @Test
  void 가리킨_줄_둘레를_줄_번호와_함께_준다() throws IOException {
    Path root = Files.createDirectories(dir.resolve("src"));
    Files.writeString(root.resolve("A.java"), "a\nb\nc\nd\ne\n");
    Map<String, Object> m = new SourceWindow(root).around("A.java:3", 1);
    assertThat(m).containsEntry("from", 2).containsEntry("to", 4).containsEntry("totalLines", 5);
    assertThat((String) m.get("text")).contains("    3> c").contains("    2: b");
    assertThat(new SourceWindow(root).around("A.java", 0).get("line")).isEqualTo(1);
  }

  @Test
  void 루트_밖과_링크와_없는_파일은_거절한다() throws IOException {
    Path root = Files.createDirectories(dir.resolve("src"));
    Files.writeString(dir.resolve("secret.txt"), "x\n");
    SourceWindow w = new SourceWindow(root);
    assertThatThrownBy(() -> w.around("../secret.txt:1", 3)).hasMessageContaining("분석 루트 밖");
    assertThatThrownBy(() -> w.around(dir.resolve("secret.txt") + ":1", 3))
        .hasMessageContaining("분석 루트 밖");
    Files.createSymbolicLink(root.resolve("link.txt"), dir.resolve("secret.txt"));
    assertThatThrownBy(() -> w.around("link.txt:1", 3)).hasMessageContaining("분석 루트 밖");
    assertThatThrownBy(() -> w.around("none.txt:1", 3)).hasMessageContaining("파일이 없다");
  }
}
