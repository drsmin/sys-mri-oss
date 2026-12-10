package io.github.drsmin.sysmri.core.contrib;

import io.github.drsmin.sysmri.core.tuning.Certainty;

/**
 * 담당자·지식 분포 소견 하나(D-127).
 *
 * @param rule 규칙
 * @param variant 갈래(없으면 빈 문자열)
 * @param level 중요도(높음·중간·참고, 기준 파일)
 * @param certainty 확인 수준
 * @param target 대상(시스템·업무 묶음·모듈·파일)
 * @param evidence 근거(센 값)
 * @param note 덧붙임
 */
public record ContribFinding(
    ContribRule rule,
    String variant,
    String level,
    Certainty certainty,
    String target,
    String evidence,
    String note) {}
