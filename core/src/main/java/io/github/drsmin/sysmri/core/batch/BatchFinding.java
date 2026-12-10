package io.github.drsmin.sysmri.core.batch;

import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;

/**
 * 배치·스케줄 소견 하나(D-121).
 *
 * @param rule 규칙
 * @param variant 갈래(없으면 빈 문자열)
 * @param level 중요도(높음·중간·참고, 기준 파일)
 * @param certainty 확인 수준(확정(실측)·확정(문장)·추정)
 * @param job 작업 이름
 * @param other 상대 작업 이름(두 작업 사이 소견, 없으면 빈 문자열)
 * @param location 위치(파일:줄)
 * @param tables 걸린 테이블(이름 순)
 * @param evidence 근거(시각·원문·실측 값)
 * @param note 덧붙임
 */
public record BatchFinding(
    BatchRule rule,
    String variant,
    String level,
    Certainty certainty,
    String job,
    String other,
    String location,
    List<String> tables,
    String evidence,
    String note) {

  public BatchFinding {
    tables = List.copyOf(tables);
  }
}
