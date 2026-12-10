package io.github.drsmin.sysmri.core.store;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 계약의 기준 구현: SQL 없이 {@link SearchFields} 규칙을 글자 그대로 따른다. SQLite 구현과 이 구현이 같은 계약을 통과하면 계약이 특정 DB 의
 * 우연한 동작에 기대지 않는다는 뜻이다. "디렉터리"별로 내용을 나눠 다시 열기를 흉내 낸다.
 */
final class InMemoryGraphStore implements GraphStore {

  private static final Map<Path, Map<SnapshotRef, Saved>> DISKS = new ConcurrentHashMap<>();

  private record Saved(CodeGraph graph, SnapshotInfo info) {}

  private final Map<SnapshotRef, Saved> data;

  InMemoryGraphStore(Path dir) {
    this.data = DISKS.computeIfAbsent(dir, d -> new ConcurrentHashMap<>());
  }

  @Override
  public SnapshotInfo save(SnapshotRef ref, CodeGraph graph) {
    SnapshotInfo info =
        new SnapshotInfo(ref, Instant.now(), graph.nodes().size(), graph.edges().size());
    data.put(ref, new Saved(graph, info));
    return info;
  }

  @Override
  public Optional<CodeGraph> load(SnapshotRef ref) {
    return Optional.ofNullable(data.get(ref)).map(Saved::graph);
  }

  @Override
  public List<SnapshotInfo> snapshots(String systemId) {
    return data.values().stream()
        .map(Saved::info)
        .filter(i -> systemId == null || i.ref().systemId().equals(systemId))
        .sorted(
            Comparator.comparing((SnapshotInfo i) -> i.ref().systemId())
                .thenComparing(i -> i.ref().snapshotId()))
        .toList();
  }

  @Override
  public boolean delete(SnapshotRef ref) {
    return data.remove(ref) != null;
  }

  @Override
  public Limited<SearchHit> search(SnapshotRef ref, String text, int limit) {
    List<String> terms = terms(text);
    List<SearchHit> hits = new ArrayList<>();
    if (!terms.isEmpty()) {
      for (CodeNode node : sortedNodes(ref)) {
        SearchFields.of(node)
            .forEach(
                (field, value) -> {
                  String folded = value.toLowerCase(Locale.ROOT);
                  if (terms.stream().allMatch(folded::contains)) {
                    hits.add(new SearchHit(node, field));
                  }
                });
      }
    }
    return Limited.of(hits.subList(0, Math.min(hits.size(), limit + 1)), limit);
  }

  @Override
  public Limited<CodeNode> findNodes(SnapshotRef ref, NodeQuery q) {
    List<CodeNode> found =
        sortedNodes(ref).stream()
            .filter(n -> q.kinds().isEmpty() || q.kinds().contains(n.kind()))
            .filter(n -> q.languages().isEmpty() || q.languages().contains(n.language()))
            .filter(n -> q.locationPrefix() == null || n.location().startsWith(q.locationPrefix()))
            .filter(n -> n.attributes().entrySet().containsAll(q.attributes().entrySet()))
            .limit(q.limit() + 1L)
            .toList();
    return Limited.of(found, q.limit());
  }

  @Override
  public void close() {
    // 메모리라 닫을 것이 없다.
  }

  private List<CodeNode> sortedNodes(SnapshotRef ref) {
    return load(ref).map(g -> List.copyOf(new TreeMap<>(g.nodes()).values())).orElse(List.of());
  }

  private static List<String> terms(String text) {
    return List.of(text.trim().split("\\s+")).stream()
        .filter(t -> !t.isEmpty())
        .map(t -> t.toLowerCase(Locale.ROOT))
        .toList();
  }

  /** {@code mem:} URL 을 맡는 테스트용 공급자. */
  public static final class Provider implements GraphStoreProvider {
    @Override
    public boolean accepts(String url) {
      return url.startsWith("mem:");
    }

    @Override
    public GraphStore open(String url) {
      return new InMemoryGraphStore(Path.of(url.substring("mem:".length())));
    }
  }
}
