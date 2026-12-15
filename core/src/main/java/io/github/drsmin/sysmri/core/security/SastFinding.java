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
 * @param tools 이 소견을 낸 도구(sys-mri 자체 규칙이면 {@value #SELF}, 외부 도구 결과를 합쳤으면 그 이름들, D-144)
 * @param toolRules 외부 도구의 규칙 id("도구 규칙", 없으면 빈 목록)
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
    List<String> entries,
    List<String> tools,
    List<String> toolRules) {

  /** sys-mri 자체 규칙이 낸 소견의 도구 이름. */
  public static final String SELF = "sys-mri";

  public SastFinding {
    entries = List.copyOf(entries);
    tools = List.copyOf(tools);
    toolRules = List.copyOf(toolRules);
  }

  /** 외부 도구만 낸 소견인가(sys-mri 규칙은 못 잡음). */
  public boolean externalOnly() {
    return !tools.contains(SELF);
  }

  /** sys-mri 규칙과 외부 도구가 함께 낸 소견인가. */
  public boolean overlapped() {
    return tools.contains(SELF) && tools.size() > 1;
  }

  /** 줄 번호(모르면 0). */
  public int line() {
    int c = location.lastIndexOf(':');
    try {
      return c < 0 ? 0 : Integer.parseInt(location.substring(c + 1));
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  /** 도구를 더한 것(같은 곳의 다른 도구 소견을 합칠 때). */
  public SastFinding withTools(List<String> more, List<String> moreRules) {
    java.util.TreeSet<String> t = new java.util.TreeSet<>(tools);
    t.addAll(more);
    java.util.List<String> order = new java.util.ArrayList<>();
    if (t.remove(SELF)) {
      order.add(SELF);
    }
    order.addAll(t);
    java.util.LinkedHashSet<String> r = new java.util.LinkedHashSet<>(toolRules);
    r.addAll(moreRules);
    return new SastFinding(
        rule,
        variant,
        level,
        certainty,
        language,
        location,
        evidence,
        note,
        owner,
        entries,
        order,
        List.copyOf(r));
  }

  /** 파일 경로(위치에서 줄을 뗀 것). */
  public String path() {
    int c = location.lastIndexOf(':');
    return c < 0 ? location : location.substring(0, c);
  }
}
