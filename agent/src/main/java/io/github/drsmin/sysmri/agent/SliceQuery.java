package io.github.drsmin.sysmri.agent;

import java.util.List;

/**
 * 거래가 실행하는 SQL 하나.
 *
 * @param id QUERY 노드 id
 * @param location 매퍼 위치(파일:줄)
 * @param source 매퍼 원문(동적 태그·바인드 변수 그대로)
 * @param sql 분석기가 정규화한 SQL({@code text.sql})
 * @param params 바인드 변수(처음 나온 순서)
 */
public record SliceQuery(
    String id, String location, String source, String sql, List<SqlParam> params) {

  public SliceQuery {
    params = List.copyOf(params);
  }
}
