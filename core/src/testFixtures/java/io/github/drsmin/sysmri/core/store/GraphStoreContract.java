package io.github.drsmin.sysmri.core.store;

import static io.github.drsmin.sysmri.core.store.SampleGraphs.CONTROLLER;
import static io.github.drsmin.sysmri.core.store.SampleGraphs.SCREEN;
import static io.github.drsmin.sysmri.core.store.SampleGraphs.SELECT_SQL;
import static io.github.drsmin.sysmri.core.store.SampleGraphs.SERVICE;
import static io.github.drsmin.sysmri.core.store.SampleGraphs.SQL;
import static io.github.drsmin.sysmri.core.store.SampleGraphs.TABLE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.GraphDump;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 모든 {@link GraphStore} 구현이 통과해야 하는 계약(FR-78). 구현 모듈의 테스트가 이 클래스를 상속하고 {@link #open(Path)} 만 채운다.
 * 서버 DB 구현은 Testcontainers 로 같은 묶음을 돈다.
 */
public abstract class GraphStoreContract {

  protected static final SnapshotRef BANK_V1 = new SnapshotRef("bank", "v1");
  protected static final SnapshotRef BANK_V2 = new SnapshotRef("bank", "v2");
  protected static final SnapshotRef CARD_V1 = new SnapshotRef("card", "v1");

  @TempDir protected Path dir;
  protected GraphStore store;

  /** {@code dir} 안에 저장소를 연다. 같은 {@code dir} 로 다시 열면 같은 내용이 보여야 한다. */
  protected abstract GraphStore open(Path dir);

  @BeforeEach
  void openStore() {
    store = open(dir);
  }

  @AfterEach
  void closeStore() {
    store.close();
  }

  // ── 쓰기·읽기 ──

  @Test
  void 저장한_그래프를_덤프까지_그대로_읽는다() {
    CodeGraph graph = SampleGraphs.bank();

    SnapshotInfo info = store.save(BANK_V1, graph);

    assertThat(info.nodeCount()).isEqualTo(7);
    assertThat(info.edgeCount()).isEqualTo(6);
    assertThat(GraphDump.of(store.load(BANK_V1).orElseThrow())).isEqualTo(GraphDump.of(graph));
  }

  @Test
  void 입력_순서가_달라도_덤프가_같다() {
    store.save(BANK_V1, SampleGraphs.bankShuffled(1));
    String first = GraphDump.of(store.load(BANK_V1).orElseThrow());
    store.save(BANK_V1, SampleGraphs.bankShuffled(42));
    String second = GraphDump.of(store.load(BANK_V1).orElseThrow());

    assertThat(second).isEqualTo(first).isEqualTo(GraphDump.of(SampleGraphs.bank()));
  }

  @Test
  void 빈_그래프도_저장한다() {
    store.save(BANK_V1, new CodeGraph(List.of(), List.of()));

    assertThat(store.load(BANK_V1).orElseThrow().nodes()).isEmpty();
  }

  @Test
  void 같은_스냅샷에_다시_저장하면_통째로_바꾼다() {
    store.save(BANK_V1, SampleGraphs.bank());
    store.save(BANK_V1, SampleGraphs.manyFunctions(3));

    CodeGraph loaded = store.load(BANK_V1).orElseThrow();
    assertThat(loaded.nodes()).hasSize(3).doesNotContainKey(SCREEN);
    assertThat(loaded.edges()).isEmpty();
    assertThat(store.search(BANK_V1, "이체", 10).items()).isEmpty();
  }

  @Test
  void 시스템과_스냅샷은_서로_섞이지_않는다() {
    store.save(BANK_V1, SampleGraphs.bank());
    store.save(BANK_V2, SampleGraphs.manyFunctions(2));
    store.save(CARD_V1, SampleGraphs.manyFunctions(5));

    assertThat(store.load(BANK_V1).orElseThrow().nodes()).hasSize(7);
    assertThat(store.load(BANK_V2).orElseThrow().nodes()).hasSize(2);
    assertThat(store.load(CARD_V1).orElseThrow().nodes()).hasSize(5);
    assertThat(store.search(CARD_V1, "TB_ACCOUNT", 10).items()).isEmpty();
  }

  @Test
  void 없는_스냅샷은_빈_값이다() {
    assertThat(store.load(BANK_V1)).isEmpty();
    assertThat(store.search(BANK_V1, "TB_ACCOUNT", 10).items()).isEmpty();
    assertThat(store.findNodes(BANK_V1, NodeQuery.all()).items()).isEmpty();
  }

  @Test
  void 스냅샷_목록은_시스템과_스냅샷_id_순이다() {
    store.save(CARD_V1, SampleGraphs.manyFunctions(1));
    store.save(BANK_V2, SampleGraphs.manyFunctions(2));
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(store.snapshots(null))
        .extracting(SnapshotInfo::ref)
        .containsExactly(BANK_V1, BANK_V2, CARD_V1);
    assertThat(store.snapshots("bank"))
        .extracting(SnapshotInfo::ref, SnapshotInfo::nodeCount, SnapshotInfo::edgeCount)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(BANK_V1, 7, 6),
            org.assertj.core.groups.Tuple.tuple(BANK_V2, 2, 0));
  }

  @Test
  void 지우면_읽기와_검색에서_사라진다() {
    store.save(BANK_V1, SampleGraphs.bank());
    store.save(BANK_V2, SampleGraphs.bank());

    assertThat(store.delete(BANK_V1)).isTrue();
    assertThat(store.delete(BANK_V1)).isFalse();

    assertThat(store.load(BANK_V1)).isEmpty();
    assertThat(store.search(BANK_V1, "TB_ACCOUNT", 10).items()).isEmpty();
    assertThat(store.snapshots(null)).extracting(SnapshotInfo::ref).containsExactly(BANK_V2);
    assertThat(store.load(BANK_V2)).isPresent();
  }

  @Test
  void 다시_열어도_남아_있다() {
    store.save(BANK_V1, SampleGraphs.bank());
    store.close();

    store = open(dir);

    assertThat(GraphDump.of(store.load(BANK_V1).orElseThrow()))
        .isEqualTo(GraphDump.of(SampleGraphs.bank()));
    assertThat(store.search(BANK_V1, "Transfer", 10).items()).isNotEmpty();
  }

  @Test
  void 대량_저장도_왕복한다() {
    CodeGraph graph = SampleGraphs.manyFunctions(2_000);

    store.save(BANK_V1, graph);

    assertThat(GraphDump.of(store.load(BANK_V1).orElseThrow())).isEqualTo(GraphDump.of(graph));
  }

  // ── 전문검색 (FR-28) ──

  @Test
  void 이름_중간_낱말을_대소문자_없이_찾는다() {
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(ids(store.search(BANK_V1, "transfer", 50))).contains(SERVICE, CONTROLLER);
    assertThat(store.search(BANK_V1, "transfer", 50).items())
        .anySatisfy(
            h -> {
              assertThat(h.node().id()).isEqualTo(SERVICE);
              assertThat(h.field()).isEqualTo("name");
            });
  }

  @Test
  void SQL_본문의_컬럼명으로_찾는다() {
    store.save(BANK_V1, SampleGraphs.bank());

    List<SearchHit> hits = store.search(BANK_V1, "BAL_AMT", 50).items();

    assertThat(hits)
        .extracting(h -> h.node().id(), SearchHit::field)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(SELECT_SQL, "text.sql"),
            org.assertj.core.groups.Tuple.tuple(SQL, "text.sql"));
  }

  @Test
  void 한국어_주석과_리터럴로_찾는다() {
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(ids(store.search(BANK_V1, "이체", 50))).containsExactly(SERVICE, SCREEN);
    assertThat(store.search(BANK_V1, "입금 계좌", 50).items())
        .extracting(SearchHit::field)
        .containsExactly("text.comment");
  }

  @Test
  void 여러_낱말은_한_필드에_모두_있어야_맞는다() {
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(ids(store.search(BANK_V1, "UPDATE ACNO", 50))).containsExactly(SQL);
    assertThat(store.search(BANK_V1, "UPDATE 이체", 50).items()).isEmpty();
  }

  @Test
  void 두_글자_이하_낱말도_찾는다() {
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(ids(store.search(BANK_V1, "Tb", 50))).contains(TABLE, SQL);
    assertThat(ids(store.search(BANK_V1, "계좌 Ac", 50))).doesNotContain(TABLE);
  }

  @Test
  void 검색어의_특수문자는_그냥_글자다() {
    store.save(BANK_V1, SampleGraphs.bank());

    for (String odd : List.of("\"", "*", "(", "AND", "-#amt#", "%", "_", "NEAR(a b)", "'; DROP")) {
      assertThat(store.search(BANK_V1, odd, 10)).isNotNull();
    }
    assertThat(ids(store.search(BANK_V1, "#amt#", 10))).containsExactly(SQL);
    assertThat(ids(store.search(BANK_V1, "/transfer/submit.do", 10))).containsExactly(SCREEN);
    assertThat(store.search(BANK_V1, "B%T", 10).items()).isEmpty();
  }

  @Test
  void 빈_검색어는_빈_결과다() {
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(store.search(BANK_V1, "   ", 10).items()).isEmpty();
  }

  @Test
  void 검색_상한을_넘으면_잘림을_표시한다() {
    store.save(BANK_V1, SampleGraphs.manyFunctions(30));

    Limited<SearchHit> limited = store.search(BANK_V1, "Batch", 10);
    Limited<SearchHit> all = store.search(BANK_V1, "Batch", 100);

    assertThat(limited.items()).hasSize(10);
    assertThat(limited.truncated()).isTrue();
    assertThat(all.items()).hasSize(30);
    assertThat(all.truncated()).isFalse();
    assertThat(limited.items()).isEqualTo(all.items().subList(0, 10));
  }

  // ── 조건 검색 (FR-29) ──

  @Test
  void 종류와_언어로_거른다() {
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(
            nodeIds(
                store.findNodes(
                    BANK_V1, NodeQuery.all().withKinds(NodeKind.QUERY, NodeKind.TABLE))))
        .containsExactly(SELECT_SQL, SQL, TABLE);
    assertThat(nodeIds(store.findNodes(BANK_V1, NodeQuery.all().withLanguages("jsp"))))
        .containsExactly(SCREEN);
  }

  @Test
  void 파일_경로_접두어로_거른다() {
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(nodeIds(store.findNodes(BANK_V1, NodeQuery.all().withLocationPrefix("res/sqlmap/"))))
        .containsExactly(SELECT_SQL, SQL, TABLE);
    assertThat(store.findNodes(BANK_V1, NodeQuery.all().withLocationPrefix("res/sqlmap%")).items())
        .isEmpty();
  }

  @Test
  void attributes_조합으로_거른다() {
    store.save(BANK_V1, SampleGraphs.bank());

    assertThat(
            nodeIds(
                store.findNodes(
                    BANK_V1,
                    NodeQuery.all()
                        .withKinds(NodeKind.QUERY)
                        .withAttributes(Map.of("sql.type", "UPDATE")))))
        .containsExactly(SQL);
    assertThat(
            store
                .findNodes(
                    BANK_V1,
                    NodeQuery.all()
                        .withAttributes(Map.of("sql.type", "UPDATE", "java.visibility", "public")))
                .items())
        .isEmpty();
  }

  @Test
  void 조건_검색도_상한과_잘림을_지킨다() {
    store.save(BANK_V1, SampleGraphs.manyFunctions(30));

    Limited<CodeNode> result = store.findNodes(BANK_V1, NodeQuery.all().withLimit(5));

    assertThat(result.truncated()).isTrue();
    assertThat(nodeIds(result))
        .containsExactly(
            "java:com.bank.gen.Batch0000#run",
            "java:com.bank.gen.Batch0001#run",
            "java:com.bank.gen.Batch0002#run",
            "java:com.bank.gen.Batch0003#run",
            "java:com.bank.gen.Batch0004#run");
  }

  @Test
  void 찾은_노드는_attributes_까지_온전하다() {
    store.save(BANK_V1, SampleGraphs.bank());

    CodeNode sql =
        store.findNodes(BANK_V1, NodeQuery.all().withKinds(NodeKind.QUERY)).items().get(1);

    assertThat(sql).isEqualTo(SampleGraphs.bank().nodes().get(SQL));
  }

  private static List<String> ids(Limited<SearchHit> hits) {
    return hits.items().stream().map(h -> h.node().id()).distinct().toList();
  }

  private static List<String> nodeIds(Limited<CodeNode> nodes) {
    return nodes.items().stream().map(CodeNode::id).toList();
  }
}
