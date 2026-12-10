package io.github.drsmin.sysmri.core.store;

/**
 * 저장소 구현을 찾는 SPI(FR-77). {@code
 * META-INF/services/io.github.drsmin.sysmri.core.store.GraphStoreProvider} 에 등록하면 {@link
 * GraphStores#open} 이 URL 로 고른다.
 */
public interface GraphStoreProvider {

  /** 이 구현이 맡는 URL 인가(예 {@code sqlite:} 로 시작). */
  boolean accepts(String url);

  /** 저장소를 연다. 스키마가 없으면 만들고, 오래됐으면 올린다. */
  GraphStore open(String url);
}
