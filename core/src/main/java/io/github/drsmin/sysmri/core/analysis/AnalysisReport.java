package io.github.drsmin.sysmri.core.analysis;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.util.List;

/**
 * 분석 한 번의 결과.
 *
 * @param graph 합친 그래프
 * @param filesSeen 루트 아래에서 본 파일 수
 * @param filesAnalyzed 어느 플러그인이든 맡은 파일 수
 * @param failures 해석에 실패한 파일(AC-1: 0 이어야 한다)
 * @param danglingEdges 없는 노드를 가리켜 버린 엣지 수(다른 플러그인 몫이거나 아직 못 푸는 참조)
 * @param skipped 일부러 읽지 않은 곳(D-157): 빌드 결과물 디렉터리 {@code 경로/}, 너무 큰 글 파일 {@code 경로 (NMB)}
 */
public record AnalysisReport(
    CodeGraph graph,
    int filesSeen,
    int filesAnalyzed,
    List<FileFailure> failures,
    int danglingEdges,
    List<String> skipped) {

  public AnalysisReport {
    failures = List.copyOf(failures);
    skipped = List.copyOf(skipped);
  }

  /** 건너뛴 곳 없는 결과. */
  public AnalysisReport(
      CodeGraph graph,
      int filesSeen,
      int filesAnalyzed,
      List<FileFailure> failures,
      int danglingEdges) {
    this(graph, filesSeen, filesAnalyzed, failures, danglingEdges, List.of());
  }
}
