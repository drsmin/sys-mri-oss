package io.github.drsmin.sysmri.core.store;

import java.util.List;

/**
 * 개수 상한이 걸린 결과(FR-27). {@code truncated} 가 참이면 상한을 넘어 잘렸다 — 소비자(MCP·web)는 이걸 그대로 보여 준다.
 *
 * @param <T> 항목 타입
 */
public record Limited<T>(List<T> items, boolean truncated) {

  public Limited {
    items = List.copyOf(items);
  }

  /** 상한보다 하나 더 읽은 목록을 잘라 만든다. 구현은 {@code limit + 1} 개를 읽어 넘긴다. */
  public static <T> Limited<T> of(List<T> fetched, int limit) {
    boolean over = fetched.size() > limit;
    return new Limited<>(over ? fetched.subList(0, limit) : fetched, over);
  }
}
