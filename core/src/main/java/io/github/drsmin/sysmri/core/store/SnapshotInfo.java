package io.github.drsmin.sysmri.core.store;

import java.time.Instant;
import java.util.Objects;

/** 저장된 스냅샷 요약. {@code savedAt} 은 결정론 덤프에 들어가지 않는다. */
public record SnapshotInfo(SnapshotRef ref, Instant savedAt, int nodeCount, int edgeCount) {

  public SnapshotInfo {
    Objects.requireNonNull(ref, "ref");
    Objects.requireNonNull(savedAt, "savedAt");
  }
}
