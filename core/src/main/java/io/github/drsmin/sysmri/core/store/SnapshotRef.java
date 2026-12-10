package io.github.drsmin.sysmri.core.store;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 스냅샷 주소: 어느 시스템(저장소 묶음)의 어느 분석 결과인가(FR-71). 저장소의 모든 키에 이 두 값이 들어간다 — 한 DB 에 여러 시스템·여러 시점을 함께 둘 수
 * 있게.
 *
 * @param systemId 분석 대상 시스템(예 {@code bank})
 * @param snapshotId 그 시스템의 분석 시점(예 커밋 해시, {@code 2026-11-30})
 */
public record SnapshotRef(String systemId, String snapshotId) {

  private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

  public SnapshotRef {
    check(systemId, "systemId");
    check(snapshotId, "snapshotId");
  }

  private static void check(String value, String name) {
    Objects.requireNonNull(value, name);
    if (!ID.matcher(value).matches()) {
      throw new IllegalArgumentException(
          name + " 는 영숫자로 시작하고 영숫자·._- 만 쓴다(최대 128자): '" + value + "'");
    }
  }

  @Override
  public String toString() {
    return systemId + "@" + snapshotId;
  }
}
