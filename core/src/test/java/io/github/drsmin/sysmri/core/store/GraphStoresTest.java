package io.github.drsmin.sysmri.core.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class GraphStoresTest {

  @Test
  void URL_스킴으로_구현을_고른다() {
    try (GraphStore store = GraphStores.open("mem:/tmp/x")) {
      assertThat(store).isInstanceOf(InMemoryGraphStore.class);
    }
  }

  @Test
  void sqlite_모듈이_없으면_무엇을_넣을지_알려_준다() {
    assertThatThrownBy(() -> GraphStores.open("sqlite:./bank.sysmri.db"))
        .isInstanceOf(StoreException.class)
        .hasMessageContaining("store-sqlite");
  }

  @Test
  void 서버_DB_URL_오류에_비밀번호를_싣지_않는다() {
    assertThatThrownBy(
            () -> GraphStores.open("jdbc:postgresql://db/sysmri?user=app&password=s3cret"))
        .isInstanceOf(StoreException.class)
        .hasMessageContaining("store-jdbc")
        .hasMessageNotContaining("s3cret");
    assertThat(GraphStores.redact("jdbc:postgresql://app:s3cret@db/sysmri"))
        .isEqualTo("jdbc:postgresql://app:***@db/sysmri");
  }

  @Test
  void 스냅샷_id_는_안전한_글자만_받는다() {
    assertThatThrownBy(() -> new SnapshotRef("bank", "v1; DROP"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SnapshotRef("", "v1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new SnapshotRef("bank", "3ac4b6f").toString()).isEqualTo("bank@3ac4b6f");
  }
}
