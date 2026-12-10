package io.github.drsmin.sysmri.core.difficulty;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 모듈 하나의 난이도(FR-111): 그 모듈을 지나는 거래 점수의 가중 평균. 가중치 = 그 거래의 노드 중 이 모듈에 있는 수.
 *
 * @param module 모듈(표지 파일이 있는 폴더, 루트는 {@code .})
 * @param score 가중 평균 총점
 * @param components 구성 요소별 가중 평균
 * @param transactions 지나는 거래 수
 * @param min 가장 쉬운 거래 점수
 * @param max 가장 어려운 거래 점수
 * @param shared 공유 모듈(거래 수 ≥ 기준) — 먼저 바꾸면 영향이 크다(FR-113)
 * @param entries 지나는 거래 진입점(현대화 순서대로)
 */
public record ModuleScore(
    String module,
    int score,
    Map<Component, Integer> components,
    int transactions,
    int min,
    int max,
    boolean shared,
    List<String> entries) {

  public ModuleScore {
    components = Collections.unmodifiableMap(new EnumMap<>(components));
    entries = List.copyOf(entries);
  }
}
