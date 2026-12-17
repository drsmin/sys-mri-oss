package io.github.drsmin.sysmri.core.contrib;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 스쿼시 머지 기여 되살리기(D-153): PR 번호·남은 브랜치·여러 번 머지·Co-authored-by, 나눈 몫은 추정. */
class GitSquashTest {

  private static final String LEAD = "Lead <lead@x>";
  private static final String DEV = "Dev <dev@x>";
  private static final String KIM = "Kim <kim@x>";

  private long clock = 1_700_000_000L;

  @Test
  void PR_번호로_원래_브랜치를_찾고_트리가_달라도_작성자별_줄_수로_나눈다(@TempDir Path dir) throws Exception {
    init(dir);
    git(dir, null, "checkout", "-q", "-b", "pr");
    write(dir, "B.java", lines("b", 30));
    commit(dir, DEV, "B 추가");
    write(dir, "C.java", lines("c", 10));
    commit(dir, KIM, "C 추가");
    git(dir, null, "checkout", "-q", "main");
    write(dir, "A.java", "class A {\n  int other;\n}\n"); // 줄기가 따로 움직여 트리가 어긋난다
    commit(dir, LEAD, "A 손봄");
    git(dir, null, "update-ref", "refs/pull/5/head", "pr");
    git(dir, null, "merge", "-q", "--squash", "pr");
    commit(dir, DEV, "B·C 기능 (#5)"); // GitHub: PR 을 연 사람이 작성자
    git(dir, null, "branch", "-q", "-D", "pr");

    GitHistory h = GitRunner.collect(dir, ContribConfig.defaults());

    assertThat(h.commits())
        .filteredOn(c -> h.estimated(c.id()))
        .extracting(GitHistory.Commit::name)
        .containsExactlyInAnyOrder("Dev", "Kim");
    assertThat(h.blame().get("C.java")).extracting(GitHistory.Owned::name).containsOnly("Kim");
    assertThat(h.blame().get("B.java")).extracting(GitHistory.Owned::name).containsOnly("Dev");
    assertThat(String.join(" ", h.notes())).contains("작성자별 줄 수로 나눴다");
    Contrib.Contributor kim = person(h, "Kim");
    assertThat(kim.added()).isEqualTo(10);
    assertThat(kim.estimated()).isEqualTo(10);
    assertThat(kim.estimatedOwned()).isEqualTo(10);
    // 글 파일로 쓰고 읽어도 추정 표시가 남는다
    assertThat(GitHistory.read(h.write(), "h.txt").estimated()).isEqualTo(h.estimated());
  }

  @Test
  void 여러_번_스쿼시_머지된_브랜치는_머지마다_그_사이_커밋으로_나눠_합산한다(@TempDir Path dir) throws Exception {
    init(dir);
    git(dir, null, "checkout", "-q", "-b", "feature");
    write(dir, "B.java", lines("b", 20));
    commit(dir, DEV, "B 1차");
    git(dir, null, "checkout", "-q", "main");
    git(dir, null, "merge", "-q", "--squash", "feature");
    commit(dir, LEAD, "first merge"); // 옛 GitLab: 머지한 사람이 작성자
    git(dir, null, "checkout", "-q", "feature");
    write(dir, "C.java", lines("c", 8));
    commit(dir, KIM, "C 2차");
    git(dir, null, "checkout", "-q", "main");
    git(dir, null, "merge", "-q", "--squash", "-X", "theirs", "feature");
    commit(dir, LEAD, "second merge");
    // feature 브랜치는 남겨 둔다(refs/heads/feature)

    GitHistory h = GitRunner.collect(dir, ContribConfig.defaults());

    assertThat(h.commits())
        .filteredOn(c -> c.subject().endsWith("merge"))
        .extracting(GitHistory.Commit::name)
        .containsExactlyInAnyOrder("Dev", "Kim");
    assertThat(h.blame().get("B.java")).extracting(GitHistory.Owned::name).containsOnly("Dev");
    assertThat(h.blame().get("C.java")).extracting(GitHistory.Owned::name).containsOnly("Kim");
    assertThat(String.join(" ", h.notes())).contains("여러 번 스쿼시 머지된 브랜치 1개");
    assertThat(person(h, "Dev").added()).isEqualTo(20);
    assertThat(person(h, "Kim").added()).isEqualTo(8);
    assertThat(person(h, "Kim").estimated()).isEqualTo(8);
  }

