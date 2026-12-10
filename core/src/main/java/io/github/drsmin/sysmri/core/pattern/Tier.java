package io.github.drsmin.sysmri.core.pattern;

/**
 * 역할 판정 근거의 세기(Q-12): 어노테이션·상속·설정·진입점 종류 &gt; 이름 접미사 &gt; 패키지. 한 노드에 여러 역할 규칙이 맞으면 센 근거가 이기고, 같은
 * 세기면 규칙 파일의 역할 순서가 이긴다.
 */
public enum Tier {
  /** 어노테이션·상속·XML 설정·노드 종류처럼 코드가 스스로 밝힌 근거. 규칙 키 {@code match.strong}. */
  STRONG("strong"),
  /** 이름 접미사·접두사. 규칙 키 {@code match.name}. */
  NAME("name"),
  /** 패키지·경로. 규칙 키 {@code match.package}. */
  PACKAGE("package");

  private final String key;

  Tier(String key) {
    this.key = key;
  }

  /** 규칙 파일 키({@code match.<key>}). */
  public String key() {
    return key;
  }

  static Tier ofKey(String key) {
    for (Tier t : values()) {
      if (t.key.equals(key)) {
        return t;
      }
    }
    throw new IllegalArgumentException("모르는 근거 세기: match." + key + " (strong·name·package)");
  }
}
