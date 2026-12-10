package io.github.drsmin.sysmri.app.server;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-64(D-130): 웹에서 브랜치를 골라 분석한다. {@code --branch-analysis} 로 켰을 때만, 같은 출처 머리가 있어야 맡기고, 끝나면 같은 저장소에
 * {@code git-<이름>-<커밋>} 스냅샷이 생겨 시스템 고르개({@code <시스템>@<스냅샷>})로 열고 스냅샷 비교로 견준다. 원본 작업 트리는 그대로다.
 */
class BranchAnalysisServerTest {

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @TempDir Path tmp;

  @Test
  @SuppressWarnings("unchecked")
  void AC64_브랜치를_골라_분석하고_스냅샷으로_열고_견준다() throws Exception {
    Path repo = repo();
    String status = git(repo, "status", "--porcelain");
    int port = freePort();
    CliHarness cli = CliHarness.withInput("");
    Thread t =
        new Thread(
            () ->
                cli.run(
                    "serve",
                    "--web",
                    "--src",
                    repo.toString(),
                    "--branch-analysis",
                    "--branch-workdir",
                    tmp.resolve("work").toString(),
                    "--port",
                    "" + port));
    t.start();
    URI web = waitFor(cli, Pattern.compile("sysmri serve: (http://127\\.0\\.0\\.1:\\d+/)"));
    assertThat(web).as(cli.err()).isNotNull();
    assertThat(cli.err()).contains("브랜치 분석 켜짐(D-130)");
    try {
      Map<String, Object> list = json(get(web, "api/revisions"));
      assertThat(list).containsEntry("enabled", true).containsEntry("available", true);
      assertThat((Map<String, Object>) list.get("repo")).containsEntry("headRef", "main");
      List<Map<String, Object>> refs = (List<Map<String, Object>>) list.get("refs");
      assertThat(refs).extracting(r -> r.get("name")).contains("main", "feature/loan");

      // 같은 출처 머리가 없으면 거절, 목록에 없는 값은 400(git 에 닿지 않는다)
      assertThat(post(web, "{\"rev\":\"feature/loan\"}", false).statusCode()).isEqualTo(403);
      HttpResponse<String> bad = post(web, "{\"rev\":\"--output=/tmp/x\"}", true);
      assertThat(bad.statusCode()).isEqualTo(400);
      assertThat(bad.body()).contains("목록에 없는");

      HttpResponse<String> ok = post(web, "{\"rev\":\"feature/loan\"}", true);
      assertThat(ok.statusCode()).as(ok.body()).isEqualTo(202);
      Map<String, Object> job =
          (Map<String, Object>) ((Map<String, Object>) Json.parse(ok.body())).get("job");
      String snap = (String) job.get("snapshot");
      assertThat(snap).startsWith("git-feature_loan-");
      Map<String, Object> done = waitJob(web, (String) job.get("id"));
      assertThat(done).as(done.toString()).containsEntry("state", "done");
      String open = (String) done.get("open");
      assertThat(open).isEqualTo("default@" + snap);

      // 원본 작업 트리 그대로(고치다 만 파일도 그대로), 꺼낸 폴더는 --branch-workdir 아래
      assertThat(git(repo, "status", "--porcelain")).isEqualTo(status);
      assertThat(repo.resolve("src/bank/LoanService.java")).doesNotExist();

      // 시스템 고르개에 오르고, 그 스냅샷으로 열면 브랜치에만 있는 클래스가 보인다
      List<Map<String, Object>> systems =
          (List<Map<String, Object>>) json(get(web, "api/systems")).get("systems");
      assertThat(systems).extracting(r -> r.get("id")).contains("default", open);
      Map<String, Object> st = json(get(web, "api/status?system=" + open));
      assertThat(st).containsEntry("snapshot", snap).containsEntry("sourceAvailable", true);
      assertThat(get(web, "api/search?text=LoanService&system=" + open).body())
          .contains("LoanService");
      assertThat(get(web, "api/search?text=LoanService").body()).doesNotContain("LoanService.java");

      assertThat(json(get(web, "api/snapshots")).toString()).contains(snap);
      Map<String, Object> diff = json(get(web, "api/snapshot-diff?base=latest&head=" + snap));
      assertThat(diff).containsEntry("available", true).containsEntry("same", false);
      assertThat(((Map<String, Object>) diff.get("nodes")).get("added")).isNotEqualTo(0);

      Map<String, Object> again =
          (Map<String, Object>)
              ((Map<String, Object>)
                      Json.parse(post(web, "{\"rev\":\"feature/loan\"}", true).body()))
                  .get("job");
      assertThat(again).containsEntry("reused", true).containsEntry("state", "done");
      assertThat(json(get(web, "api/revisions")).toString()).contains("snapshot=" + snap);
    } finally {
      t.interrupt();
      t.join(20_000);
    }
    assertThat(t.isAlive()).isFalse();
    assertThat(tmp.resolve("work")).isEmptyDirectory();
  }

