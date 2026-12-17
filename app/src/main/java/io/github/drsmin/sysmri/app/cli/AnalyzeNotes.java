package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.analysis.AnalysisReport;
import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 분석이 일부러 건너뛴 곳·메모리 부족 알림(D-157). */
final class AnalyzeNotes {

  /** 건너뛴 곳 알림. */
  static final String SKIPPED_NOTE =
      "빌드 결과물 폴더(build·target·out·dist)와 48MB 넘는 글 파일은 읽지 않았다. 폴더까지 보려면 --include-build-dirs";

  /** 메모리 부족 안내. */
  static final String MEMORY_HINT =
      "메모리가 부족했다. 힙을 늘려 다시 돌린다: 윈도우 set SYSMRI_JAVA_OPTS=-Xmx4g, 리눅스 SYSMRI_JAVA_OPTS=-Xmx4g ./sysmri.sh";

  private static final int SHOWN = 10;

  private AnalyzeNotes() {}

  /** 분석하고 건너뛴 곳을 알린다. */
  static AnalysisReport analyze(Path root, boolean buildDirs, PrintStream err) throws IOException {
    ProjectAnalyzer analyzer = ProjectAnalyzer.installed();
    AnalysisReport r = (buildDirs ? analyzer.withBuildDirs() : analyzer).analyze(root);
    print(r, err);
    return r;
  }

  /** 진행 줄로(표준 오류). */
  static void print(AnalysisReport r, PrintStream err) {
    if (!r.skipped().isEmpty()) {
      List<String> s = r.skipped();
      String shown = String.join(", ", s.size() <= SHOWN ? s : s.subList(0, SHOWN));
      err.println("알림: 건너뛴 곳 " + s.size() + "개 — " + shown);
      err.println("알림: " + SKIPPED_NOTE);
    }
    if (outOfMemory(r)) {
      err.println("memory: " + MEMORY_HINT);
    }
  }

  /** analyze 결과 칸으로. */
  static void put(AnalysisReport r, Map<String, Object> m) {
    if (!r.skipped().isEmpty()) {
      m.put("skipped", r.skipped());
      m.put("skippedNote", SKIPPED_NOTE);
    }
    if (outOfMemory(r)) {
      m.put("memory", MEMORY_HINT);
    }
  }

  private static boolean outOfMemory(AnalysisReport r) {
    return r.failures().stream().anyMatch(f -> f.reason().contains("OutOfMemoryError"));
  }
}
