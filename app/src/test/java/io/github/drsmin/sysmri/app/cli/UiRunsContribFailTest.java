package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 실행 화면: 기여도 단계가 실패(경고)해 이력 파일이 없으면, 결과서 단계가 그 없는 {@code --git-history} 로 줄줄이 실패하지 않고 {@code
 * --no-git} 으로 만들어진다(12-16 사용자 "기여도 경고 뒤 PDF 가 안 만들어짐").
 */
class UiRunsContribFailTest {

  @TempDir Path tmp;

  @Test
  void 기여도가_실패해도_결과서는_기여도_없이_만든다() throws Exception {
    Path src = Files.createDirectories(tmp.resolve("app"));
    Files.createDirectories(src.resolve(".git"));
    UiWorkspace ws = new UiWorkspace(tmp.resolve("work"));
    List<List<String>> ran = Collections.synchronizedList(new ArrayList<>());
    UiRuns.StepRunner runner =
        (step, line, started) -> {
          ran.add(step.argv());
          return "contrib".equals(step.key()) ? 1 : 0;
        };
    Map<String, Object> req = new LinkedHashMap<>();
    req.put("src", src.toString());
    req.put("formats", List.of("pdf", "xlsx"));
    try (UiRuns runs = new UiRuns(ws, runner, run -> {}, Clock.systemDefaultZone(), List.of())) {
      String id = String.valueOf(runs.submit(req).get("id"));
      Map<String, Object> job = runs.job(id);
      for (int i = 0; i < 300 && !Boolean.TRUE.equals(job.get("finished")); i++) {
        Thread.sleep(20);
        job = runs.job(id);
      }
      assertThat(job.get("state")).isEqualTo("warned");
      assertThat(String.valueOf(job.get("log"))).contains("--no-git");
    }
    List<List<String>> reports = ran.stream().filter(a -> "mri-report".equals(a.get(0))).toList();
    assertThat(reports).hasSize(2);
    assertThat(ran.stream().filter(a -> "contrib".equals(a.get(0)))).hasSize(2); // 한 번 더 시도
    for (List<String> a : reports) {
      assertThat(a).contains("--no-git").doesNotContain("--git-history");
    }
  }

  @Test
  void 기여도가_한_번_실패하면_다시_해서_이력을_쓴다() throws Exception {
    Path src = Files.createDirectories(tmp.resolve("app"));
    Files.createDirectories(src.resolve(".git"));
    UiWorkspace ws = new UiWorkspace(tmp.resolve("work"));
    List<List<String>> ran = Collections.synchronizedList(new ArrayList<>());
    int[] tries = {0};
    UiRuns.StepRunner runner =
        (step, line, started) -> {
          ran.add(step.argv());
          if (!"contrib".equals(step.key())) {
            return 0;
          }
          if (tries[0]++ == 0) {
            return 1;
          }
          int i = step.argv().indexOf("--save-history");
          Files.writeString(Path.of(step.argv().get(i + 1)), "# sysmri-git/1\n");
          return 0;
        };
    Map<String, Object> req = new LinkedHashMap<>();
    req.put("src", src.toString());
    req.put("formats", List.of("pdf"));
    try (UiRuns runs = new UiRuns(ws, runner, run -> {}, Clock.systemDefaultZone(), List.of())) {
      String id = String.valueOf(runs.submit(req).get("id"));
      Map<String, Object> job = runs.job(id);
      for (int i = 0; i < 300 && !Boolean.TRUE.equals(job.get("finished")); i++) {
        Thread.sleep(20);
        job = runs.job(id);
      }
      assertThat(job.get("state")).isEqualTo("done");
      assertThat(String.valueOf(job.get("log"))).contains("한 번 더 시도");
    }
    List<String> report =
        ran.stream().filter(a -> "mri-report".equals(a.get(0))).findFirst().orElseThrow();
    assertThat(report).contains("--git-history").doesNotContain("--no-git");
  }

  @Test
  void 이력_옵션만_바꾸고_나머지는_그대로() {
    List<String> a = List.of("mri-report", "--git-history", "h.txt", "--out", "x.pdf");
    assertThat(UiRuns.noHistory(a, "h.txt"))
        .containsExactly("mri-report", "--no-git", "--out", "x.pdf");
    assertThat(UiRuns.noHistory(a, "other.txt")).isSameAs(a);
  }
}
