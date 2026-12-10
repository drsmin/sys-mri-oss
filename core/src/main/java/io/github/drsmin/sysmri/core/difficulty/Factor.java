package io.github.drsmin.sysmri.core.difficulty;

import java.util.List;

/**
 * 구성 요소 안의 항목 하나와 그 점수 — 점수가 왜 나왔는지 공개한다(FR-110).
 *
 * @param key 설정 키({@code complexity.sql} 등)
 * @param label 한국어 이름
 * @param count 센 개수
 * @param points 이 항목 점수 = min(개수 × 단위, 상한)
 * @param detail 센 것(테이블·코드·스택 항목 이름, 정렬). 많으면 앞부분만
 */
public record Factor(String key, String label, int count, int points, List<String> detail) {

  public Factor {
    detail = List.copyOf(detail);
  }

  /** 이 항목이 속한 구성 요소. */
  public Component component() {
    return DifficultyWeights.componentOf(key);
  }
}
