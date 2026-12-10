package io.github.drsmin.sysmri.core.model;

import java.util.Map;
import java.util.Objects;

/**
 * 그래프 엣지. 한 그래프 안에서 {@link #key()}(from·kind·to)는 유일하다 — 같은 쌍의 호출이 여러 번 있어도 한 줄이고, 근거 위치는
 * attributes 에 남긴다.
 *
 * @param from 출발 노드 id
 * @param to 도착 노드 id
 * @param kind 언어 독립 종류
 * @param origin 정적 분석인지 런타임 관측인지(FR-97)
 * @param attributes 추가 정보(예 {@code tx.code}, {@code location}). 키는 소문자 점 표기
 */
public record CodeEdge(
    String from, String to, EdgeKind kind, EdgeOrigin origin, Map<String, String> attributes) {

  public CodeEdge {
    Objects.requireNonNull(from, "from");
    Objects.requireNonNull(to, "to");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(origin, "origin");
    attributes = Map.copyOf(attributes);
  }

  /** 정적 분석 엣지, 추가 정보 없음. */
  public CodeEdge(String from, String to, EdgeKind kind) {
    this(from, to, kind, EdgeOrigin.STATIC, Map.of());
  }

  /** 그래프 안에서 엣지를 가리키는 키. */
  public Key key() {
    return new Key(from, kind, to);
  }

  /** 엣지 키: from·kind·to. */
  public record Key(String from, EdgeKind kind, String to) {}
}
