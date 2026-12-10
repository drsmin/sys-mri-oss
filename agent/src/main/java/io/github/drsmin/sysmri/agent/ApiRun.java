package io.github.drsmin.sysmri.agent;

import java.util.List;
import java.util.Map;

/**
 * API 현대화(D-095) 한 번의 원본 쪽 기대: 검증 DB 준비 문장, 특성 케이스, 원본 결과(골든), 요청 뒤 상태를 비교할 테이블.
 *
 * @param setup 스키마 + 시드 문장
 * @param cases 특성 케이스
 * @param golden 케이스 id → 원본 결과
 * @param state 상태를 비교할 테이블(읽기 API 는 빈 목록)
 */
record ApiRun(
    List<String> setup,
    List<CharacterizationCase> cases,
    Map<String, Object> golden,
    List<String> state) {}
