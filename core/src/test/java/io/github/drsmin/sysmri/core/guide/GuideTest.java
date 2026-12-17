package io.github.drsmin.sysmri.core.guide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.fix.FixDecisionStore;
import io.github.drsmin.sysmri.core.fix.FixDecisions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 지침 파일(D-152): 빌드·시험 명령 찾기, 사람이 적은 곳 옮겨 담기, 웹 판단 파일 쓰기. */
class GuideTest {

  @TempDir Path tmp;

  @Test
  void 루트_래퍼가_있으면_하위_모듈_명령은_루트_하나로_보고_산출물_폴더를_모은다() throws IOException {
    Files.writeString(tmp.resolve("build.gradle.kts"), "");
    Files.writeString(tmp.resolve("gradlew"), "");
    Files.createDirectories(tmp.resolve("core/src/test/java"));
    Files.writeString(tmp.resolve("core/build.gradle.kts"), "");
    Files.createDirectories(tmp.resolve("core/build"));
    Files.createDirectories(tmp.resolve("web"));
    Files.writeString(
        tmp.resolve("web/package.json"),
        "{\"scripts\": {\"build\": \"vite build\", \"test\": \"vitest\"}}");
    Files.createDirectories(tmp.resolve("web/node_modules"));
    GuideBuild b = GuideBuild.scan(tmp, null);
    assertThat(b.measured()).isTrue();
    assertThat(b.commands())
        .extracting(c -> c.where() + " " + c.command())
        .containsExactly(
            ". ./gradlew build -x test", ". ./gradlew test", "web npm run build", "web npm test");
    assertThat(b.testDirs()).containsExactly("core/src/test/java");
    assertThat(b.generated()).containsExactly("core/build/", "web/node_modules/");
  }

  @Test
  void 원문이_없으면_짐작이라고_밝힌다() {
    GuideBuild b = GuideBuild.scan(null, null);
    assertThat(b.measured()).isFalse();
    assertThat(b.commands()).isEmpty();
  }

  @Test
  void 다시_만들어도_사람이_적은_곳은_남는다() {
    String fresh =
        "# A\n" + GuideMarkdown.MANUAL_START + "\n(빈 칸)\n" + GuideMarkdown.MANUAL_END + "\n";
    String old =
        "# 옛\n" + GuideMarkdown.MANUAL_START + "\n배포는 금요일 금지\n" + GuideMarkdown.MANUAL_END + "\n끝";
    assertThat(GuideMarkdown.keepManual(fresh, old))
        .isEqualTo(
            "# A\n"
                + GuideMarkdown.MANUAL_START
                + "\n배포는 금요일 금지\n"
                + GuideMarkdown.MANUAL_END
                + "\n");
    assertThat(GuideMarkdown.keepManual(fresh, "표시 없는 손 파일")).isEqualTo(fresh);
    assertThat(GuideMarkdown.Kind.of("CLAUDE.md")).isEqualTo(GuideMarkdown.Kind.CLAUDE);
    assertThatThrownBy(() -> GuideMarkdown.Kind.of("x"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void 판단_파일은_ID_줄을_바꾸거나_지우고_본_판이_다르면_거절한다() throws IOException {
    Path f = tmp.resolve("d/fix-decisions.txt");
    FixDecisionStore s = new FixDecisionStore(f);
    assertThat(s.version()).isEqualTo("none");
    String v1 = s.put("sast-sql.injection-1a2b3c4d", "오탐", "상수만 들어온다", "kim", "none");
    String v2 = s.put("quality-method.complex-99aa00bb", "사람 확인 필요", "", "kim", v1);
    assertThat(s.decisions())
        .containsEntry("sast-sql.injection-1a2b3c4d", "오탐 — 상수만 들어온다")
        .containsEntry("quality-method.complex-99aa00bb", "사람 확인 필요");
    String v3 = s.put("sast-sql.injection-1a2b3c4d", "받아들임", "다음 판에", "lee", v2);
    assertThat(s.decisions()).containsEntry("sast-sql.injection-1a2b3c4d", "받아들임 — 다음 판에");
    assertThatThrownBy(() -> s.put("sast-x-1", "오탐", "", "x", v2))
        .isInstanceOf(FixDecisionStore.Conflict.class);
    s.put("quality-method.complex-99aa00bb", "", "", "kim", v3);
    String text = Files.readString(f, StandardCharsets.UTF_8);
    assertThat(FixDecisions.parse(text)).containsOnlyKeys("sast-sql.injection-1a2b3c4d");
    assertThat(text).contains("· lee").doesNotContain("· kim\nquality");
    assertThatThrownBy(() -> s.put("bad id", "오탐", "", "", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> s.put("sast-x-1", "고침", "", "", null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
