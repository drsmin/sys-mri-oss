package io.github.drsmin.sysmri.core.revision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** D-130: 브랜치·태그·커밋을 골라 원본 작업 트리를 건드리지 않고 꺼내 분석해 같은 저장소에 스냅샷으로 둔다. */
class RevisionJobsTest {

  @TempDir Path tmp;

  @Test
  void 브랜치를_골라_따로_꺼내_분석하고_원본은_그대로다() throws Exception {
    Path repo = repo();
    Path src = repo.resolve("app");
    String statusBefore = git(repo, "status", "--porcelain");
    GitRevisions.Repo r = GitRevisions.open(src);
    assertThat(r.prefix()).isEqualTo("app/");
    assertThat(r.headRef()).isEqualTo("main");

    List<GitRevisions.Ref> refs = GitRevisions.refs(r);
    assertThat(refs)
        .extracting(GitRevisions.Ref::kind, GitRevisions.Ref::name)
        .contains(
            org.assertj.core.groups.Tuple.tuple("branch", "main"),
            org.assertj.core.groups.Tuple.tuple("branch", "feature/loan"),
            org.assertj.core.groups.Tuple.tuple("tag", "v1"));
    String featureSha = git(repo, "rev-parse", "feature/loan").strip();
    // 주석 달린 태그도 커밋을 가리킨다
    String mainSha = git(repo, "rev-parse", "main").strip();
    assertThat(refs.stream().filter(x -> x.name().equals("v1")).findFirst().orElseThrow().sha())
        .isEqualTo(mainSha);

    RevisionJobs jobs =
        new RevisionJobs(RevisionJobsTest::files, tmp.resolve("w"), 2, Clock.systemUTC());
    try (GraphStore store = GraphStores.open("mem:" + tmp.resolve("store"))) {
      store.save(new SnapshotRef("bank", "s1"), files(src));
      SnapshotContext ctx =
          new SnapshotContext(store, new SnapshotRef("bank", "s1"), files(src), src);
      SnapshotSystems systems = SnapshotSystems.single(ctx);
      AtomicReference<String> opened = new AtomicReference<>();
      RevisionJobs.Job job =
          jobs.submit(
              ctx,
              "feature/loan",
              false,
              "kim",
              (j, ref) ->
                  opened.set(
                      systems.addSnapshot(
                          "bank", ref.snapshotId(), j.revision().label(), j.root())));
      String snap = "git-feature_loan-" + featureSha.substring(0, 8);
      assertThat(job.snapshot()).isEqualTo(snap);
      waitDone(job);
      assertThat(job.state()).as(String.valueOf(job.message())).isEqualTo(RevisionJobs.State.DONE);
      assertThat(job.toMap()).containsEntry("by", "kim").containsEntry("nodes", 2);

      // 같은 저장소에 스냅샷으로, 꺼낸 폴더는 원문 보기용으로 남는다
      CodeGraph saved = store.load(new SnapshotRef("bank", snap)).orElseThrow();
      assertThat(saved.nodes().values())
          .extracting(CodeNode::name)
          .containsExactlyInAnyOrder("A.java", "Loan.java");
      assertThat(job.root()).isNotNull();
      assertThat(job.root().resolve("Loan.java")).exists();
      assertThat(job.root().getParent().getParent().getParent()).isEqualTo(jobs.workDir());

      // 원본: 브랜치·작업 트리 상태·worktree 목록 그대로, 브랜치 파일은 생기지 않았다
      assertThat(git(repo, "status", "--porcelain")).isEqualTo(statusBefore);
      assertThat(git(repo, "symbolic-ref", "--short", "HEAD").strip()).isEqualTo("main");
      assertThat(git(repo, "worktree", "list").lines()).hasSize(1);
      assertThat(src.resolve("Loan.java")).doesNotExist();

      // 서버가 그 스냅샷을 <시스템>@<스냅샷> 으로 골라 연다
      assertThat(opened.get()).isEqualTo("bank@" + snap);
      assertThat(systems.has(opened.get())).isTrue();
      SnapshotContext branch = systems.get(opened.get());
      assertThat(branch.ref()).isEqualTo(new SnapshotRef("bank", snap));
      assertThat(branch.graph().nodes()).hasSize(2);
      assertThat(branch.sourceRoot()).isEqualTo(job.root());
      assertThat(systems.describe(opened.get()))
          .containsEntry("label", "feature/loan (bank)")
          .containsEntry("base", "bank");
      assertThat(SnapshotSystems.baseOf(opened.get())).isEqualTo("bank");

      reuseForceShaKeep(jobs, ctx, job, snap, mainSha);
    } finally {
      jobs.close();
    }
  }

