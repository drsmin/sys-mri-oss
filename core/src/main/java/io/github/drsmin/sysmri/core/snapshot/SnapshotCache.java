package io.github.drsmin.sysmri.core.snapshot;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 지금 스냅샷 말고 저장소에서 더 올린 스냅샷 그래프의 LRU(FR-73, D-089). 한 프로세스 서버에서는 웹 비교 화면과 MCP {@code diff_snapshots}
 * 가 같은 문맥을 나눠 쓰므로, 한쪽이 올린 그래프를 다른 쪽이 다시 읽지 않는다. 크기 0 이면 담지 않는다(그때그때 읽기 — 단독 {@code mcp}·{@code
 * serve} 의 기본). 그래프는 읽기 전용으로만 쓰인다.
 */
public final class SnapshotCache {

  private final int capacity;
  private final Map<SnapshotRef, CodeGraph> graphs = new LinkedHashMap<>(16, 0.75f, true);
  private long hits;
  private long loads;
  private long evictions;

  /**
   * @param capacity 담아 둘 그래프 수(0 이면 담지 않음)
   */
  public SnapshotCache(int capacity) {
    if (capacity < 0) {
      throw new IllegalArgumentException("스냅샷 캐시 크기는 0 이상이다: " + capacity);
    }
    this.capacity = capacity;
  }

  /** 담아 둘 그래프 수. */
  public int capacity() {
    return capacity;
  }

  /**
   * 담아 둔 것이 있으면 그것, 없으면 저장소에서 읽어 담는다(가장 오래 쓰지 않은 것을 내보낸다). 같은 스냅샷을 동시에 물어도 한 번만 읽는다.
   *
   * @return 저장소에 없으면 비어 있음(담지 않는다)
   */
  public synchronized Optional<CodeGraph> load(GraphStore store, SnapshotRef ref) {
    Objects.requireNonNull(ref, "ref");
    CodeGraph g = graphs.get(ref);
    if (g != null) {
      hits++;
      return Optional.of(g);
    }
    Optional<CodeGraph> loaded = store.load(ref);
    loads++;
    if (loaded.isPresent() && capacity > 0) {
      graphs.put(ref, loaded.get());
      while (graphs.size() > capacity) {
        SnapshotRef eldest = graphs.keySet().iterator().next();
        graphs.remove(eldest);
        evictions++;
      }
    }
    return loaded;
  }

  /** 지금 담긴 스냅샷 id(오래 쓰지 않은 것부터). */
  public synchronized List<String> held() {
    List<String> ids = new ArrayList<>();
    graphs.keySet().forEach(r -> ids.add(r.snapshotId()));
    return ids;
  }

  /** 상태({@code analysis_status}·{@code /api/status} 의 {@code cache}). */
  public synchronized Map<String, Object> stats() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("capacity", capacity);
    m.put("held", held());
    m.put("hits", hits);
    m.put("loads", loads);
    m.put("evictions", evictions);
    return m;
  }
}
