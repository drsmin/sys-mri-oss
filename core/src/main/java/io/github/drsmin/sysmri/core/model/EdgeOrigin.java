package io.github.drsmin.sysmri.core.model;

/** 엣지가 어디서 왔나(FR-97). v1 분석기는 모두 {@link #STATIC}, 런타임 추적(13주 이후)이 {@link #RUNTIME} 을 쓴다. */
public enum EdgeOrigin {
  /** 소스를 읽어서 찾은 엣지. */
  STATIC,
  /** 실행 중 관측한 엣지. */
  RUNTIME
}
