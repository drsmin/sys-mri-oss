package io.github.drsmin.sysmri.core.difficulty;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 시스템 전체 난이도(FR-110~113). 7주차 현대화 에이전트(FR-50)가 이 값을 입력으로 쓴다.
 *
 * @param weights 쓴 가중치
 * @param rules 분류에 쓴 패턴 규칙 판
 * @param eolAsOf EOL 목록 기준일
 * @param transactions 거래 점수(현대화 순서 = 순위 순)
 * @param modules 모듈 점수(점수 낮은 순 → 이름 순)
 * @param score 시스템 점수 = 거래 점수 평균
 * @param components 시스템 구성 요소 평균
 */
public record DifficultyResult(
    DifficultyWeights weights,
    String rules,
    List<String> eolAsOf,
    List<TransactionScore> transactions,
    List<ModuleScore> modules,
    int score,
    Map<Component, Integer> components) {

  public DifficultyResult {
    eolAsOf = List.copyOf(eolAsOf);
    transactions = List.copyOf(transactions);
    modules = List.copyOf(modules);
    components = Collections.unmodifiableMap(new EnumMap<>(components));
  }

  /** 진입점으로 찾기. */
  public Optional<TransactionScore> find(String entry) {
    return transactions.stream().filter(t -> t.entry().equals(entry)).findFirst();
  }

  /** 모듈로 찾기. */
  public Optional<ModuleScore> module(String name) {
    return modules.stream().filter(m -> m.module().equals(name)).findFirst();
  }
}
