package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 코드 품질·테스트 커버리지 분석(D-123) 결과. 분석 때 실은 품질 사실({@link QualityFact})과 호출 그래프로 거대 클래스·긴/복잡한 메서드· 중복
 * 코드·테스트 없는 거래를 본다. 같은 그래프·같은 기준·같은 커버리지 → 같은 답.
 *
 * @param summary 요약 수치
 * @param transactions 거래 처리 메서드별 시험 연결(상태 → 이름 순)
 * @param modules 모듈별 업무·시험 코드 양
 * @param complex 복잡도 상위 메서드(시험 코드 제외)
 * @param dups 중복 덩어리(기준 줄 이상, 긴 것부터)
 * @param findings 소견(중요도 → 확인 수준 → 규칙 → 위치 순)
 * @param coverage 읽은 커버리지 보고서(없으면 빈 목록)
 */
public record Quality(
    Quality.Summary summary,
    List<Quality.Tx> transactions,
    List<Quality.Module> modules,
    List<Quality.Method> complex,
    List<Quality.Dup> dups,
    List<QualityFinding> findings,
    List<String> coverage) {

  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /** 거래 시험 상태. */
  public enum State {
    TESTED("시험 있음"),
    INDIRECT("간접만"),
    NONE("시험 없음"),
    RUN("실행됨(실측)"),
    NOT_RUN("실행 안 됨(실측)");

    private final String label;

    State(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }

    /** 시험이 닿았다고 보는가. */
    public boolean covered() {
      return this == TESTED || this == RUN;
    }
  }

  /**
   * 요약.
   *
   * @param files 소스 파일(생성·외부 코드 제외)
   * @param testFiles 그중 시험 파일
   * @param loc 업무 코드 줄(빈 줄·주석 뺌)
   * @param testLoc 시험 코드 줄
   * @param functions 업무 함수·메서드 수
   * @param avgComplexity 평균 순환 복잡도
   * @param complexOver 복잡도 기준 넘는 메서드 수
   * @param dupBlocks 중복 덩어리 수
   * @param dupLines 중복 덩어리가 덮는 원문 줄(겹침 합침)
   * @param skipped 생성·외부 코드라 뺀 파일 수
   * @param covered 커버리지: 실행된 줄(없으면 -1)
   * @param executable 커버리지: 실행 가능한 줄(없으면 -1)
   */
  public record Summary(
      int files,
      int testFiles,
      int loc,
      int testLoc,
      int functions,
      double avgComplexity,
      int complexOver,
      int dupBlocks,
      int dupLines,
      int skipped,
      int covered,
      int executable) {

    public double dupRatio() {
      return loc == 0 ? 0 : (double) dupLines / loc;
    }
  }

  /**
   * 거래 처리 메서드 하나.
   *
   * @param handler 그래프 함수 id
   * @param name 메서드 이름
   * @param entries 부르는 진입점·라우트(화면 이름·{@code GET /x})
   * @param state 시험 상태
   * @param how 근거(호출·URL·AS-IS·이름·간접·실측)
   * @param tests 닿은 시험(최대 3)
   * @param coverage 실측 줄({@code 실행/전체}, 없으면 빈 문자열)
   * @param writes 테이블을 쓰는 거래인가
   * @param complexity 처리 메서드의 순환 복잡도(모르면 0)
   * @param location 위치
   * @param linked 정적으로 시험이 이어졌나(호출·AS-IS·URL·이름 — 커버리지와 견줄 때 쓴다)
   */
  public record Tx(
      String handler,
      String name,
      List<String> entries,
      State state,
      String how,
      List<String> tests,
      String coverage,
      boolean writes,
      int complexity,
      String location,
      boolean linked) {}

  /** 모듈 하나의 업무·시험 코드 양. */
  public record Module(String name, int files, int loc, int testFiles, int testLoc) {
    public double ratio() {
      return loc == 0 ? 0 : (double) testLoc / loc;
    }
  }

  /** 메서드 하나(복잡도 상위). */
  public record Method(
      String name, int lines, int complexity, int params, String tested, String location) {}

  /** 중복 덩어리. */
  public record Dup(int lines, List<String> at, String sample) {}

  public Quality {
    transactions = List.copyOf(transactions);
    modules = List.copyOf(modules);
    complex = List.copyOf(complex);
    dups = List.copyOf(dups);
    findings = List.copyOf(findings);
    coverage = List.copyOf(coverage);
  }

  public static Quality of(CodeGraph graph, QualityConfig cfg) {
    return of(graph, cfg, QualityCoverage.none());
  }

  public static Quality of(CodeGraph graph, QualityConfig cfg, QualityCoverage coverage) {
    return new QualityRun(graph, cfg, coverage == null ? QualityCoverage.none() : coverage).run();
  }

  /** 품질 사실이 없는가(D-123 전 스냅샷). */
  public boolean empty() {
    return summary.files() == 0;
  }

  public boolean measured() {
    return !coverage.isEmpty();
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

  public Map<QualityRule, Long> byRule() {
    Map<QualityRule, Long> m = new TreeMap<>();
    findings.forEach(f -> m.merge(f.rule(), 1L, Long::sum));
    return m;
  }

  /** 상태별 거래 수(열거 순). */
  public Map<State, Long> byState() {
    Map<State, Long> m = new LinkedHashMap<>();
    for (State s : State.values()) {
      m.put(s, 0L);
    }
    transactions.forEach(t -> m.merge(t.state(), 1L, Long::sum));
    return m;
  }

  /** 시험이 닿은 거래 수. */
  public long testedTransactions() {
    return transactions.stream().filter(t -> t.state().covered()).count();
  }
}
