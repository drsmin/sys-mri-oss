package io.github.drsmin.sysmri.core.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SampleGraphs;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 더 올린 스냅샷 LRU(FR-73, D-089). */
class SnapshotCacheTest {

  private static final SnapshotRef A = new SnapshotRef("bank", "a");
  private static final SnapshotRef B = new SnapshotRef("bank", "b");
  private static final SnapshotRef C = new SnapshotRef("bank", "c");

  private static GraphStore store() {
    GraphStore s = GraphStores.open("mem:snapshot-cache-" + System.nanoTime());
    for (SnapshotRef r : List.of(A, B, C)) {
      s.save(r, SampleGraphs.bank());
    }
    return s;
  }

  @Test
  void 크기만큼_담고_가장_오래_쓰지_않은_것부터_내보낸다() {
    GraphStore s = store();
    SnapshotCache c = new SnapshotCache(2);
    assertThat(c.load(s, A)).isPresent();
    assertThat(c.load(s, B)).isPresent();
    assertThat(c.load(s, A).get()).isSameAs(c.load(s, A).get());
    assertThat(c.load(s, C)).isPresent(); // B 가 나간다
    assertThat(c.held()).containsExactly("a", "c");
    assertThat(c.stats())
        .containsEntry("loads", 3L)
        .containsEntry("hits", 2L)
        .containsEntry("evictions", 1L);
    assertThat(c.load(s, new SnapshotRef("bank", "zz"))).isEmpty();
    assertThat(c.held()).hasSize(2);
  }

  @Test
  void 크기_0_이면_담지_않는다() {
    GraphStore s = store();
    SnapshotCache c = new SnapshotCache(0);
    c.load(s, A);
    c.load(s, A);
    assertThat(c.held()).isEmpty();
    assertThat(c.stats()).containsEntry("loads", 2L).containsEntry("hits", 0L);
    assertThatThrownBy(() -> new SnapshotCache(-1)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void 문맥은_지금_스냅샷이면_그_그래프_아니면_캐시를_거친다() {
    GraphStore s = store();
    SnapshotContext ctx =
        new SnapshotContext(s, C, s.load(C).orElseThrow(), (Path) null).useSnapshotCache(1);
    assertThat(ctx.snapshotGraph(C).get()).isSameAs(ctx.graph());
    assertThat(ctx.snapshotGraph(A).get()).isSameAs(ctx.snapshotGraph(A).get());
    assertThat(ctx.snapshotCache().stats()).containsEntry("loads", 1L).containsEntry("hits", 1L);
    assertThat(SnapshotMaps.status(ctx)).containsKey("cache");
    assertThat(SnapshotMaps.status(ctx.useSnapshotCache(0))).doesNotContainKey("cache");
  }
}