  @Test
  void 브랜치가_없으면_Co_authored_by_공동_작성자에게_고르게_나누고_AI_도우미는_뺀다(@TempDir Path dir) throws Exception {
    init(dir);
    write(dir, "B.java", lines("b", 10));
    commit(
        dir,
        LEAD,
        "B 기능 (#9)\n\n* B 추가\n\nCo-authored-by: Dev <dev@x>\nCo-authored-by: Claude <noreply@anthropic.com>");

    GitHistory h = GitRunner.collect(dir, ContribConfig.defaults());

    assertThat(h.commits())
        .filteredOn(c -> h.estimated(c.id()))
        .extracting(GitHistory.Commit::name)
        .containsExactlyInAnyOrder("Lead", "Dev");
    assertThat(h.estimated()).containsValue(SquashShares.BY_COAUTHOR);
    assertThat(person(h, "Dev").added()).isEqualTo(5);
    assertThat(person(h, "Lead").estimated()).isEqualTo(5);
    assertThat(h.commits()).extracting(GitHistory.Commit::name).doesNotContain("Claude");
  }

  @Test
  void 번호_해석과_몫_나누기() {
    assertThat(SquashShares.number("대출 한도 (#123)", "", null)).isEqualTo("pull/123");
    assertThat(SquashShares.number("대출 한도 (!45)", "", null)).isEqualTo("mr/45");
    assertThat(SquashShares.number("x", "", "Merge branch 'x'\n\nSee merge request g/p!7"))
        .isEqualTo("mr/7");
    assertThat(SquashShares.number("x", "", "Merge pull request #8 from a/b")).isEqualTo("pull/8");
    assertThat(SquashShares.number("버그 #12 고침", "", null)).isNull();
    List<SquashShares.Part> ps =
        List.of(new SquashShares.Part("A", "a@x", 2), new SquashShares.Part("B", "b@x", 1));
    assertThat(SquashShares.shares(10, ps)).containsExactly(7, 3);
    assertThat(SquashShares.shares(1, ps)).containsExactly(1, 0);
  }

