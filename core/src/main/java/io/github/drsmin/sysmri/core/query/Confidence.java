package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import java.util.Locale;

/**
 * 엣지·경로를 얼마나 믿을 수 있나(D-018·D-019). 엣지 속성 {@code confidence}(high·medium·low)에서 읽고, 없으면 {@link
 * #HIGH} — 소스에 그대로 적힌 호출·매핑이다. 경로의 신뢰도는 가장 약한 홉이다.
 */
public enum Confidence {
  /** 후보: 근거 없이 가능한 구현을 모두 이었다. 사람이 확인해야 한다. */
  LOW,
  /** 소스 안 구현이 하나뿐이라 그것으로 골랐다. */
  MEDIUM,
  /** 소스·설정에 근거가 있다(직접 호출, 주입 설정, 표 매핑). */
  HIGH;

  /** 엣지 속성에서 읽는다. 모르는 값도 {@link #LOW} 로 본다(낙관하지 않는다). */
  public static Confidence of(CodeEdge edge) {
    String v = edge.attributes().get("confidence");
    if (v == null) {
      return HIGH;
    }
    return switch (v.toLowerCase(Locale.ROOT)) {
      case "high" -> HIGH;
      case "medium" -> MEDIUM;
      default -> LOW;
    };
  }

  /** 명령줄·도구 입력({@code high}·{@code medium}·{@code low}). */
  public static Confidence parse(String text) {
    return valueOf(text.trim().toUpperCase(Locale.ROOT));
  }

  /** 둘 중 약한 쪽. */
  public Confidence min(Confidence other) {
    return compareTo(other) <= 0 ? this : other;
  }

  /** 둘 중 강한 쪽. */
  public Confidence max(Confidence other) {
    return compareTo(other) >= 0 ? this : other;
  }

  /** {@code floor} 이상인가. */
  public boolean atLeast(Confidence floor) {
    return compareTo(floor) >= 0;
  }

  /** 출력용 소문자. */
  public String label() {
    return name().toLowerCase(Locale.ROOT);
  }
}
