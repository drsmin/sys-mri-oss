package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.contrib.ContribInput;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code sysmri contrib}(D-127): 벤치 은행 앱을 git 저장소로 만들어(core·channel 을 다른 사람이) 담당자·지식 분포를 내고, 이력 파일로
 * 다시 읽기·익명·결과서 장을 본다.
 */
class ContribCommandTest {

  @TempDir Path tmp;

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(String s) {
    return (Map<String, Object>) Json.parse(s);
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> list(Object o) {
    return (List<Map<String, Object>>) o;
  }

  @Test
  void 저장소에서_담당을_내고_이력_파일로_다시_읽는다() throws Exception {
    Path src = tmp.resolve("bank");
    copy(Path.of("../benchmark/bank-core"), src.resolve("bank-core"));
    copy(Path.of("../benchmark/bank-channel"), src.resolve("bank-channel"));
    git(src, null, "init", "-q");
    git(src, "Kim <kim@bank.kr>", "add", "bank-core");
    git(src, "Kim <kim@bank.kr>", "commit", "-q", "-m", "계정계 코어");
    git(src, "Lee <lee@bank.kr>", "add", "bank-channel");
    git(src, "Lee <lee@bank.kr>", "commit", "-q", "-m", "채널");

    CliHarness h = CliHarness.withInput("");
    Path saved = tmp.resolve("bank.git.txt");
    assertThat(
            h.run("contrib", "--src", src.toString(), "--json", "--save-history", saved.toString()))
        .as(h.err())
        .isZero();
    Map<String, Object> m = json(h.out());
    Map<?, ?> s = (Map<?, ?>) m.get("summary");
    assertThat(((Number) s.get("people")).intValue()).isEqualTo(2);
    assertThat(((Number) s.get("commits")).intValue()).isEqualTo(2);
    assertThat(list(m.get("people"))).extracting(p -> p.get("name")).contains("Kim", "Lee");
    assertThat(list(m.get("groups"))).isNotEmpty();
    assertThat(list(m.get("transactions"))).isNotEmpty();
    assertThat(m.get("limits").toString()).contains("실력이나 성과가 아니다");
    assertThat(h.err()).contains("사람 2명");
    assertThat(Files.readString(saved, StandardCharsets.UTF_8)).startsWith("# sysmri-git/1\n");

    // 망 분리: git 없이 이력 파일로, 익명
    CliHarness h2 = CliHarness.withInput("");
    assertThat(
            h2.run(
                "contrib",
                "--src",
                src.toString(),
                "--git-history",
                saved.toString(),
                "--anonymize",
                "--json"))
        .as(h2.err())
        .isZero();
    Map<String, Object> m2 = json(h2.out());
    assertThat(list(m2.get("people")))
        .extracting(p -> p.get("name"))
        .containsExactlyInAnyOrder("개발자 A", "개발자 B");
    assertThat(h2.out()).doesNotContain("Kim", "Lee", "bank.kr");

    // 결과서: --git 을 줄 때만 장이 생긴다
    Path md = tmp.resolve("mri.md");
    CliHarness h3 = CliHarness.withInput("");
    assertThat(
            h3.run(
                "mri-report",
                "--src",
                src.toString(),
                "--git-history",
                saved.toString(),
                "--out",
                md.toString(),
                "--no-digest"))
        .as(h3.err())
        .isZero();
    assertThat(Files.readString(md, StandardCharsets.UTF_8)).contains("담당자·지식 분포", "업무 묶음별 담당");
  }

  @Test
  void 이력이_없으면_알려_준다() throws IOException {
    Path src = tmp.resolve("plain");
    copy(Path.of("../benchmark/bank-core"), src);
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("contrib", "--src", src.toString())).isEqualTo(2);
    assertThat(h.err()).contains("형상 이력이 없다");
  }

  @Test
  void 서버는_src_가_git_이면_스스로_모으고_git_이_없으면_까닭만_남기고_뜬다() throws Exception {
    Path src = tmp.resolve("repo");
    copy(Path.of("../benchmark/bank-core"), src);
    git(src, null, "init", "-q");
    git(src, "Kim <kim@bank.kr>", "add", ".");
    git(src, "Kim <kim@bank.kr>", "commit", "-q", "-m", "코어");
    Set<String> known = Set.of("src", "git", "git-history", "authors", "since", "save-history");
    String[] argv = {"server", "--src", src.toString()};

    // start.cmd 처럼 --src 만 줘도 이력이 붙는다
    assertThat(ContribCommand.serverInput(Args.parse(argv, known)).history().commits()).hasSize(1);
    // --no-git 이면 찾지 않는다
    String[] off = {"server", "--src", src.toString(), "--no-git"};
    assertThat(ContribCommand.serverInput(Args.parse(off, known)).empty()).isTrue();
    // git 이 없는 PC: 서버는 멈추지 않고 까닭을 남긴다
    System.setProperty("sysmri.git", tmp.resolve("no-such-git.exe").toString());
    try {
      ContribInput ci = ContribCommand.serverInput(Args.parse(argv, known));
      assertThat(ci.empty()).isTrue();
      assertThat(ci.history().notes()).singleElement().asString().contains("git 을 찾지 못했다");
      // 웹·MCP 답(빈 결과)에도 까닭이 실린다
      assertThat(
              io.github.drsmin.sysmri.core.contrib.Contrib.of(
                      new io.github.drsmin.sysmri.core.model.CodeGraph(List.of(), List.of()),
                      ci.history(),
                      io.github.drsmin.sysmri.core.contrib.ContribConfig.defaults(),
                      ci.authors(),
                      null,
                      List.of())
                  .notes())
          .singleElement()
          .asString()
          .contains("git 을 찾지 못했다");
    } finally {
      System.clearProperty("sysmri.git");
    }
    // git 저장소가 아니면 조용히 빈 것
    Path plain = tmp.resolve("plain");
    copy(Path.of("../benchmark/bank-core"), plain);
    String[] p2 = {"server", "--src", plain.toString()};
    ContribInput none = ContribCommand.serverInput(Args.parse(p2, known));
    assertThat(none.empty()).isTrue();
    assertThat(none.history().notes()).isEmpty();
  }

  private static void copy(Path from, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(from)) {
      for (Path p : s.toList()) {
        Path t = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(t);
        } else {
          Files.copy(p, t);
        }
      }
    }
  }

  private static void git(Path dir, String author, String... args)
      throws IOException, InterruptedException {
    List<String> cmd =
        new ArrayList<>(List.of("git", "-C", dir.toString(), "-c", "commit.gpgsign=false"));
    if (author != null) {
      String n = author.substring(0, author.indexOf(" <"));
      String e = author.substring(author.indexOf('<') + 1, author.length() - 1);
      cmd.addAll(List.of("-c", "user.name=" + n, "-c", "user.email=" + e));
    }
    cmd.addAll(List.of(args));
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    if (p.waitFor() != 0) {
      throw new IOException(String.join(" ", cmd) + ": " + out);
    }
  }
}
