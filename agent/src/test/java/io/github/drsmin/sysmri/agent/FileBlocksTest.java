package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class FileBlocksTest {

  @Test
  void 파일_블록을_순서대로_풀고_블록_밖_말은_버린다() {
    String reply =
        """
        가정: 해지 상태는 09.
        <file path="src/main/java/a/A.java">
        package a;
        class A {}
        </file>
        <file path = "src/main/resources/q.sql">select 1</file>
        """;
    assertThat(FileBlocks.parse(reply))
        .containsExactly(
            org.assertj.core.api.Assertions.entry(
                "src/main/java/a/A.java", "package a;\nclass A {}\n"),
            org.assertj.core.api.Assertions.entry("src/main/resources/q.sql", "select 1\n"));
  }

  @Test
  void 블록_안의_코드_울타리는_벗긴다() {
    String reply = "<file path=\"A.java\">\n```java\nclass A {}\n```\n</file>";
    assertThat(FileBlocks.parse(reply)).containsEntry("A.java", "class A {}\n");
  }

  @Test
  void 같은_경로가_또_나오면_뒤의_것() {
    assertThat(FileBlocks.parse("<file path=\"A\">1</file><file path=\"A\">2</file>"))
        .containsExactly(org.assertj.core.api.Assertions.entry("A", "2\n"));
  }

  @Test
  void 프로젝트_밖_경로는_거절한다() {
    for (String p : new String[] {"/etc/passwd", "../x.java", "src/../../x", "C:\\x.java"}) {
      assertThatThrownBy(() -> FileBlocks.parse("<file path=\"" + p + "\">x</file>"))
          .as(p)
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void 블록이_없으면_빈_결과() {
    assertThat(FileBlocks.parse("죄송합니다, 코드를 낼 수 없습니다.")).isEmpty();
  }
}
