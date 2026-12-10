package io.github.drsmin.sysmri.core.tuning;

import java.util.List;

/**
 * SQL 튜닝 소견 하나(D-102).
 *
 * @param rule 규칙
 * @param level 중요도(높음·중간·참고, 기준 파일)
 * @param certainty 확인 수준
 * @param sql SQL 노드 id
 * @param name 문장 id(매퍼 {@code ns.id}) 또는 노드 이름
 * @param location SQL 위치(파일:줄)
 * @param site 코드 쪽 근거 위치(반복문 안 호출 지점 등). 없으면 빈 문자열
 * @param evidence 근거 조각(SQL 모양 일부·실측 값)
 * @param entries 이 SQL 에 닿는 화면·거래(이름 순)
 * @param measured 맞은 실측 값 요약(없으면 빈 문자열)
 */
public record SqlFinding(
    SqlRule rule,
    String level,
    Certainty certainty,
    String sql,
    String name,
    String location,
    String site,
    String evidence,
    List<String> entries,
    String measured) {

  public SqlFinding {
    entries = List.copyOf(entries);
  }

  SqlFinding withCertainty(Certainty c, String measuredNote) {
    return new SqlFinding(
        rule, level, c, sql, name, location, site, evidence, entries, measuredNote);
  }
}
