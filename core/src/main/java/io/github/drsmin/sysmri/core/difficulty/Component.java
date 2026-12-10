package io.github.drsmin.sysmri.core.difficulty;

import java.util.Locale;

/** 난이도 점수의 구성 요소(FR-110). 순서가 곧 결과·표의 칸 순서다. */
public enum Component {
  /** 경로 길이·메서드·SQL·동적 SQL·쓰기 테이블·흐름 갈래. */
  COMPLEXITY("복잡도"),
  /** 패턴 일치율(D-012·D-021)에서 벗어난 정도. */
  IRREGULARITY("비정형"),
  /** MCI·거래코드·전문 레이아웃·공유 테이블·공유 코드. */
  DEPENDENCY("의존성"),
  /** EOL·취약·구식 기술 스택(D-022). */
  DEBT("기술 부채");

  private final String label;

  Component(String label) {
    this.label = label;
  }

  /** 한국어 이름. */
  public String label() {
    return label;
  }

  /** 설정 파일·JSON 키({@code complexity}·{@code irregularity}·{@code dependency}·{@code debt}). */
  public String key() {
    return name().toLowerCase(Locale.ROOT);
  }
}
