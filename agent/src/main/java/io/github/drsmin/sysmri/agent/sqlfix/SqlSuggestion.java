package io.github.drsmin.sysmri.agent.sqlfix;

import java.util.List;

/**
 * SQL 하나에 대한 LLM 개선 제안(D-104). 규칙 소견(확인 수준)은 그대로 두고, 이것은 늘 <b>제안(검증 전)</b>이다 — 시험 DB 비교가 같음이어도 운영
 * 데이터·실행 계획으로 확인하기 전까지는 확정이 아니다.
 *
 * @param sql SQL 노드 id
 * @param name 문장 id
 * @param location SQL 위치(파일:줄)
 * @param rules 이 SQL 의 소견 규칙 id(소견 순)
 * @param original 원래 SQL(바인드 자리 {@code ?} → {@code :p1}… 순서대로)
 * @param rewritten 개선 SQL(못 받았으면 빈 문자열)
 * @param explanation 모델 설명(무엇을 왜)
 * @param ddl 모델이 따로 제안한 인덱스 DDL(검증하지 않는다)
 * @param check 시험 DB 결과 비교
 * @param model 답한 모델
 * @param attempts 부른 회수
 * @param error 부르기·해석 실패(없으면 빈 문자열)
 */
public record SqlSuggestion(
    String sql,
    String name,
    String location,
    List<String> rules,
    String original,
    String rewritten,
    String explanation,
    List<String> ddl,
    SqlCheck check,
    String model,
    int attempts,
    String error) {

  /** 모든 제안에 붙는 표시. */
  public static final String LABEL = "제안(검증 전)";

  public SqlSuggestion {
    rules = List.copyOf(rules);
    ddl = List.copyOf(ddl);
  }

  /** 개선 SQL 이 원래와 글자만 다른가(공백·대소문자·끝 세미콜론 무시) — 인덱스만 제안한 경우. */
  public boolean unchanged() {
    return squash(original).equals(squash(rewritten));
  }

  static String squash(String s) {
    return s.replaceAll("\\s+", " ")
        .replaceAll(";\\s*$", "")
        .strip()
        .toUpperCase(java.util.Locale.ROOT);
  }
}
