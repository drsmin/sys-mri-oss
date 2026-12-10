package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import java.util.Map;

/**
 * 경로 근거 한 칸(FR-21): 어떤 엣지를 따라왔나. 방향은 늘 엣지 방향(from → to)이다 — 영향 결과에서도 "화면 → … → 테이블" 로 읽힌다.
 *
 * @param from 출발 노드 id
 * @param kind 엣지 종류
 * @param to 도착 노드 id
 * @param location 근거 위치(파일:줄). 없으면 빈 문자열
 * @param confidence 이 엣지의 신뢰도
 * @param attributes 엣지 속성 전부(거래코드 {@code tx.code}, 주입 근거 {@code java.dispatch} 등)
 */
public record Hop(
    String from,
    EdgeKind kind,
    String to,
    String location,
    Confidence confidence,
    Map<String, String> attributes) {

  public Hop {
    attributes = Map.copyOf(attributes);
  }

  static Hop of(CodeEdge e) {
    return new Hop(
        e.from(),
        e.kind(),
        e.to(),
        e.attributes().getOrDefault("location", ""),
        Confidence.of(e),
        e.attributes());
  }

  /** 거래코드 또는 MCI 인터페이스 ID. 없으면 null. */
  public String transactionCode() {
    String tx = attributes.get("tx.code");
    return tx != null ? tx : attributes.get("mci.id");
  }
}
