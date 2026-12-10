package io.github.drsmin.sysmri.core.privacy;

import java.util.List;

/**
 * 개인정보 컬럼 하나와 그 흐름 요약(D-120) — 결과서 "개인정보 지도".
 *
 * @param table 테이블
 * @param column 컬럼
 * @param kind 종류
 * @param basis 판정 근거(이름·주석 "…"·기준 파일)
 * @param type DDL 타입(모르면 빈 문자열)
 * @param stored 저장 보호 흔적(SQL 암호화 함수·타입 핸들러·호출 경로 암호화·이름 _ENC, 없으면 "없음", 쓰는 SQL 이 없으면 "-")
 * @param reads 이 컬럼을 SELECT 목록에 담은 SQL 수
 * @param writes 이 컬럼을 쓰는 SQL 수
 * @param masked 조회 표시제한(SQL·코드·없음·일부, 읽는 곳이 없으면 "-")
 * @param entries 이 컬럼을 읽는 화면·API·거래(이름 순)
 */
public record PiiColumn(
    String table,
    String column,
    PiiKind kind,
    String basis,
    String type,
    String stored,
    int reads,
    int writes,
    String masked,
    List<String> entries) {

  public PiiColumn {
    entries = List.copyOf(entries);
  }

  public String key() {
    return table + "." + column;
  }
}
