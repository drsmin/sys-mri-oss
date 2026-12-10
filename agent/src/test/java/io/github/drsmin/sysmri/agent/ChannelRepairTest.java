package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 채널 업그레이드 판정·보정 루프(D-052): 판정 출력 읽기·생성기 피드백·덮어 쓰기·기록. */
class ChannelRepairTest {

  /** 판정 흉내: JSON 설정이 맞으면 open 같음, 기본 서블릿 설정을 깨면 js 다름. */
  private static final String CHECK =
      String.join(
          "\n",
          "if grep -q 'json=utf8' src/main/resources/application.properties; then echo '같음   open (HTTP/1.1 200)';",
          "else echo '다름   open'; echo '2c2'; echo '< content-type: application/json;charset=utf-8'; echo '---';"
              + " echo '> content-type: application/json'; fi",
          "if grep -q 'force=true' src/main/resources/application.properties; then echo '다름   js'; echo '< content-type: text/javascript';",
          "else echo '같음   js (HTTP/1.1 200)'; fi");

  private static ChannelUpgrade.Result upgraded(Path out) throws IOException {
    Files.createDirectories(out.resolve("src/main/resources"));
    Files.writeString(out.resolve("src/main/resources/application.properties"), "a=1\n");
    Files.writeString(out.resolve("pom.xml"), "<project/>\n");
    Files.writeString(out.resolve("check.sh"), CHECK + "\n");
    return new ChannelUpgrade.Result(
        out, "app.boot.ChApplication", List.of(), List.of("*.do"), List.of(), List.of(), List.of());
  }

  @Test
  void 다르면_차이를_생성기에_주고_고친_파일로_다시_판정한다(@TempDir Path tmp) throws IOException {
    ChannelUpgrade.Result up = upgraded(tmp.resolve("boot"));
    Path rec = tmp.resolve("rec");
    // 1차: charset 을 모든 응답에 강제 — open 은 맞지만 js 가 깨진다. 2차: JSON 만
    write(
        rec.resolve("attempt-1/src/main/resources/application.properties"),
        "a=1\nforce=true\njson=utf8\n");
    write(rec.resolve("attempt-2/src/main/resources/application.properties"), "a=1\njson=utf8\n");
    Recording gen = new Recording(new DirectoryGenerator(rec));

    ChannelRepair.Result r = ChannelRepair.run(up, "bash check.sh", gen, 3);

    assertThat(r.status()).isEqualTo(ChannelRepair.Status.PASSED);
    assertThat(r.checks())
        .extracting(ChannelRepair.Check::different)
        .containsExactly(List.of("open"), List.of("js"), List.of());
    assertThat(r.checks().get(1).changed())
        .containsExactly("src/main/resources/application.properties");
    // 첫 차이는 브리프에, 그다음 차이는 피드백으로
    assertThat(gen.requests.get(0).brief())
        .contains(
            "다름   open",
            "< content-type: application/json;charset=utf-8",
            "같음(깨뜨리지 않는다): js",
            "### `pom.xml`");
    assertThat(gen.requests.get(0).feedback()).isEmpty();
    assertThat(gen.requests.get(1).feedback()).contains("다름   js", "같음(깨뜨리지 않는다): open");
    Path dir = up.out().resolve(ChannelRepair.DIR);
    assertThat(dir.resolve("check-0.log")).exists();
    assertThat(dir.resolve("attempt-2/src/main/resources/application.properties")).exists();
    assertThat(Files.readString(r.report(), StandardCharsets.UTF_8))
        .contains("**통과**", "| 틀 그대로 | — | 1 | 1 (open) | 0 |", "| 시도 2 |");
  }

  @Test
  void 생성기가_없으면_판정만_하고_녹화가_끝나면_멈춘다(@TempDir Path tmp) throws IOException {
    ChannelRepair.Result only =
        ChannelRepair.run(upgraded(tmp.resolve("a")), "bash check.sh", null, 3);
    assertThat(only.status()).isEqualTo(ChannelRepair.Status.DIFFERENT);
    assertThat(only.checks()).hasSize(1);

    Path rec = tmp.resolve("rec");
    write(
        rec.resolve("attempt-1/src/main/resources/application.properties"),
        "a=1\nforce=true\njson=utf8\n");
    ChannelRepair.Result r =
        ChannelRepair.run(
            upgraded(tmp.resolve("b")), "bash check.sh", new DirectoryGenerator(rec), 3);
    assertThat(r.status()).isEqualTo(ChannelRepair.Status.NO_MORE_CODE);
    assertThat(r.checks()).hasSize(2);
  }

  @Test
  void 판정_명령이_실패하거나_같음_다름이_없으면_통과가_아니다() {
    ChannelRepair.Check failed =
        ChannelRepair.parse(1, 1, "[ERROR] BUILD FAILURE\n같음   a (200)\n", List.of());
    assertThat(failed.passed()).isFalse();
    assertThat(failed.feedback()).contains("종료 코드 1", "BUILD FAILURE");
    assertThat(ChannelRepair.parse(0, 0, "아무 말\n", List.of()).passed()).isFalse();
    assertThat(ChannelRepair.parse(0, 0, "같음   a (200)\n", List.of()).passed()).isTrue();
  }

  @Test
  void 출력_폴더_밖이나_빌드_산출물은_덮어_쓰지_않는다(@TempDir Path tmp) {
    for (String bad : List.of("../x.txt", "target/a.war", ChannelRepair.DIR + "/report.md")) {
      assertThatThrownBy(
              () -> ChannelRepair.apply(tmp.resolve("o"), Map.of(bad, "x"), tmp.resolve("att")))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  private static void write(Path p, String text) throws IOException {
    Files.createDirectories(p.getParent());
    Files.writeString(p, text);
  }

  /** 받은 요청을 적어 두는 생성기. */
  private static final class Recording implements CodeGenerator {
    final CodeGenerator inner;
    final List<GenerationRequest> requests = new ArrayList<>();

    Recording(CodeGenerator inner) {
      this.inner = inner;
    }

    @Override
    public Optional<GeneratedCode> generate(GenerationRequest request) throws IOException {
      requests.add(request);
      return inner.generate(request);
    }

    @Override
    public String name() {
      return inner.name();
    }
  }
}
