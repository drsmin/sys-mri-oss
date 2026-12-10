package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.tuning.Certainty;

/**
 * 인프라·설정 소견 하나(D-122).
 *
 * @param rule 규칙
 * @param variant 갈래(없으면 빈 문자열)
 * @param level 중요도(높음·중간·참고, 기준 파일)
 * @param certainty 확인 수준(확정(문장)·추정)
 * @param where 대상 종류(Dockerfile·K8s·compose·커넥션 풀·서버·설정·코드)
 * @param target 대상 이름(워크로드/컨테이너·풀·키·클라이언트)
 * @param location 위치(파일:줄)
 * @param evidence 근거(원문 값)
 * @param note 덧붙임
 */
public record InfraFinding(
    InfraRule rule,
    String variant,
    String level,
    Certainty certainty,
    String where,
    String target,
    String location,
    String evidence,
    String note) {}