  /** 같은 커밋 재사용·force·커밋 해시·서버 재시작 뒤 주소로 열기·keep 개만 남기기. */
  private static void reuseForceShaKeep(
      RevisionJobs jobs, SnapshotContext ctx, RevisionJobs.Job job, String snap, String mainSha)
      throws Exception {
    // 같은 커밋은 다시 돌리지 않는다(force 면 다시)
    RevisionJobs.Job again = jobs.submit(ctx, "feature/loan", false, null, (j, ref) -> {});
    assertThat(again.state()).isEqualTo(RevisionJobs.State.DONE);
    assertThat(again.toMap()).containsEntry("reused", true);
    assertThat(again.root()).isEqualTo(job.root());
    RevisionJobs.Job forced = jobs.submit(ctx, "feature/loan", true, null, (j, ref) -> {});
    waitDone(forced);
    assertThat(forced.toMap()).containsEntry("reused", false).containsEntry("state", "done");

    // 커밋 해시로도, 저장해 둔 스냅샷은 서버를 다시 띄워도 주소로 연다
    RevisionJobs.Job bySha = jobs.submit(ctx, mainSha.substring(0, 9), false, null, (j, ref) -> {});
    waitDone(bySha);
    assertThat(bySha.snapshot()).isEqualTo("git-" + mainSha.substring(0, 8));
    SnapshotSystems fresh = SnapshotSystems.single(ctx);
    assertThat(fresh.has("bank@" + snap)).isTrue();
    assertThat(fresh.has("bank@git-nope")).isFalse();
    assertThat(fresh.has("other@" + snap)).isFalse();
    assertThat(fresh.snapshotIds()).containsExactly("bank@" + snap);

    // 꺼낸 폴더는 keep(2)개만 남는다
    assertThat(job.root()).isNull();
    Path work = jobs.workDir();
    jobs.close();
    assertThat(work).doesNotExist();
  }

  @Test
  void 목록에_없는_이름이나_옵션_모양은_git_에_닿지_않는다() throws Exception {
    Path repo = repo();
    GitRevisions.Repo r = GitRevisions.open(repo);
    List<GitRevisions.Ref> refs = GitRevisions.refs(r);
    assertThatThrownBy(() -> GitRevisions.resolve(r, refs, "--upload-pack=touch /tmp/x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("목록에 없는");
    assertThatThrownBy(() -> GitRevisions.resolve(r, refs, "main~1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> GitRevisions.resolve(r, refs, "deadbeefdeadbeef"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("커밋이 없다");
    assertThatThrownBy(() -> GitRevisions.resolve(r, refs, " "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(GitRevisions.resolve(r, refs, "refs/heads/main").kind()).isEqualTo("branch");
    assertThat(GitRevisions.resolve(r, refs, "v1").kind()).isEqualTo("tag");
    assertThatThrownBy(() -> GitRevisions.checkout(r, "-x", tmp.resolve("t"), tmp.resolve("i")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> GitRevisions.open(tmp.resolve("store-none")))
        .isInstanceOf(IOException.class);
    Path plain = Files.createDirectories(tmp.resolve("plain"));
    assertThatThrownBy(() -> GitRevisions.open(plain))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("git 저장소가 아니다");
  }

  @Test
  void 원격_HEAD_는_빼고_주석_태그는_커밋을_보인다() {
    assertThat(GitRevisions.parseRef("refs/remotes/origin/HEAD\0a\0\0" + "1\0\0s")).isNull();
    GitRevisions.Ref t =
        GitRevisions.parseRef("refs/tags/v2\0tagobj\0commit1\0\0" + "1700000000\0제목");
    assertThat(t.sha()).isEqualTo("commit1");
    assertThat(t.time()).isEqualTo(1_700_000_000L);
    assertThat(GitRevisions.parseRef("refs/notes/x\0a\0\0" + "1\0\0s")).isNull();
    assertThat(
            RevisionJobs.snapshotId(
                new GitRevisions.Resolved("x", "한글/브랜치", "branch", "0123456789ab")))
        .isEqualTo("git-______-01234567");
  }

  private static void waitDone(RevisionJobs.Job j) throws InterruptedException {
    for (int i = 0; i < 300 && !Boolean.TRUE.equals(j.toMap().get("finished")); i++) {
      Thread.sleep(50);
    }
  }

  /** 가짜 분석기: 원문 폴더의 파일 하나 = 노드 하나(이름순). */
  private static CodeGraph files(Path root) throws IOException {
    List<CodeNode> ns = new ArrayList<>();
    try (Stream<Path> s = Files.list(root)) {
      for (Path p : s.sorted().toList()) {
        String n = p.getFileName().toString();
        ns.add(new CodeNode("f:" + n, NodeKind.TYPE, "java", n, n + ":1", Map.of()));
      }
    }
    return new CodeGraph(ns, List.of());
  }

  /** main(A.java) · feature/loan(+Loan.java) · 주석 태그 v1 · 작업 트리에 고치다 만 파일. */
  private Path repo() throws IOException, InterruptedException {
    Path repo = Files.createDirectories(tmp.resolve("repo"));
    git(repo, "init", "-q", "-b", "main");
    Files.createDirectories(repo.resolve("app"));
    Files.writeString(repo.resolve("app/A.java"), "class A {}\n");
    git(repo, "add", ".");
    git(repo, "commit", "-q", "-m", "A");
    git(repo, "tag", "-a", "v1", "-m", "첫 판");
    git(repo, "checkout", "-q", "-b", "feature/loan");
    Files.writeString(repo.resolve("app/Loan.java"), "class Loan {}\n");
    git(repo, "add", ".");
    git(repo, "commit", "-q", "-m", "대출");
    git(repo, "checkout", "-q", "main");
    Files.writeString(repo.resolve("app/A.java"), "class A { int dirty; }\n");
    return repo;
  }

  private static String git(Path dir, String... args) throws IOException, InterruptedException {
    List<String> cmd =
        new ArrayList<>(
            List.of(
                "git",
                "-C",
                dir.toString(),
                "-c",
                "commit.gpgsign=false",
                "-c",
                "tag.gpgsign=false",
                "-c",
                "user.name=Kim",
                "-c",
                "user.email=kim@x"));
    cmd.addAll(List.of(args));
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    if (p.waitFor() != 0) {
      throw new IOException(String.join(" ", cmd) + ": " + out);
    }
    return out;
  }
}
