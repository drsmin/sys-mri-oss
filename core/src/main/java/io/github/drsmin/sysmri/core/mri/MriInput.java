package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 결과서 입력: 이미 계산된 분석 결과들(D-063). CLI 는 그래프에서 바로, 웹은 스냅샷({@code SnapshotReports.mri})에서 같은 값을 채운다 —
 * 결과서는 새 분석을 하지 않는다.
 *
 * @param graph 코드 그래프
 * @param patterns 거래 패턴 분류(D-021)
 * @param stack 기술 스택(D-022)
 * @param difficulty 현대화 난이도(D-025)
 * @param crud CRUD 매트릭스(D-024)
 * @param meta 표지 머리 정보(시스템·스냅샷·원문 루트·작성 기관 등, 순서 유지)
 * @param previous 같은 시스템의 지난 분석(D-074). 같은 규칙·가중치·목록으로 다시 계산한 것이어야 비교가 뜻이 있다. 없으면 null
 * @param previousDigest 지난 분석 대신 지난 결과서의 요지(D-075). {@code previous} 와 함께 주지 않는다. 없으면 null
 * @param criteria 결과서 기준(D-076: 소견 문구·중요도·등급 경계·단계). null 이면 기본값
 * @param trend 추이(D-077)에 쓸 지난 회차 요지들(작성일 순으로 정렬해 둔다). 이번 분석이 마지막 회차가 된다. 비면 추이 장이 없다
 * @param tuning SQL 튜닝 포인트(D-102, {@code --sql-tuning}). null 이면 장·소견이 없다(그전 결과서와 같다)
 * @param agentTraces 에이전트 실행 트레이스(D-109, {@code --agent-trace}). null 이면 빈 것(정적 소견만)
 * @param batchHistory 배치 실행 이력(D-121, {@code --batch-history}). null 이면 빈 것(시각표·그래프로 추정만)
 * @param coverage 실행 커버리지 보고서(D-123, {@code --coverage}). null 이면 빈 것(정적 시험 연결만)
 * @param contrib 형상 이력·별칭 표(D-127, {@code --git}·{@code --git-history}). null 이면 빈 것(담당자 장 없음)
 */
