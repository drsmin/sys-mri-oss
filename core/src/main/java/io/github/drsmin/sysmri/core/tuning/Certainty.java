package io.github.drsmin.sysmri.core.tuning;

/**
 * 소견의 확인 수준(D-102). 금융권 결과서는 "추정" 과 "확정" 을 섞어 쓰면 안 된다 — 무엇으로 확인했는지를 소견마다 붙인다.
 *
 * <ul>
 *   <li>{@link #MEASURED} 확정(실측): 운영에서 잰 값(슬로우 로그·AWR·실행 계획 파일)이 이 SQL 에 맞았다
 *   <li>{@link #STATEMENT} 확정(문장): SQL 원문에 그 모양이 분명히 있다. 다만 실제로 느린지는 데이터·인덱스에 달렸다
 *   <li>{@link #INFERRED} 추정: 이름·구조로 미루어 본 것(함수 기반 인덱스 유무·컬럼 타입·반복 횟수를 모른다)
 * </ul>
 */
public enum Certainty {
  MEASURED("확정(실측)"),
  STATEMENT("확정(문장)"),
  INFERRED("추정");

  private final String label;

  Certainty(String label) {
    this.label = label;
  }

  /** 결과서·JSON 에 싣는 이름. */
  public String label() {
    return label;
  }

  /** 이름으로(대소문자·한글 이름 모두). 모르면 예외. */
  public static Certainty of(String s) {
    for (Certainty c : values()) {
      if (c.name().equalsIgnoreCase(s) || c.label.equals(s)) {
        return c;
      }
    }
    throw new IllegalArgumentException("모르는 확인 수준: " + s + " (measured·statement·inferred)");
  }
}
