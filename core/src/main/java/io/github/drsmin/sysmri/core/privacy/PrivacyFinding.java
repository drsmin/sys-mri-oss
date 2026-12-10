package io.github.drsmin.sysmri.core.privacy;

import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;

/**
 * 개인정보 흐름 소견 하나(D-120).
 *
 * @param rule 규칙
 * @param variant 갈래(insert·where·http·file·mail·storage·get·path·hidden 등, 없으면 빈 문자열)
 * @param kind 개인정보 종류(가장 무거운 것)
 * @param level 중요도(높음·중간·참고, 기준 파일)
 * @param certainty 확인 수준(확정(문장)·추정)
 * @param language 언어 플러그인
 * @param location 위치(파일:줄)
 * @param evidence 근거(원문 한 줄·SQL 조각·컬럼 목록)
 * @param note 덧붙임(복호화 후 그대로·몇 줄 위 변수 등, 없으면 빈 문자열)
 * @param owner 담은 메서드·화면·SQL 문장(모르면 빈 문자열)
 * @param entries 닿는 화면·API·거래(이름 순, 앞 5개)
 */
public record PrivacyFinding(
    PrivacyRule rule,
    String variant,
    PiiKind kind,
    String level,
    Certainty certainty,
    String language,
    String location,
    String evidence,
    String note,
    String owner,
    List<String> entries) {

  public PrivacyFinding {
    entries = List.copyOf(entries);
  }

  public String path() {
    int c = location.lastIndexOf(':');
    return c < 0 ? location : location.substring(0, c);
  }
}