  @Test
  void 켜지_않으면_git_을_부르지_않고_맡기기도_거절한다() throws Exception {
    Path repo = repo();
    int port = freePort();
    CliHarness cli = CliHarness.withInput("");
    Thread t =
        new Thread(() -> cli.run("serve", "--web", "--src", repo.toString(), "--port", "" + port));
    t.start();
    URI web = waitFor(cli, Pattern.compile("sysmri serve: (http://127\\.0\\.0\\.1:\\d+/)"));
    assertThat(web).as(cli.err()).isNotNull();
    try {
      Map<String, Object> list = json(get(web, "api/revisions"));
      assertThat(list).containsEntry("enabled", false).doesNotContainKey("refs");
      assertThat((String) list.get("hint")).contains("--branch-analysis");
      HttpResponse<String> r = post(web, "{\"rev\":\"main\"}", true);
      assertThat(r.statusCode()).isEqualTo(403);
      assertThat(r.body()).contains("꺼져 있다");
    } finally {
      t.interrupt();
      t.join(20_000);
    }
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("serve", "--web", "--src", repo.toString(), "--branch-keep", "2")).isNotZero();
    assertThat(h.err()).contains("--branch-analysis 와 함께");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> waitJob(URI web, String id) throws Exception {
    for (int i = 0; i < 600; i++) {
      List<Map<String, Object>> jobs =
          (List<Map<String, Object>>) json(get(web, "api/revision-jobs")).get("jobs");
      for (Map<String, Object> j : jobs) {
        if (id.equals(j.get("id")) && Boolean.TRUE.equals(j.get("finished"))) {
          return j;
        }
      }
      Thread.sleep(100);
    }
    throw new AssertionError("작업이 끝나지 않았다: " + id);
  }

  /** main: 계좌 서비스 · feature/loan: 대출 서비스를 더함 · 작업 트리에 고치다 만 파일. */
  private Path repo() throws IOException, InterruptedException {
    Path repo = Files.createDirectories(tmp.resolve("repo"));
    git(repo, "init", "-q", "-b", "main");
    Path pkg = Files.createDirectories(repo.resolve("src/bank"));
    Files.writeString(
        pkg.resolve("AccountService.java"),
        "package bank;\n\npublic class AccountService {\n  public int balance() { return 1; }\n}\n");
    git(repo, "add", ".");
    git(repo, "commit", "-q", "-m", "계좌");
    git(repo, "checkout", "-q", "-b", "feature/loan");
    Files.writeString(
        pkg.resolve("LoanService.java"),
        "package bank;\n\npublic class LoanService {\n"
            + "  private final AccountService a = new AccountService();\n"
            + "  public int limit() { return a.balance() * 10; }\n}\n");
    git(repo, "add", ".");
    git(repo, "commit", "-q", "-m", "대출");
    git(repo, "checkout", "-q", "main");
    Files.writeString(pkg.resolve("Draft.txt"), "고치다 만 파일\n");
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

  private static HttpResponse<String> get(URI web, String path) throws Exception {
    return HTTP.send(
        HttpRequest.newBuilder(web.resolve(path)).GET().build(),
        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private static HttpResponse<String> post(URI web, String body, boolean writeHeader)
      throws Exception {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(web.resolve("api/revisions"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    if (writeHeader) {
      b.header("X-Sysmri-Write", "1");
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(HttpResponse<String> r) {
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return (Map<String, Object>) Json.parse(r.body());
  }

  private static int freePort() throws Exception {
    try (ServerSocket s = new ServerSocket(0)) {
      return s.getLocalPort();
    }
  }

  private static URI waitFor(CliHarness h, Pattern p) throws InterruptedException {
    for (int i = 0; i < 900; i++) {
      Matcher m = p.matcher(h.err());
      if (m.find()) {
        return URI.create(m.group(1));
      }
      Thread.sleep(100);
    }
    return null;
  }
}
