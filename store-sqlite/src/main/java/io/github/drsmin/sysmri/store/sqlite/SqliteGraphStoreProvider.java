package io.github.drsmin.sysmri.store.sqlite;

import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStoreProvider;
import io.github.drsmin.sysmri.core.store.StoreException;
import java.nio.file.Path;

/** {@code sqlite:<파일 경로>} URL 을 맡는다(FR-77). 예 {@code sqlite:./bank.sysmri.db}. */
public final class SqliteGraphStoreProvider implements GraphStoreProvider {

  static final String SCHEME = "sqlite:";

  @Override
  public boolean accepts(String url) {
    return url.startsWith(SCHEME);
  }

  @Override
  public GraphStore open(String url) {
    String path = url.substring(SCHEME.length());
    if (path.isBlank()) {
      throw new StoreException("sqlite: 뒤에 파일 경로를 쓴다. 예 sqlite:./bank.sysmri.db");
    }
    return SqliteGraphStore.open(Path.of(path));
  }
}
