package io.github.drsmin.sysmri.core.pattern;

/**
 * 패턴에서 어긋난 단계(FR-82).
 *
 * @param type 누락·추가·순서
 * @param stage 단계 이름
 * @param ref 관측 쪽 노드 id(누락이면 빈 문자열)
 * @param location 관측 쪽 근거 위치(누락이면 빈 문자열)
 */
public record Deviation(Type type, String stage, String ref, String location) {

  /** 어긋남 종류. */
  public enum Type {
    /** 패턴의 필수 단계가 경로에 없다. */
    MISSING,
    /** 패턴에 없는 단계가 경로에 있다. */
    EXTRA,
    /** 단계는 있으나 순서가 다르다. */
    ORDER
  }

  /** 사람이 읽는 한 줄: {@code "SERVICE 누락"}. */
  public String label() {
    return stage
        + switch (type) {
          case MISSING -> " 누락";
          case EXTRA -> " 추가";
          case ORDER -> " 순서 다름";
        };
  }
}
