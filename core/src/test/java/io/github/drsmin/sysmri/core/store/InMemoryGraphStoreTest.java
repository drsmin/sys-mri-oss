package io.github.drsmin.sysmri.core.store;

import java.nio.file.Path;

class InMemoryGraphStoreTest extends GraphStoreContract {

  @Override
  protected GraphStore open(Path dir) {
    return GraphStores.open("mem:" + dir);
  }
}