public record MriInput(
    CodeGraph graph,
    Classification patterns,
    TechStack stack,
    DifficultyResult difficulty,
    CrudMatrix crud,
    Map<String, String> meta,
    MriInput previous,
    MriDigest previousDigest,
    MriCriteria criteria,
    List<MriDigest> trend,
    io.github.drsmin.sysmri.core.tuning.SqlTuning tuning,
    io.github.drsmin.sysmri.core.agent.AgentTraces agentTraces,
    io.github.drsmin.sysmri.core.batch.BatchHistory batchHistory,
    io.github.drsmin.sysmri.core.quality.QualityCoverage coverage,
    io.github.drsmin.sysmri.core.contrib.ContribInput contrib) {

  public MriInput {
    contrib = io.github.drsmin.sysmri.core.contrib.ContribInput.orNone(contrib);
    coverage =
        coverage == null ? io.github.drsmin.sysmri.core.quality.QualityCoverage.none() : coverage;
    batchHistory =
        batchHistory == null
            ? io.github.drsmin.sysmri.core.batch.BatchHistory.none()
            : batchHistory;
    agentTraces =
        agentTraces == null ? io.github.drsmin.sysmri.core.agent.AgentTraces.none() : agentTraces;
    meta = Collections.unmodifiableMap(new LinkedHashMap<>(meta));
    trend = trend == null ? List.of() : MriTrend.ordered(trend);
    criteria = (criteria == null ? MriCriteria.defaults() : criteria).voiced(voice(graph));
    if (previous != null && previousDigest != null) {
      throw new IllegalArgumentException("지난 분석과 지난 요지는 하나만 준다");
    }
    if (previous != null
        && (previous.hasPrevious()
            || previous.hasTrend()
            || previous.criteria().plain() != criteria.plain())) {
      // 지난 분석은 이번 기준으로 다시 계산한다(같은 기준이어야 기준 탓 변화가 섞이지 않는다).
      previous =
          new MriInput(
              previous.graph(),
              previous.patterns(),
              previous.stack(),
              previous.difficulty(),
              previous.crud(),
              previous.meta(),
              null,
              null,
              criteria,
              List.of(),
              previous.tuning(),
              null, // 지난 분석엔 이번 트레이스를 겹치지 않는다
              null,
              null, // 지난 분석엔 이번 커버리지도 겹치지 않는다
              null); // 이력도 이번 것만
    }
  }

  /** 지난 분석 없이. */
  public MriInput(
      CodeGraph graph,
      Classification patterns,
      TechStack stack,
      DifficultyResult difficulty,
      CrudMatrix crud,
      Map<String, String> meta) {
    this(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        null,
        null,
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null);
  }

  /** 결과서 기준을 바꾼 사본(지난 분석도 그 기준으로). */
  public MriInput withCriteria(MriCriteria c) {
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        previous,
        previousDigest,
        c,
        trend,
        tuning,
        agentTraces,
        batchHistory,
        coverage,
        contrib);
  }

  /** 지난 분석을 붙인(또는 null 로 뗀) 사본. 지난 분석의 지난 분석은 떼어 한 단계만 비교한다. */
  public MriInput withPrevious(MriInput prev) {
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        prev,
        null,
        criteria,
        trend,
        tuning,
        agentTraces,
        batchHistory,
        coverage,
        contrib);
  }

  /** 지난 요지(D-075)를 붙인(또는 null 로 뗀) 사본. 지난 그래프 분석은 뗀다. */
  public MriInput withPreviousDigest(MriDigest digest) {
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        null,
        digest,
        criteria,
        trend,
        tuning,
        agentTraces,
        batchHistory,
        coverage,
        contrib);
  }

  /** 추이(D-077)에 쓸 지난 회차 요지들을 붙인(빈 목록이면 뗀) 사본. 작성일 순으로 정렬한다. */
  public MriInput withTrend(List<MriDigest> rounds) {
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        previous,
        previousDigest,
        criteria,
        rounds,
        tuning,
        agentTraces,
        batchHistory,
        coverage,
        contrib);
  }

  /**
   * SQL 튜닝 포인트(D-102)를 붙인(null 이면 뗀) 사본. 분석한 SQL 이 하나도 없으면 뗀다 — 결과서가 기본으로 장을 넣어도(D-106) SQL 없는 시스템엔
   * 빈 장이 생기지 않는다.
   */
  public MriInput withSqlTuning(io.github.drsmin.sysmri.core.tuning.SqlTuning t) {
    if (t != null && t.queries() == 0) {
      t = null;
    }
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        previous,
        previousDigest,
        criteria,
        trend,
        t,
        agentTraces,
        batchHistory,
        coverage,
        contrib);
  }

  /** 에이전트 실행 트레이스(D-109)를 붙인(null 이면 뗀) 사본. */
  public MriInput withAgentTraces(io.github.drsmin.sysmri.core.agent.AgentTraces t) {
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        previous,
        previousDigest,
        criteria,
        trend,
        tuning,
        t,
        batchHistory,
        coverage,
        contrib);
  }

  /** 배치 실행 이력(D-121)을 붙인(null 이면 뗀) 사본. */
  public MriInput withBatchHistory(io.github.drsmin.sysmri.core.batch.BatchHistory h) {
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        previous,
        previousDigest,
        criteria,
        trend,
        tuning,
        agentTraces,
        h,
        coverage,
        contrib);
  }

  /** 실행 커버리지 보고서(D-123)를 붙인(null 이면 뗀) 사본. */
  public MriInput withCoverage(io.github.drsmin.sysmri.core.quality.QualityCoverage c) {
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        previous,
        previousDigest,
        criteria,
        trend,
        tuning,
        agentTraces,
        batchHistory,
        c,
        contrib);
  }

  /** 형상 이력·별칭 표(D-127)를 붙인(null 이면 뗀) 사본. */
  public MriInput withContrib(io.github.drsmin.sysmri.core.contrib.ContribInput c) {
    return new MriInput(
        graph,
        patterns,
        stack,
        difficulty,
        crud,
        meta,
        previous,
        previousDigest,
        criteria,
        trend,
        tuning,
        agentTraces,
        batchHistory,
        coverage,
        c);
  }

  /** 추이 회차가 붙었나. */
  public boolean hasTrend() {
    return !trend.isEmpty();
  }

  /** 견줄 지난 분석(그래프든 요지든)이 붙었나. */
  public boolean hasPrevious() {
    return previous != null || previousDigest != null;
  }

  /** 결과서 말투(D-110): 그래프의 언어로 고른다. */
  private static MriVoice voice(CodeGraph g) {
    return MriVoice.of(g);
  }
}
