package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.core.vuln.VulnExceptionStore;
import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * 예외 목록 파일(D-078)을 맥락과 맞춰 둔다. 파일이 바뀌었으면(웹에서든 손으로든) 다시 읽어 기술 스택 판정을 새로 한다. {@code store} 가 null 이면
 * 예외 목록 없이 띄운 것.
 */
final class ExceptionFiles {

  private final VulnExceptionStore store;
  private final SnapshotSystems systems;

  /** 시스템이 여럿이면(D-091) 한 목록을 연 시스템 모두에 주고, 나중에 여는 시스템에도 준다. */
  ExceptionFiles(VulnExceptionStore store, SnapshotSystems systems) {
    this.store = store;
    this.systems = systems;
    if (store != null) {
      systems.onOpen(c -> c.useVulnExceptions(store.exceptions()));
    }
  }

  /** 예외 목록을 받았나. */
  boolean configured() {
    return store != null;
  }

  VulnExceptionStore store() {
    return store;
  }

  /** 파일이 바뀌었으면 맥락에 새 목록을 준다. */
  void sync() {
    if (store == null) {
      return;
    }
    try {
      if (store.refresh()) {
        applied();
      }
    } catch (IOException e) {
      throw new UncheckedIOException("예외 목록을 다시 읽지 못했다: " + e.getMessage(), e);
    }
  }

  /** 쓰고 난 목록을 맥락에 준다. */
  void applied() {
    for (SnapshotContext c : systems.openedContexts()) {
      c.useVulnExceptions(store.exceptions());
    }
  }
}
