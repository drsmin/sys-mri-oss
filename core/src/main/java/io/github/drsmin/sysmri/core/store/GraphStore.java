package io.github.drsmin.sysmri.core.store;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.List;
import java.util.Optional;

/**
 * 그래프 저장소 SPI(FR-70, D-010·D-011). 소비자(mcp·web·cli)는 이 인터페이스만 안다. 구현은 {@code store-<이름>} 모듈에 두고
 * {@link GraphStoreProvider} 로 등록한다. 모든 구현은 core 의 {@code GraphStoreContract} 를 통과해야 한다(FR-78).
 *
 * <p>탐색(영향도·경로·이웃)은 저장소가 아니라 {@link #load} 로 올린 메모리 {@link CodeGraph} 가 한다. 저장소는 저장·읽기· 검색만 맡는다.
 */
public interface GraphStore extends AutoCloseable {

  /** 스냅샷을 통째로 저장한다. 같은 {@code ref} 가 있으면 원자적으로 바꾼다(반쯤 쓰인 상태는 보이지 않는다). */
  SnapshotInfo save(SnapshotRef ref, CodeGraph graph);

  /** 저장된 스냅샷을 읽는다. 없으면 빈 값. */
  Optional<CodeGraph> load(SnapshotRef ref);

  /** 스냅샷 목록. {@code systemId} 가 null 이면 전부. 시스템·스냅샷 id 순. */
  List<SnapshotInfo> snapshots(String systemId);

  /** 스냅샷을 지운다. 지웠으면 참. */
  boolean delete(SnapshotRef ref);

  /** 전문검색(FR-28). 규칙은 {@link SearchFields}. 결과는 노드 id·필드 이름 순, 최대 {@code limit} 건. */
  Limited<SearchHit> search(SnapshotRef ref, String text, int limit);

  /** 조건 검색(FR-29). */
  Limited<CodeNode> findNodes(SnapshotRef ref, NodeQuery query);

  @Override
  void close();
}
