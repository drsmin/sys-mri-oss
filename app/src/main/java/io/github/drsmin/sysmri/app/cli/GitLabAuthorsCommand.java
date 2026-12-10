package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.agent.TraceJson;
import io.github.drsmin.sysmri.core.contrib.GitLabAuthors;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code sysmri gitlab-authors}(D-140): 옛 GitLab API 에서 머지된 MR 을 받아, 스쿼시로 머지한 MR 의 커밋을 MR 작성자로 돌리는
 * 작성자 표 ({@code sysmri-commit-authors/1})를 만든다. 결과는 {@code contrib}·{@code mri-report}·{@code
 * server} 의 {@code --commit-authors} 로 준다. 토큰은 환경 변수로만 받고(기본 {@code GITLAB_TOKEN}, read_api 권한)
 * 화면·파일에 남기지 않는다.
 */
final class GitLabAuthorsCommand {

  private static final int PAGE = 100;
  private static final int MAX_PAGES = 500;

  private final PrintStream out;

  GitLabAuthorsCommand(PrintStream out) {
    this.out = out;
  }

  int run(Args a) throws IOException {
    String base = a.get("gitlab");
    String project = a.get("project");
    String outFile = a.get("out");
    if (base == null || project == null || outFile == null) {
      throw new CliException(
          "gitlab-authors --gitlab <https://gitlab.사내> --project <그룹/프로젝트|번호> --src <git 저장소> --out <작성자표.txt> [--token-env GITLAB_TOKEN] [--since 2024-01-01]");
    }
    String env = a.get("token-env", "GITLAB_TOKEN");
    String token = System.getenv(env);
    if (token == null || token.isBlank()) {
      throw new CliException("환경 변수 " + env + " 에 GitLab 토큰(read_api)을 넣는다");
    }
    List<Map<String, Object>> mrs = fetch(base, project, token, a.get("since", ""));
    Path repo = a.get("src") == null ? null : Path.of(a.get("src"));
    GitLabAuthors.Result r = GitLabAuthors.of(mrs, repo);
    Files.writeString(Path.of(outFile), r.text(), StandardCharsets.UTF_8);
    out.println(
        "머지된 MR "
            + r.mrs()
            + "건 · 스쿼시 "
            + r.squashed()
            + "건 · 작성자 표 "
            + r.mapped()
            + "줄 → "
            + outFile
            + (r.missed().isEmpty() ? "" : " · 커밋을 못 찾은 MR " + r.missed().size() + "건"));
    r.missed().stream().limit(10).forEach(m -> out.println("  못 찾음: " + m));
    out.println("다음: sysmri server|contrib|mri-report … --commit-authors " + outFile);
    return 0;
  }

  private static List<Map<String, Object>> fetch(
      String base, String project, String token, String since) throws IOException {
    HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    String id = URLEncoder.encode(project, StandardCharsets.UTF_8);
    List<Map<String, Object>> all = new ArrayList<>();
    for (int page = 1; page <= MAX_PAGES; page++) {
      String q =
          "state=merged&scope=all&per_page="
              + PAGE
              + "&page="
              + page
              + (since.isBlank()
                  ? ""
                  : "&updated_after=" + URLEncoder.encode(since, StandardCharsets.UTF_8));
      URI uri =
          URI.create(
              base.replaceAll("/+$", "") + "/api/v4/projects/" + id + "/merge_requests?" + q);
      HttpResponse<String> res;
      try {
        res =
            http.send(
                HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(60))
                    .header("PRIVATE-TOKEN", token)
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("GitLab 응답을 기다리다 끊겼다", e);
      }
      if (res.statusCode() != 200) {
        throw new IOException(
            "GitLab "
                + res.statusCode()
                + " ("
                + uri.getPath()
                + ") — 주소·프로젝트·토큰 권한(read_api)을 본다");
      }
      List<Object> items = TraceJson.array(TraceJson.parse(res.body()));
      items.forEach(o -> all.add(TraceJson.object(o)));
      if (items.size() < PAGE) {
        break;
      }
    }
    return all;
  }
}
