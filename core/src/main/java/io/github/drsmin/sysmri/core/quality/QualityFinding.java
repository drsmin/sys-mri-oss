package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.tuning.Certainty;

/**
 * 코드 품질 소견 하나(D-123).
 *
 * @param rule 규칙
 * @param variant 갈래(없으면 빈 문자열)
 * @param level 중요도(높음·중간·참고, 기준 파일)
 * @param certainty 확인 수준(확정(실측)·확정(문장)·추정)
 * @param target 대상(클래스·메서드·거래·모듈·중복 덩어리)
 * @param location 위치(파일:줄)
 * @param evidence 근거(센 값)
 * @param note 덧붙임
 */
public record QualityFinding(
    QualityRule rule,
    String variant,
    String level,
    Certainty certainty,
    String target,
    String location,
    String evidence,
    String note) {}
