package io.github.drsmin.sysmri.core.report;

import io.github.drsmin.sysmri.core.query.ChangeImpact;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 변경 영향도 리포트(FR-100~103, D-024): 변경요청 → core 변경 영향({@link ChangeImpact}) 위에 거래 패턴·MCI·테스트 대상(위험도
 * 순)· 추적 불가 경고를 얹은 심의 자료. 같은 입력 → 같은 리포트(결정론). 생성 시각 같은 바뀌는 값은 {@code meta} 에만 둔다.
 *
 * @param meta 머리 정보(시스템·스냅샷·base·head·생성 시각 등, 넣은 순서)
 * @param requests 변경요청과 풀어 낸 결과
 * @param impact core 변경 영향(화면·거래·테이블·함께 고칠 코드, 근거 경로)
 * @param screens 영향 화면 + 패턴(impact.screens 와 같은 순서)
 * @param transactions 영향 거래 + 외부 연동·쓰는 화면(impact.transactions 와 같은 순서)
 * @param tests 테스트 대상(위험도 높은 순)
 * @param warnings 추적 불가·후보·비정형 경고
 */
public record ImpactReport(
    Map<String, String> meta,
    List<ChangeRequest> requests,
    ChangeImpact impact,
    List<Screen> screens,
    List<Transaction> transactions,
    List<TestTarget> tests,
    List<String> warnings) {

  public ImpactReport {
    meta = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(meta));
    requests = List.copyOf(requests);
    screens = List.copyOf(screens);
    transactions = List.copyOf(transactions);
    tests = List.copyOf(tests);
    warnings = List.copyOf(warnings);
  }

  /**
   * 영향 화면 하나.
   *
   * @param item core 항목
   * @param url 화면이 부르는 URL(첫 번째) 또는 화면 경로
   * @param pattern 분류 패턴 id. 미분류·모름이면 빈 문자열
   * @param patternName 패턴 이름
   * @param match 일치 수준(FULL·VARIANT·PARTIAL·NONE). 패턴을 안 봤으면 빈 문자열
   * @param rate 일치율(%)
   * @param irregular 비정형(미분류·부분 일치·임계값 미만·예외 표시)
   * @param transactions 이 화면이 쓰는 영향 거래코드
   */
  public record Screen(
      ChangeImpact.Item item,
      String url,
      String pattern,
      String patternName,
      String match,
      int rate,
      boolean irregular,
      List<String> transactions) {

    public Screen {
      transactions = List.copyOf(transactions);
    }
  }

  /**
   * 영향 거래 하나.
   *
   * @param item core 항목({@code id} = 거래코드)
   * @param mci MCI 연동이면 {@code 프로토콜/레이아웃}(예 {@code tcp/ACC0102}), 아니면 빈 문자열
   * @param screens 이 거래를 부르는 영향 화면 id
   * @param tables 이 거래가 닿는 영향 테이블 id
   */
  public record Transaction(
      ChangeImpact.Item item, String mci, List<String> screens, List<String> tables) {

    public Transaction {
      screens = List.copyOf(screens);
      tables = List.copyOf(tables);
    }
  }

  /**
   * 테스트 대상 하나(FR-102). 거래 단위이고, 거래 없이 닿는 화면은 화면 단위로 따로 선다.
   *
   * @param id 거래코드 또는 화면 id
   * @param name 이름
   * @param crud 이 변경을 거쳐 하는 일
   * @param risk 위험 점수(0~100, 구성은 {@code factors})
   * @param level 높음·중간·낮음
   * @param factors 점수 구성(사람이 읽는 문장)
   * @param scenarios 확인할 화면·입력 시나리오 후보
   * @param existingTests 그래프에 있는 관련 테스트 코드(없으면 빈 목록)
   * @param candidate 근거가 후보(낮음 신뢰도)뿐
   */
  public record TestTarget(
      String id,
      String name,
      String crud,
      int risk,
      String level,
      List<String> factors,
      List<String> scenarios,
      List<String> existingTests,
      boolean candidate) {

    public TestTarget {
      factors = List.copyOf(factors);
      scenarios = List.copyOf(scenarios);
      existingTests = List.copyOf(existingTests);
    }
  }

  /** 못 푼 변경요청. */
  public List<ChangeRequest> unresolved() {
    return requests.stream().filter(r -> !r.resolved()).toList();
  }
}
