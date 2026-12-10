package io.github.drsmin.sysmri.core.security;

import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;

/**
 * 코드 보안 점검 소견 하나(D-119).
 *
 * @param rule 규칙
 * @param variant 갈래(input·dynamic·mapper 등, 없으면 빈 문자열)
 * @param level 중요도(높음·중간·참고, 기준 파일)
 * @param certainty 확인 수준(확정(문장)·추정)
 * @param language 언어 플러그인
 * @param location 위치(파일:줄)
 * @param evidence 근거 코드 한 줄(비밀값은 가림)
 * @param note 입력·조합 근거(없으면 빈 문자열)
 * @param owner 이 줄을 담은 메서드·함수·화면·SQL 문장(모르면 빈 문자열)
 * @param entries 이 코드에 닿는 화면·거래(이름 순, 앞 5개)
 */
public record SastFinding(
    SastRule rule,
    String variant,
    String level,
    Certainty certainty,
    String language,
    String location,
    String evidence,
    String note,
    String owner,
    List<String> entries) {

  public SastFinding {
    entries = List.copyOf(entries);
  }

  /** 파일 경로(위치에서 줄을 뗀 것). */
  public String path() {
    int c = location.lastIndexOf(':');
    return c < 0 ? location : location.substring(0, c);
  }
}
