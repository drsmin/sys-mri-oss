package io.github.drsmin.sysmri.core.batch;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 배치·스케줄 분석(D-121) 판정. 언어 플러그인이 실은 스케줄 사실({@link SchedFact})과 배치 진입점({@code batch:})에서 실행 시각표를 만들고,
 * 호출 그래프로 작업마다 읽고 쓰는 테이블을 이어 작업 사이 선후 관계·같은 시간대 같은 테이블 쓰기·온라인 거래와의 잠금 경합·재시작·커밋 간격을 본다. 실행 이력 CSV 가
 * 있으면 소요·겹침을 실측으로 확정한다. 같은 그래프·같은 기준·같은 이력 → 같은 답.
 *
 * @param jobs 작업(첫 실행 시각 → 이름 순, 시각을 모르는 것은 뒤)
 * @param findings 소견(중요도 → 확인 수준 → 규칙 → 작업 순)
 * @param links 작업 사이 선후 관계(쓰는 작업 → 읽는 작업)
 * @param tables 배치가 쓰거나 읽는 테이블(이름 순)
 * @param facts 스케줄 사실 노드 수(0 이면 D-121 전 그래프 — 배치 진입점만)
 * @param historyRuns 맞춘 실행 이력 수
 * @param historyUnmatched 이력에 있는데 작업을 못 찾은 이름
 * @param onlineHours 온라인 업무 시간(기준)
 */
public record Batch(
    List<BatchJob> jobs,
    List<BatchFinding> findings,
    List<Link> links,
    List<TableUse> tables,
    int facts,
    int historyRuns,
    List<String> historyUnmatched,
    String onlineHours) {

  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /**
   * 선후 관계 하나.
   *
   * @param from 쓰는(앞) 작업
   * @param to 읽는(뒤) 작업
   * @param tables 이어 주는 테이블
   * @param kind 명시(스케줄러 조건)·시각(시작 시각 차이만)·역순(읽는 쪽이 먼저)·겹침(실행 중에 읽음)·모름(시각 모름)
   * @param gap 시작 시각 차이(분, 모르면 -1)
   */
  public record Link(String from, String to, List<String> tables, String kind, int gap) {
    public Link {
      tables = List.copyOf(tables);
    }
  }

  /**
   * 테이블 하나를 누가 쓰고 읽나.
   *
   * @param table 테이블
   * @param writers 쓰는 배치
   * @param readers 읽는 배치
   * @param onlineWriters 쓰는 온라인 화면·API·거래 수
   * @param onlineReaders 읽기만 하는 온라인 수
   * @param onlineSample 온라인 이름 몇 개
   */
  public record TableUse(
      String table,
      List<String> writers,
      List<String> readers,
      int onlineWriters,
      int onlineReaders,
      List<String> onlineSample) {
    public TableUse {
      writers = List.copyOf(writers);
      readers = List.copyOf(readers);
      onlineSample = List.copyOf(onlineSample);
    }
  }

  public Batch {
    jobs = List.copyOf(jobs);
    findings = List.copyOf(findings);
    links = List.copyOf(links);
    tables = List.copyOf(tables);
    historyUnmatched = List.copyOf(historyUnmatched);
  }

  public static Batch of(CodeGraph graph, BatchConfig cfg) {
    return of(graph, cfg, BatchHistory.none());
  }

  public static Batch of(CodeGraph graph, BatchConfig cfg, BatchHistory history) {
    return new BatchRun(graph, cfg, history == null ? BatchHistory.none() : history).run();
  }

  public boolean empty() {
    return jobs.isEmpty();
  }

  /** 시각을 아는 작업 수. */
  public long scheduled() {
    return jobs.stream().filter(j -> j.cron() != null && j.cron().ok()).count();
  }

  public static int rank(String level) {
    int i = LEVELS.indexOf(level);
    return i < 0 ? LEVELS.size() : i;
  }

  public Map<String, Long> byLevel() {
    Map<String, Long> m = new LinkedHashMap<>();
    LEVELS.forEach(l -> m.put(l, 0L));
    findings.forEach(f -> m.merge(f.level(), 1L, Long::sum));
    return m;
  }

  public Map<Certainty, Long> byCertainty() {
    Map<Certainty, Long> m = new LinkedHashMap<>();
    for (Certainty c : Certainty.values()) {
      m.put(c, 0L);
    }
    findings.forEach(f -> m.merge(f.certainty(), 1L, Long::sum));
    return m;
  }

  public Map<BatchRule, Long> byRule() {
    Map<BatchRule, Long> m = new TreeMap<>();
    findings.forEach(f -> m.merge(f.rule(), 1L, Long::sum));
    return m;
  }

  /** 시(0~23)마다 시작하는 작업 수. */
  public int[] perHour() {
    int[] h = new int[24];
    for (BatchJob j : jobs) {
      if (j.cron() == null || !j.cron().ok()) {
        continue;
      }
      String bar = j.cron().bar();
      for (int i = 0; i < 24; i++) {
        if (bar.charAt(i) == '■') {
          h[i]++;
        }
      }
    }
    return h;
  }
}
