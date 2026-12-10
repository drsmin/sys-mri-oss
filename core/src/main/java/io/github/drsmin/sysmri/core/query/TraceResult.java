package io.github.drsmin.sysmri.core.query;

import java.util.List;

/**
 * 순방향 추적 결과(FR-22, UC-2): 진입점에서 테이블까지의 경로와 끝점 요약.
 *
 * @param entry 출발 노드 id
 * @param paths 테이블에서 끝나는 경로(깊이 우선, 결정론 순서)
 * @param endpoints 닿는 테이블별 CRUD·신뢰도
 * @param truncated 경로 상한에 걸렸나
 * @param sqlWithoutTables 진입점에서 닿지만 테이블로 이어지지 않는 SQL(시퀀스 채번·DUAL·동적 SQL·프로시저). 경로·끝점에는 없다
 */
public record TraceResult(
    String entry,
    List<FlowPath> paths,
    List<Endpoint> endpoints,
    boolean truncated,
    List<LooseSql> sqlWithoutTables) {

  public TraceResult {
    paths = List.copyOf(paths);
    endpoints = List.copyOf(endpoints);
    sqlWithoutTables = List.copyOf(sqlWithoutTables);
  }

  public TraceResult(
      String entry, List<FlowPath> paths, List<Endpoint> endpoints, boolean truncated) {
    this(entry, paths, endpoints, truncated, List.of());
  }

  /**
   * 끝점 테이블 하나.
   *
   * @param table 테이블 노드 id
   * @param crud 그 테이블에 하는 일(C·R·U·D 순 문자열)
   * @param confidence 그 테이블로 가는 가장 믿을 만한 경로의 신뢰도
   */
  public record Endpoint(String table, String crud, Confidence confidence) {}

  /**
   * 테이블이 없는 SQL 하나(AC-6 후속). 경로에 실리지 않아 "이 화면이 시퀀스를 채번한다" 를 놓치지 않게 따로 싣는다.
   *
   * @param sql QUERY 노드 id
   * @param type 문장 종류(sql.type, 없으면 null)
   * @param location 근거 위치
   * @param reason 테이블이 없는 까닭(시퀀스 이름·동적 SQL·프로시저 호출·테이블 없음)
   * @param via 그 SQL 을 실행하는 노드(EXECUTES 의 출발)
   * @param confidence 진입점에서 그 SQL 까지 가장 믿을 만한 경로의 신뢰도
   */
  public record LooseSql(
      String sql, String type, String location, String reason, String via, Confidence confidence) {}
}
