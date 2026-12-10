package io.github.drsmin.sysmri.core.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 빈 채로 띄워 분석이 끝날 때마다 시스템을 더하는 목록(D-139). */
class SnapshotSystemsDynamicTest {

  @Test
  void 비어서_시작하고_더한_시스템이_기본이_되고_갈아_끼우면_옛_것을_닫는다() {
    SnapshotSystems s = SnapshotSystems.dynamic();
    assertThat(s.isEmpty()).isTrue();
    assertThat(s.defaultId()).isNull();
    assertThatThrownBy(s::defaultContext).hasMessageContaining("아직 분석한 시스템이 없다");

    AtomicInteger closed = new AtomicInteger();
    s.put("a", "가", () -> new SnapshotSystems.Opened(ctx("a", "s1"), closed::incrementAndGet));
    s.put("b", null, () -> new SnapshotSystems.Opened(ctx("b", "s1"), null));
    assertThat(s.ids()).containsExactly("a", "b");
    assertThat(s.defaultId()).isEqualTo("b");
    assertThat(s.get("a").ref().snapshotId()).isEqualTo("s1");

    s.put("a", "가", () -> new SnapshotSystems.Opened(ctx("a", "s2"), null));
    assertThat(closed).hasValue(1);
    assertThat(s.defaultId()).isEqualTo("a");
    assertThat(s.ids()).containsExactly("b", "a");
    assertThat(s.get("a").ref().snapshotId()).isEqualTo("s2");
  }

  @Test
  void 띄울_때_정한_목록에는_더하지_않는다() {
    SnapshotSystems s = SnapshotSystems.single(ctx("x", "s1"));
    assertThatThrownBy(() -> s.put("y", null, () -> null))
        .isInstanceOf(IllegalStateException.class);
  }

  private static SnapshotContext ctx(String system, String snap) {
    return new SnapshotContext(
        io.github.drsmin.sysmri.core.store.GraphStores.open("mem:dyn-" + System.nanoTime()),
        new SnapshotRef(system, snap),
        new CodeGraph(java.util.List.of(), java.util.List.of()),
        null);
  }
}
