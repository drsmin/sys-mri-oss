package io.github.drsmin.sysmri.core.model;

/** 언어 독립 엣지 종류. 방향은 항상 from → to. */
public enum EdgeKind {
  CONTAINS,
  CALLS,
  DEPENDS_ON,
  ROUTES_TO,
  EXECUTES,
  READS,
  WRITES
}