  @Test
  void AI_도우미는_사람_몫을_깎지_않고_도구별로_따로_센다(@TempDir Path dir) throws Exception {
    init(dir);
    write(dir, "B.java", lines("b", 10));
    commit(dir, DEV, "B 기능\n\nCo-authored-by: Claude <noreply@anthropic.com>");
    write(dir, "C.java", lines("c", 4));
    commit(dir, "Copilot <198982749+Copilot@users.noreply.github.com>", "C 기능");
    write(dir, "D.java", lines("d", 6));
    commit(
        dir, KIM, "D 기능\n\nCo-authored-by: Claude Dupont <claude.dupont@corp.x>"); // 사람 이름 Claude

    GitHistory h = GitRunner.collect(dir, ContribConfig.defaults());
    Contrib c = contrib(h, ContribConfig.defaults());

    Contrib.Contributor dev = find(c, "Dev");
    assertThat(dev.added()).isEqualTo(10); // AI 와 함께 써도 사람 몫 그대로
    assertThat(dev.aiCommits()).isEqualTo(1);
    assertThat(dev.aiLines()).isEqualTo(10);
    assertThat(c.review().people()).extracting(Contrib.Contributor::name).doesNotContain("Copilot");
    assertThat(c.review().people())
        .extracting(Contrib.Contributor::name)
        .contains("Claude Dupont"); // 사람 공동 작성자는 사람으로 나눈다
    assertThat(c.review().ai())
        .extracting(Contrib.AiUse::tool, Contrib.AiUse::commits, Contrib.AiUse::authored)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("Claude", 1, 0),
            org.assertj.core.groups.Tuple.tuple("Copilot", 1, 1));
    assertThat(c.review().ai().get(0).current()).isEqualTo(10);
    // 단서는 이력 파일에 남고, 도구 목록은 기준으로 바꾼다(git 을 다시 부르지 않음)
    GitHistory back = GitHistory.read(h.write(), "h.txt");
    assertThat(back.ai()).isEqualTo(h.ai());
    Contrib mine =
        contrib(back, ContribConfig.defaults().with("ai.tools", "Sapiens:claude\\.dupont"));
    assertThat(mine.review().ai()).extracting(Contrib.AiUse::tool).containsExactly("Sapiens");
  }

  @Test
  void GitLab_머지_커밋_제목의_브랜치_이름으로_남은_브랜치를_찾는다(@TempDir Path dir) throws Exception {
    init(dir);
    git(dir, null, "checkout", "-q", "-b", "feature/loan");
    write(dir, "B.java", lines("b", 12));
    commit(dir, DEV, "B");
    write(dir, "C.java", lines("c", 6));
    commit(dir, KIM, "C");
    git(dir, null, "checkout", "-q", "-b", "squash", "main");
    write(dir, "A.java", "class A {\n  int conflictFix;\n}\n"); // 트리도 어긋난다
    git(dir, null, "merge", "-q", "--squash", "feature/loan");
    commit(dir, LEAD, "대출 기능");
    git(dir, null, "checkout", "-q", "main");
    git(
        dir,
        LEAD,
        "merge",
        "-q",
        "--no-ff",
        "squash",
        "-m",
        "Merge branch 'feature/loan' into 'main'");
    git(dir, null, "branch", "-q", "-D", "squash");

    GitHistory h = GitRunner.collect(dir, ContribConfig.defaults());

    assertThat(h.commits())
        .filteredOn(x -> h.estimated(x.id()))
        .extracting(GitHistory.Commit::name)
        .containsExactlyInAnyOrder("Dev", "Kim");
    assertThat(h.merges()).singleElement().satisfies(m -> assertThat(m.restored()).isTrue());
  }

  private static Contrib contrib(GitHistory h, ContribConfig cfg) {
    return Contrib.of(
        new CodeGraph(List.of(), List.of()), h, cfg, ContribAuthors.none(), null, List.of("."));
  }

  private static Contrib.Contributor find(Contrib c, String name) {
    return c.review().people().stream()
        .filter(p -> p.name().equals(name))
        .findFirst()
        .orElseThrow();
  }

  private static Contrib.Contributor person(GitHistory h, String name) {
    Contrib c =
        Contrib.of(
            new CodeGraph(List.of(), List.of()),
            h,
            ContribConfig.defaults(),
            ContribAuthors.none(),
            null,
            List.of("."));
    return c.review().people().stream()
        .filter(p -> p.name().equals(name))
        .findFirst()
        .orElseThrow();
  }

  private void init(Path dir) throws Exception {
    git(dir, null, "init", "-q", "-b", "main");
    write(dir, "A.java", "class A {\n}\n");
    commit(dir, LEAD, "init");
  }

  private void commit(Path dir, String author, String message) throws Exception {
    git(dir, author, "add", "-A");
    git(dir, author, "commit", "-q", "-m", message);
  }

  private static void write(Path dir, String file, String text) throws IOException {
    Files.writeString(dir.resolve(file), text, StandardCharsets.UTF_8);
  }

  private static String lines(String name, int n) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < n; i++) {
      sb.append("int ").append(name).append(i).append(" = ").append(i).append(";\n");
    }
    return sb.toString();
  }

  /** 커밋마다 시각을 1분씩 늘린다(같은 초에 몰리면 여러 번 머지를 시각으로 못 가른다). */
  private void git(Path dir, String author, String... args) throws Exception {
    List<String> cmd =
        new ArrayList<>(List.of("git", "-C", dir.toString(), "-c", "commit.gpgsign=false"));
    if (author != null) {
      String n = author.substring(0, author.indexOf(" <"));
      String e = author.substring(author.indexOf('<') + 1, author.length() - 1);
      cmd.addAll(List.of("-c", "user.name=" + n, "-c", "user.email=" + e));
    } else {
      // CI 처럼 전역 git 신원이 없는 곳에서도 merge --squash 가 돌게(커밋을 만들지 않아 결과엔 안 남는다)
      cmd.addAll(List.of("-c", "user.name=Tester", "-c", "user.email=tester@example.invalid"));
    }
    cmd.addAll(List.of(args));
    ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
    if (args.length > 0 && args[0].equals("commit")) {
      clock += 60;
      Map<String, String> env = pb.environment();
      env.put("GIT_AUTHOR_DATE", clock + " +0000");
      env.put("GIT_COMMITTER_DATE", clock + " +0000");
    }
    Process p = pb.start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    if (p.waitFor() != 0) {
      throw new IOException(String.join(" ", cmd) + ": " + out);
    }
  }
}
