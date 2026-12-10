package io.github.drsmin.sysmri.core.difficulty;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 거래 하나의 현대화 난이도(FR-110).
 *
 * @param entry 진입점 id
 * @param name 진입점 이름
 * @param location 진입점 위치
 * @param pattern 대표 패턴 id(미분류 null)
 * @param match FULL·VARIANT·PARTIAL·NONE
 * @param rate 패턴 일치율
 * @param score 총점 0~100
 * @param components 구성 요소 점수(0~100, 구성 요소 순)
 * @param factors 항목별 근거(설정 순)
 * @param modules 지나는 모듈(정렬)
 * @param rank 현대화 순서(1 = 먼저, FR-113)
 * @param quickWin 빠른 성과 후보(총점·의존성이 둘 다 기준 이하)
 * @param notes 사람이 볼 메모(예외 표시·경로 잘림 등)
 */
public record TransactionScore(
    String entry,
    String name,
    String location,
    String pattern,
    String match,
    int rate,
    int score,
    Map<Component, Integer> components,
    List<Factor> factors,
    List<String> modules,
    int rank,
    boolean quickWin,
    List<String> notes) {

  public TransactionScore {
    components = Collections.unmodifiableMap(new EnumMap<>(components));
    factors = List.copyOf(factors);
    modules = List.copyOf(modules);
    notes = List.copyOf(notes);
  }

  /** 구성 요소 하나의 점수. */
  public int component(Component c) {
    return components.getOrDefault(c, 0);
  }

  /** 순위만 바꾼 사본. */
  TransactionScore ranked(int r, boolean quick) {
    return new TransactionScore(
        entry,
        name,
        location,
        pattern,
        match,
        rate,
        score,
        components,
        factors,
        modules,
        r,
        quick,
        notes);
  }
}
