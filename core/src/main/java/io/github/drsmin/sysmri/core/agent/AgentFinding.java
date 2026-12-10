package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.tuning.Certainty;

/**
 * 에이전트 튜닝 소견 하나(D-108).
 *
 * @param rule 규칙
 * @param level 중요도(높음·중간·참고, 기준 파일)
 * @param certainty 확인 수준(확정(문장)·추정. 실측은 아직 없다)
 * @param target 대상 노드 id(에이전트·함수·모델·프롬프트·파일)
 * @param name 대상 이름
 * @param location 위치(파일:줄)
 * @param agent 걸린 에이전트 이름(여럿이면 쉼표, 없으면 빈 값)
 * @param evidence 근거
 */
public record AgentFinding(
    AgentRule rule,
    String level,
    Certainty certainty,
    String target,
    String name,
    String location,
    String agent,
    String evidence) {}
