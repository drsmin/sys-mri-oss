package io.github.drsmin.sysmri.core.contrib;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ContribTest {

  private static final long DAY = 86400L;
  private static final long HEAD = 1_800_000_000L;

  private static GitHistory.Owned own(
      String name, String email, String commit, long time, int lines) {
    return new GitHistory.Owned(commit, time, name, email, lines);
  }

  private static GitHistory.Commit commit(
      String id, long time, String name, String email, String subject, GitHistory.Change... cs) {
    return new GitHistory.Commit(id, time, name, email, subject, List.of(cs));
  }

  /** 거래 둘(입금·대출), 각 묶음 파일, 공통 도우미. */
  static CodeGraph graph() {
    List<CodeNode> ns = new ArrayList<>();
    ns.add(
        new CodeNode(
            "e1",
            NodeKind.ENTRYPOINT,
            "java",
            "POST /dpst",
            "dpst/DpstController.java:10",
            Map.of()));
    ns.add(
        new CodeNode(
            "f1",
            NodeKind.FUNCTION,
            "java",
            "DpstService.save",
            "dpst/DpstService.java:5",
            Map.of()));
    ns.add(
        new CodeNode(
            "e2",
            NodeKind.ENTRYPOINT,
            "java",
            "POST /loan",
            "loan/LoanController.java:10",
            Map.of()));
    ns.add(
        new CodeNode(
            "f2",
            NodeKind.FUNCTION,
            "java",
            "LoanService.save",
            "loan/LoanService.java:5",
            Map.of()));
    ns.add(new CodeNode("u", NodeKind.FUNCTION, "java", "Util.x", "common/Util.java:3", Map.of()));
    List<CodeEdge> es =
        List.of(
            new CodeEdge("e1", "f1", EdgeKind.ROUTES_TO),
            new CodeEdge("f1", "u", EdgeKind.CALLS),
            new CodeEdge("e2", "f2", EdgeKind.ROUTES_TO),
            new CodeEdge("f2", "u", EdgeKind.CALLS));
    return new CodeGraph(ns, es);
  }

  static GitHistory history() {
    long old = HEAD - 400 * DAY;
    List<GitHistory.Commit> cs =
        List.of(
            commit(
                "c4",
                HEAD,
                "Kim",
                "kim@bank.kr",
                "대출 한도 수정",
                new GitHistory.Change("loan/LoanService.java", 3, 1)),
            commit(
                "c3",
                HEAD - 10 * DAY,
                "kim",
                "KIM@bank.kr",
                "입금 검증",
                new GitHistory.Change("dpst/DpstService.java", 5, 0)),
            commit(
                "c2",
                old,
                "Lee",
                "lee@bank.kr",
                "대출 최초",
                new GitHistory.Change("loan/LoanService.java", 400, 0),
                new GitHistory.Change("loan/LoanController.java", 100, 0)),
            commit(
                "c1",
                old - DAY,
                "dependabot[bot]",
                "bot@x",
                "bump",
                new GitHistory.Change("pom.xml", 1, 1)),
            commit("c0", old - 2 * DAY, "Park", "park@bank.kr", "코드 정리 포맷", files(30)));
    Map<String, List<GitHistory.Owned>> blame =
        Map.of(
            "dpst/DpstController.java", List.of(own("Kim", "kim@bank.kr", "c3", HEAD, 200)),
            "dpst/DpstService.java",
                List.of(
                    own("kim", "KIM@bank.kr", "c3", HEAD, 300),
                    own("Park", "park@bank.kr", "c0", old, 50)),
            "loan/LoanController.java", List.of(own("Lee", "lee@bank.kr", "c2", old, 100)),
            "loan/LoanService.java",
                List.of(
                    own("Lee", "lee@bank.kr", "c2", old, 397),
                    own("Kim", "kim@bank.kr", "c4", HEAD, 3)),
            "common/Util.java", List.of(own("Lee", "lee@bank.kr", "c2", old, 1000)));
    return new GitHistory("c4", HEAD, false, cs, blame, List.of());
  }

  private static GitHistory.Change[] files(int n) {
    GitHistory.Change[] out = new GitHistory.Change[n];
    for (int i = 0; i < n; i++) {
      out[i] = new GitHistory.Change("f" + i + ".java", 1, 1);
    }
    return out;
  }

  private static Contrib run(GitHistory h, ContribConfig cfg) {
    return Contrib.of(
        graph(), h, cfg, ContribAuthors.none(), f -> f.substring(0, f.indexOf('/')), List.of("."));
  }

  @Test
  void 같은_메일은_한_사람_봇과_포맷_커밋은_세지_않는다() {
    Contrib c = run(history(), ContribConfig.defaults());
    assertThat(c.summary().people()).isEqualTo(2); // Kim(두 이름) · Lee — 봇·포맷 커밋만 한 Park 제외
    Contrib.Person kim =
        c.people().stream().filter(p -> p.name().equalsIgnoreCase("kim")).findFirst().orElseThrow();
    assertThat(kim.identities()).isEqualTo(2);
    assertThat(kim.commits()).isEqualTo(2);
    assertThat(kim.owned()).isEqualTo(503);
    assertThat(c.summary().bulk()).isEqualTo(1);
    assertThat(c.excluded()).extracting(Contrib.Excluded::reason).allMatch(r -> r.contains("포맷"));
    assertThat(c.summary().unknownLines()).isEqualTo(50); // 포맷 커밋 줄은 주인 모름
    assertThat(c.people()).filteredOn(p -> p.name().equals("Park")).isEmpty();
  }

  @Test
  void 묶음_담당과_떠난_사람_소견() {
    Contrib c = run(history(), ContribConfig.defaults());
    // 공통 Util 은 두 묶음 모두 닿지만 묶음이 둘뿐이라 남는다(셋 이상일 때만 공통으로 뺀다)
    Contrib.Unit loan =
        c.groups().stream().filter(u -> u.name().equals("loan")).findFirst().orElseThrow();
    assertThat(loan.top().name()).isEqualTo("Lee");
    assertThat(loan.top().active()).isFalse();
    assertThat(loan.busFactor()).isEqualTo(1);
    assertThat(c.findings())
        .extracting(f -> f.rule().id() + " " + f.target())
        .contains("knowledge.gone 업무 묶음 loan");
    assertThat(c.transactions())
        .extracting(Contrib.Unit::name)
        .contains("POST /dpst", "POST /loan");
  }

  @Test
  void 시스템_버스_팩터_1_이면_묶음별_한사람_소견은_내지_않는다() {
    GitHistory one =
        new GitHistory(
            "c1",
            HEAD,
            false,
            List.of(
                commit(
                    "c1",
                    HEAD,
                    "Solo",
                    "solo@x",
                    "init",
                    new GitHistory.Change("dpst/DpstService.java", 900, 0))),
            Map.of(
                "dpst/DpstService.java", List.of(own("Solo", "solo@x", "c1", HEAD, 900)),
                "loan/LoanService.java", List.of(own("Solo", "solo@x", "c1", HEAD, 900))),
            List.of());
    Contrib c = run(one, ContribConfig.defaults());
    assertThat(c.summary().busFactor()).isEqualTo(1);
    assertThat(c.findings()).extracting(f -> f.rule()).contains(ContribRule.KNOWLEDGE_SYSTEM);
    assertThat(c.findings()).extracting(f -> f.rule()).doesNotContain(ContribRule.KNOWLEDGE_SINGLE);
    assertThat(c.findings().get(0).level()).isEqualTo("높음");
  }

  @Test
  void 익명이면_개발자_A_B() {
    Contrib c = run(history(), ContribConfig.defaults().with("anonymize", "true"));
    assertThat(c.people()).extracting(Contrib.Person::name).containsExactly("개발자 A", "개발자 B");
    assertThat(c.findings()).allSatisfy(f -> assertThat(f.evidence()).doesNotContain("Lee", "Kim"));
  }

  @Test
  void 별칭_표가_다른_메일을_잇는다() {
    ContribAuthors a =
        ContribAuthors.read("# sysmri-authors/1\nlee@bank.kr = 이영희\nkim@bank.kr = 이영희\n", "a.txt");
    Contrib c = Contrib.of(graph(), history(), ContribConfig.defaults(), a, f -> "x", List.of("."));
    assertThat(c.people()).extracting(Contrib.Person::name).containsExactly("이영희");
    assertThatThrownBy(() -> ContribAuthors.read("# sysmri-authors/1\nfoo\n", "a.txt"))
        .hasMessageContaining("a.txt:2");
  }

  @Test
  void 사람별_기여_요약은_기간_안_커밋만_세고_남은_줄을_붙인다() {
    Contrib all = run(history(), ContribConfig.defaults());
    Contrib.Review r = all.review();
    assertThat(r.whole()).isTrue();
    // Park 은 포맷 커밋만 했으니 기여 요약에서 빠진다
    assertThat(r.people()).extracting(Contrib.Contributor::name).containsExactly("Kim", "Lee");
    Contrib.Contributor kim = r.people().get(0);
    assertThat(kim.commits()).isEqualTo(2);
    assertThat(kim.added()).isEqualTo(8);
    assertThat(kim.transactions()).isEqualTo(2);
    assertThat(kim.groups().get(0)).startsWith("dpst"); // 5줄 대 4줄
    assertThat(kim.survival()).isEqualTo(1.0); // 상한 100%
    assertThat(r.identities()).filteredOn(i -> i.person().equals("Kim")).hasSize(2);
    assertThat(ContribMaps.reviewRows(all)).hasSize(2);

    java.time.LocalDate head = java.time.LocalDate.parse(ContribRun.date(HEAD));
    Contrib recent =
        Contrib.of(
            graph(),
            history(),
            ContribConfig.defaults(),
            ContribAuthors.none(),
            new Contrib.Scope(
                f -> f.substring(0, f.indexOf('/')),
                List.of("."),
                new ContribPeriod(head.minusDays(5), null)));
    assertThat(recent.review().whole()).isFalse();
    assertThat(recent.review().people())
        .extracting(Contrib.Contributor::name)
        .containsExactly("Kim");
    Contrib.Contributor k = recent.review().people().get(0);
    assertThat(k.commits()).isEqualTo(1);
    assertThat(k.added()).isEqualTo(3);
    assertThat(k.deleted()).isEqualTo(1);
    // 지식 분포(사람·소견)는 기간과 무관하게 같다
    assertThat(recent.people()).isEqualTo(all.people());
    assertThat(recent.findings()).isEqualTo(all.findings());
  }

  @Test
  void 기간_글과_그_자리_별칭() {
    assertThat(ContribPeriod.parse("2026-01-01~2026-06-30").label("", ""))
        .isEqualTo("2026-01-01 ~ 2026-06-30");
    assertThat(ContribPeriod.parse("~2026-06-30").from()).isNull();
    assertThat(ContribPeriod.parse("").all()).isTrue();
    assertThatThrownBy(() -> ContribPeriod.parse("2026-06-30~2026-01-01"))
        .hasMessageContaining("앞이다");
    assertThatThrownBy(() -> ContribPeriod.parse("2026/01/01~")).hasMessageContaining("yyyy-MM-dd");
    ContribInput in =
        new ContribInput(history(), ContribAuthors.none(), false)
            .withAliases(ContribAuthors.lines("lee@bank.kr = 김철수\nkim@bank.kr = 김철수"));
    Contrib c =
        Contrib.of(
            graph(), in.history(), ContribConfig.defaults(), in.authors(), f -> "x", List.of("."));
    assertThat(c.review().people()).extracting(Contrib.Contributor::name).containsExactly("김철수");
    // 대표 이름이 이미 있는 사람의 git 이름이면 그 사람에 합친다
    Contrib merged =
        Contrib.of(
            graph(),
            history(),
            ContribConfig.defaults(),
            ContribAuthors.lines("lee@bank.kr = Kim"),
            f -> "x",
            List.of("."));
    assertThat(merged.review().people())
        .extracting(Contrib.Contributor::name)
        .containsExactly("Kim");
    assertThat(merged.review().people().get(0).commits()).isEqualTo(3);
    assertThat(ContribReview.test("src/test/java/a/ATest.java")).isTrue();
    assertThat(ContribReview.test("web/src/a.spec.ts")).isTrue();
    assertThat(ContribReview.test("src/main/java/a/Testimony.java")).isFalse();
  }

  @Test
  void 글_파일로_쓰고_읽으면_같다() {
    GitHistory h = history();
    GitHistory back = GitHistory.read(h.write(), "h.txt");
    assertThat(back.write()).isEqualTo(h.write());
    assertThat(back.commits()).hasSize(5);
    assertThatThrownBy(() -> GitHistory.read("C\tx\n", "h.txt")).hasMessageContaining("h.txt:1");
  }

  @Test
  void git_log_와_blame_출력을_읽는다() {
    String log =
        "\u001eabc\u001f100\u001fKim\u001fkim@x\u001f첫 커밋\n\n3\t1\tsrc/A.java\n-\t-\tsrc/b.png\n5\t0\tother/B.java\n";
    List<GitHistory.Commit> cs = GitHistory.parseLog(log, "src/");
    assertThat(cs).hasSize(1);
    assertThat(cs.get(0).changes())
        .extracting(GitHistory.Change::path)
        .containsExactly("A.java", "b.png");
    String sha = "a".repeat(40);
    String blame =
        sha
            + " 1 1 2\nauthor Kim\nauthor-mail <kim@x>\nauthor-time 100\nfilename A.java\n\tline1\n"
            + sha
            + " 2 2\n\tline2\n";
    assertThat(GitHistory.parseBlame(blame))
        .containsExactly(new GitHistory.Owned(sha, 100, "Kim", "kim@x", 2));
  }

  @Test
  void 실제_git_저장소에서_모은다(@TempDir Path dir) throws Exception {
    git(dir, null, "init", "-q", "-b", "main");
    Path src = dir.resolve("app/src");
    Files.createDirectories(src);
    Files.writeString(
        src.resolve("A.java"), "class A {\n  int a;\n  int b;\n}\n", StandardCharsets.UTF_8);
    git(dir, "Kim <kim@x>", "add", ".");
    git(dir, "Kim <kim@x>", "commit", "-q", "-m", "A");
    Files.writeString(
        src.resolve("A.java"), "class A {\n  int a;\n  int c;\n}\n", StandardCharsets.UTF_8);
    git(dir, "Lee <lee@x>", "commit", "-q", "-am", "c");
    GitHistory h = GitRunner.collect(dir.resolve("app"), ContribConfig.defaults());
    assertThat(h.commits()).hasSize(2);
    assertThat(h.commits().get(0).changes())
        .extracting(GitHistory.Change::path)
        .containsExactly("src/A.java");
    assertThat(h.blame().get("src/A.java"))
        .extracting(GitHistory.Owned::name, GitHistory.Owned::lines)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple("Kim", 3),
            org.assertj.core.groups.Tuple.tuple("Lee", 1));
  }

  /** GitLab 옛 판 "스쿼시해서 머지": Dev 가 짠 커밋 둘을 Lead 가 스쿼시 커밋(작성자 Lead) + 머지 커밋으로 넣는다. */
  private static String squashRepo(Path dir, boolean keepMrRef) throws Exception {
    String lead = "Lead <lead@x>";
    String dev = "Dev <dev@x>";
    git(dir, null, "init", "-q", "-b", "main");
    Files.writeString(dir.resolve("A.java"), "class A {\n}\n", StandardCharsets.UTF_8);
    git(dir, lead, "add", ".");
    git(dir, lead, "commit", "-q", "-m", "init");
    git(dir, null, "checkout", "-q", "-b", "dev");
    Files.writeString(
        dir.resolve("B.java"), "class B {\n  int a;\n  int b;\n}\n", StandardCharsets.UTF_8);
    git(dir, dev, "add", ".");
    git(dir, dev, "commit", "-q", "-m", "B 추가");
    Files.writeString(dir.resolve("A.java"), "class A {\n  int x;\n}\n", StandardCharsets.UTF_8);
    git(dir, dev, "commit", "-q", "-am", "A 고침");
    git(dir, null, "checkout", "-q", "-b", "side", "main");
    git(dir, lead, "merge", "-q", "--squash", "dev");
    git(dir, lead, "commit", "-q", "-m", "B 기능");
    git(dir, null, "checkout", "-q", "main");
    git(
        dir,
        lead,
        "merge",
        "-q",
        "--no-ff",
        "side",
        "-m",
        "Merge branch 'dev' into 'main'\n\nSee merge request g/p!1");
    if (keepMrRef) {
      git(dir, null, "update-ref", "refs/merge-requests/1/head", "dev");
    }
    String squash =
        new String(
                new ProcessBuilder("git", "-C", dir.toString(), "rev-parse", "side")
                    .start()
                    .getInputStream()
                    .readAllBytes(),
                StandardCharsets.UTF_8)
            .strip();
    git(dir, null, "branch", "-q", "-D", "dev", "side");
    return squash;
  }

  @Test
  void MR_스쿼시_커밋은_원래_커밋에서_실제_작성자를_되살린다(@TempDir Path dir) throws Exception {
    String squash = squashRepo(dir, true);
    GitHistory h = GitRunner.collect(dir, ContribConfig.defaults());
    assertThat(h.commits())
        .extracting(GitHistory.Commit::name)
        .containsExactlyInAnyOrder("Dev", "Dev", "Lead");
    assertThat(h.commits()).extracting(GitHistory.Commit::id).doesNotContain(squash);
    assertThat(h.blame().get("B.java")).extracting(GitHistory.Owned::name).containsOnly("Dev");
    assertThat(h.merges())
        .singleElement()
        .satisfies(
            m -> {
              assertThat(m.name()).isEqualTo("Lead");
              assertThat(m.squashed()).isTrue();
              assertThat(m.restored()).isTrue();
            });
    assertThat(String.join(" ", h.notes())).contains("되살렸다");
    Contrib c =
        Contrib.of(
            new CodeGraph(List.of(), List.of()),
            h,
            ContribConfig.defaults(),
            ContribAuthors.none(),
            null,
            List.of("."));
    Contrib.Contributor lead =
        c.review().people().stream().filter(p -> p.name().equals("Lead")).findFirst().orElseThrow();
    assertThat(lead.merges()).isEqualTo(1);
    // 글 파일로 쓰고 읽어도 머지가 남는다
    assertThat(GitHistory.read(h.write(), "h.txt").merges()).isEqualTo(h.merges());
  }

  @Test
  void 원래_커밋이_없으면_알리고_작성자_표로_바로잡는다(@TempDir Path dir) throws Exception {
    String squash = squashRepo(dir, false);
    GitHistory h = GitRunner.collect(dir, ContribConfig.defaults());
    assertThat(h.blame().get("B.java")).extracting(GitHistory.Owned::name).containsOnly("Lead");
    assertThat(String.join(" ", h.notes()))
        .contains("스쿼시로 작성자가 머지한 사람으로 바뀐 것으로")
        .contains("gitlab-authors");
    CommitAuthors map =
        CommitAuthors.read(
            "# sysmri-commit-authors/1\n" + squash.substring(0, 10) + " = Dev <dev@x>\n", "a.txt");
    GitHistory fixed = map.apply(h);
    assertThat(fixed.blame().get("B.java")).extracting(GitHistory.Owned::name).containsOnly("Dev");
    assertThat(fixed.commits())
        .filteredOn(x -> x.id().equals(squash))
        .extracting(GitHistory.Commit::name)
        .containsExactly("Dev");
    assertThatThrownBy(() -> CommitAuthors.read("# sysmri-commit-authors/1\nxyz = a\n", "a.txt"))
        .hasMessageContaining("a.txt:2");
  }

  @Test
  void GitLab_MR_목록에서_스쿼시_MR_만_작성자_표로() throws Exception {
    List<Map<String, Object>> mrs =
        List.of(
            Map.of(
                "iid",
                7L,
                "title",
                "대출 한도",
                "squash",
                true,
                "squash_commit_sha",
                "abcdef1234567",
                "author",
                Map.of("name", "김개발", "username", "kimdev")),
            Map.of("iid", 8L, "title", "그냥 머지", "squash", false, "author", Map.of("name", "이개발")));
    GitLabAuthors.Result r = GitLabAuthors.of(mrs, null);
    assertThat(r.squashed()).isEqualTo(1);
    assertThat(r.mapped()).isEqualTo(1);
    CommitAuthors back = CommitAuthors.read(r.text(), "t");
    assertThat(back.find("abcdef1234567890")).containsExactly("김개발", "kimdev@gitlab");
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
