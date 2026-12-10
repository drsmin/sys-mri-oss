package io.github.drsmin.sysmri.store.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStoreContract;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SampleGraphs;
import io.github.drsmin.sysmri.core.store.StoreException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

/** SQLite 구현이 저장소 계약(FR-78)을 통과하는지 + SQLite 만의 동작. */
class SqliteGraphStoreTest extends GraphStoreContract {

  @Override
  protected GraphStore open(Path dir) {
    return GraphStores.open("sqlite:" + dir.resolve("bank.sysmri.db"));
  }

  @Test
  void URL_로_SQLite_구현을_고르고_하위_폴더를_만든다() {
    Path file = dir.resolve("nested/out/x.sysmri.db");
    try (GraphStore s = GraphStores.open("sqlite:" + file)) {
      s.save(BANK_V1, SampleGraphs.bank());
    }
    assertThat(Files.exists(file)).isTrue();
  }

  @Test
  void 경로_없는_URL은_예를_들어_알려_준다() {
    assertThatThrownBy(() -> GraphStores.open("sqlite:"))
        .isInstanceOf(StoreException.class)
        .hasMessageContaining("sqlite:./bank.sysmri.db");
  }

  @Test
  void 더_새로운_스키마의_파일은_열지_않는다() throws Exception {
    store.close();
    Path file = dir.resolve("bank.sysmri.db");
    try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file);
        Statement st = c.createStatement()) {
      st.execute("PRAGMA user_version = " + (Schema.CURRENT + 1));
    }

    assertThatThrownBy(() -> open(dir))
        .isInstanceOf(StoreException.class)
        .hasMessageContaining("새롭다");
    store = open(dir.resolve("other"));
  }

  @Test
  void 외부_도구가_읽을_수_있는_평범한_표다() throws Exception {
    store.save(BANK_V1, SampleGraphs.bank());
    try (Connection c =
            DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("bank.sysmri.db"));
        Statement st = c.createStatement();
        var rs =
            st.executeQuery(
                "SELECT count(*) FROM nodes n JOIN edges e ON e.to_id = n.node_id"
                    + " WHERE n.kind = 'TABLE' AND e.system_id = 'bank'")) {
      assertThat(rs.next()).isTrue();
      assertThat(rs.getInt(1)).isEqualTo(2);
    }
  }
}
