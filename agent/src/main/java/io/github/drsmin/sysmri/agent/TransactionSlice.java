package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.pattern.Step;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 현대화할 거래 하나의 분석 묶음: 그래프가 준 흐름과 그 흐름이 닿는 원본 파일(D-026).
 *
 * @param entry 진입점 id
 * @param name 진입점 이름(화면 제목)
 * @param pattern 대표 패턴 id
 * @param boundary 채널 → 백엔드 경계(거래코드·MCI 인터페이스, D-029)
 * @param steps 대표 흐름의 단계
 * @param serviceClass 거래코드가 가리키는 백엔드 클래스(FQCN)
 * @param serviceMethod 그 메서드 이름
 * @param serviceFile 그 클래스 원문(분석 루트 기준)
 * @param queries 실행하는 SQL
 * @param tables 닿는 테이블
 * @param legacyModule 백엔드 모듈 폴더(빌드 표지가 있는 가장 가까운 폴더, 절대 경로)
 * @param schema 테이블 선언 스크립트(절대 경로)
 * @param inputs 거래 입력 키(특성 케이스·생성 계약의 입력)
 * @param sourceFiles 거래코드 뒤 경로가 지나는 원본 .java 파일(분석 루트 기준, 백엔드 파일 먼저)
 */
public record TransactionSlice(
    String entry,
    String name,
    String pattern,
    Boundary boundary,
    List<Step> steps,
    String serviceClass,
    String serviceMethod,
    String serviceFile,
    List<SliceQuery> queries,
    List<String> tables,
    Path legacyModule,
    Path schema,
    List<InputKey> inputs,
    List<String> sourceFiles) {

  public TransactionSlice {
    steps = List.copyOf(steps);
    inputs = List.copyOf(inputs);
    sourceFiles = List.copyOf(sourceFiles);
    queries = List.copyOf(queries);
    tables = List.copyOf(tables);
  }

  /** 거래코드 또는 MCI 인터페이스 ID(경계의 코드). */
  public String txCode() {
    return boundary.code();
  }

  /** 테이블을 바꾸는 SQL(INSERT·UPDATE·DELETE·MERGE)이 있나 — 있으면 거래 뒤 테이블 상태도 비교한다(FR-55). */
  public boolean writes() {
    return queries.stream()
        .anyMatch(q -> SqlTexts.isWrite(q.sql().isBlank() ? q.source() : q.sql()));
  }

  /**
   * 경계가 서비스가 아니라 DAO 를 바로 가리키나(비정형 "SERVICE 누락", D-030) — 경계 다음 첫 SERVICE·DAO 단계가 DAO 다. 새 코드는 서비스를
   * 세워 계층을 바로잡되 동작은 DAO 그대로여야 한다.
   */
  public boolean daoDirect() {
    int at = -1;
    for (int i = 0; i < steps.size(); i++) {
      if (steps.get(i).stage().startsWith("{")) {
        at = i;
      }
    }
    for (Step s : steps.subList(at + 1, steps.size())) {
      if (s.stage().equals("SERVICE")) {
        return false;
      }
      if (s.stage().equals("DAO")) {
        return true;
      }
    }
    return false;
  }

  /** 입력 키 이름. */
  public List<String> inputNames() {
    return inputs.stream().map(InputKey::name).toList();
  }

  /** 모든 SQL 의 바인드 변수(이름이 같으면 처음 것). */
  public List<SqlParam> params() {
    Map<String, SqlParam> by = new LinkedHashMap<>();
    for (SliceQuery q : queries) {
      for (SqlParam p : q.params()) {
        by.merge(p.name(), p, (a, b) -> a.column() == null ? b : a);
      }
    }
    return List.copyOf(by.values());
  }
}
