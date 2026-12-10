package io.github.drsmin.sysmri.core.model;

/**
 * 언어 독립 노드 종류. 언어별 개념은 여기 넣지 않고 가장 가까운 종류에 {@link CodeNode#attributes()} 로 덧붙인다. 종류를 늘리려면 ADR 을
 * 남긴다(docs/architecture.md §그래프 스키마).
 */
public enum NodeKind {
  /** 파일·모듈·패키지처럼 다른 노드를 담는 단위. */
  CONTAINER,
  /** 클래스·인터페이스·구조체. */
  TYPE,
  /** 메서드·함수. */
  FUNCTION,
  /** 화면·URL 진입점(JSP, 라우트 등). */
  ENTRYPOINT,
  /** SQL 문 하나. */
  QUERY,
  /** DB 테이블. */
  TABLE
}
