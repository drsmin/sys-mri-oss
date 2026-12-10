package io.github.drsmin.sysmri.core.tuning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 그래프 전체 소견(D-102): 반복문 안 호출(N+1 추정), 실측 맞춤(문장 id = 확정, 낱말 = 추정), 기준 파일로 끄기·중요도 바꾸기.
 *
 * <pre>
 * screen ─ROUTES_TO→ svc#list ─CALLS(java.loop)→ dao#get ─EXECUTES→ q:get (SELECT … WHERE id = ?)
 *                    svc#list ─EXECUTES→ q:list (SELECT * FROM t_order WHERE nm LIKE '%'… AND st = ?, 동적)
 * </pre>
 */
class SqlTuningTest {

  private static CodeNode node(String id, NodeKind kind, Map<String, String> attrs) {
    return new CodeNode(id, kind, "test", id, id + ".java:1", attrs);
  }

  private static final CodeGraph G =
      new CodeGraph(
          List.of(
              node("screen", NodeKind.ENTRYPOINT, Map.of()),
              node("svc#list", NodeKind.FUNCTION, Map.of()),
              node("dao#get", NodeKind.FUNCTION, Map.of()),
              node(
                  "q:get",
                  NodeKind.QUERY,
                  Map.of(
                      "sql.type", "SELECT",
                      "sql.key", "order.get",
                      "text.sql", "SELECT id, nm FROM t_order WHERE id = ?")),
              node(
                  "q:list",
                  NodeKind.QUERY,
                  Map.of(
                      "sql.type",
                      "SELECT",
                      "sql.key",
                      "order.list",
                      "sql.dynamic",
                      "1",
                      "text.sql",
                      "SELECT * FROM t_order WHERE nm LIKE CONCAT('%', ?, '%') AND st = ?",
                      "sql.always",
                      "SELECT * FROM t_order")),
              node("table:T_ORDER", NodeKind.TABLE, Map.of())),
          List.of(
              new CodeEdge("screen", "svc#list", EdgeKind.ROUTES_TO),
              new CodeEdge(
                  "svc#list",
                  "dao#get",
                  EdgeKind.CALLS,
                  EdgeOrigin.STATIC,
                  Map.of("java.loop", "Svc.java:12")),
              new CodeEdge("dao#get", "q:get", EdgeKind.EXECUTES),
              new CodeEdge("svc#list", "q:list", EdgeKind.EXECUTES),
              new CodeEdge("q:get", "table:T_ORDER", EdgeKind.READS),
              new CodeEdge("q:list", "table:T_ORDER", EdgeKind.READS)));

  private static SqlTuning run(SqlStats stats, MriCriteria k) {
    return SqlTuning.of(
        G, CrudMatrix.of(new GraphQuery(G), MriReports.CRUD_OPTIONS), stats, k.sqlTuning());
  }

  private static SqlFinding find(SqlTuning t, String rule, String sql) {
    return t.findings().stream()
        .filter(f -> f.rule().id().equals(rule) && f.sql().equals(sql))
        .findFirst()
        .orElseThrow(() -> new AssertionError(rule + " " + sql + " 없음: " + t.findings()));
  }

  @Test
  void 반복문_안_호출은_두_단계_아래_SQL_까지_N플러스1_추정() {
    SqlTuning t = run(SqlStats.none(), MriCriteria.defaults());
    SqlFinding f = find(t, "loop.select", "q:get");
    assertThat(f.certainty()).isEqualTo(Certainty.INFERRED);
    assertThat(f.site()).isEqualTo("Svc.java:12");
    assertThat(f.evidence()).contains("2단계 아래");
    assertThat(t.findings())
        .noneMatch(x -> x.rule() == SqlRule.LOOP_SELECT && x.sql().equals("q:list"));
    assertThat(find(t, "select.star", "q:list").certainty()).isEqualTo(Certainty.STATEMENT);
    assertThat(find(t, "like.leading", "q:list").name()).isEqualTo("order.list");
    assertThat(t.queries()).isEqualTo(2);
    assertThat(t.findings()).isSortedAccordingTo(SqlTuning.ORDER);
  }

  @Test
  void 문장_id_로_맞춘_실측과_전체_스캔_계획은_인덱스_소견을_확정실측으로_올린다() {
    SqlStats s =
        SqlStats.parse(
            "format = sysmri-sql-stats/1\nsource = 가상\n"
                + "sql\texecs\tavg_ms\tmax_ms\trows\texamined\tplan\n"
                + "order.list\t100\t2300\t9000\t5\t500000\tTABLE ACCESS FULL T_ORDER\n"
                + "no.such\t1\t1\t1\t1\t1\t\n",
            "s.tsv");
    SqlTuning t = run(s, MriCriteria.defaults());
    assertThat(t.matched()).isEqualTo(1);
    assertThat(t.unmatched()).extracting(SqlStats.Row::sql).containsExactly("no.such");
    assertThat(t.matches()).containsEntry("q:list", "key");
    assertThat(find(t, "measured.slow", "q:list").certainty()).isEqualTo(Certainty.MEASURED);
    assertThat(find(t, "measured.fullscan", "q:list").evidence()).contains("TABLE ACCESS FULL");
    SqlFinding like = find(t, "like.leading", "q:list");
    assertThat(like.certainty()).isEqualTo(Certainty.MEASURED);
    assertThat(like.measured()).contains("평균 2,300ms").contains("문장 id 로 맞춤");
    // 인덱스와 무관한 소견은 실측 값만 붙고 확인 수준은 그대로
    assertThat(find(t, "select.star", "q:list").certainty()).isEqualTo(Certainty.STATEMENT);
    assertThat(t.stats()).containsExactly("s.tsv (가상)");
  }

  @Test
  void 슬로우_로그의_동적_SQL_은_낱말로_맞추고_추정으로_남긴다() {
    String log =
        "# Time: 2026-11-30T10:00:01Z\n"
            + "# Query_time: 1.5  Lock_time: 0.0 Rows_sent: 3  Rows_examined: 450000\n"
            + "SET timestamp=1;\n"
            + "SELECT * FROM t_order WHERE nm LIKE CONCAT('%', 'a', '%');\n"
            + "# Query_time: 2.5  Lock_time: 0.0 Rows_sent: 3  Rows_examined: 450000\n"
            + "SELECT * FROM t_order WHERE nm LIKE CONCAT('%', 'b', '%');\n";
    SqlStats s = SqlStats.parse(log, "slow.log");
    assertThat(s.rows()).hasSize(1);
    assertThat(s.rows().get(0).execs()).isEqualTo(2);
    assertThat(s.rows().get(0).avgMs()).isEqualTo(2000);
    SqlTuning t = run(s, MriCriteria.defaults());
    assertThat(t.matches()).containsEntry("q:list", "guess");
    assertThat(find(t, "measured.slow", "q:list").certainty()).isEqualTo(Certainty.INFERRED);
    assertThat(find(t, "measured.fullscan", "q:list").certainty()).isEqualTo(Certainty.INFERRED);
    assertThat(find(t, "like.leading", "q:list").certainty()).isEqualTo(Certainty.STATEMENT);

    SqlStats full =
        SqlStats.parse(
            "# Query_time: 0.2  Lock_time: 0.0 Rows_sent: 3  Rows_examined: 9\n"
                + "SELECT * FROM t_order WHERE nm LIKE CONCAT('%', 'a', '%') AND st = 'X';\n",
            "slow2.log");
    assertThat(run(full, MriCriteria.defaults()).matches()).containsEntry("q:list", "text");
  }

  @Test
  void 기준_파일로_규칙을_끄고_중요도와_느림_경계를_바꾼다() {
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\nversion = bank@1\n"
                + "sql.select.star.off = true\nsql.loop.select.level = 높음\n",
            "bank.criteria");
    SqlTuning t = run(SqlStats.none(), k);
    assertThat(t.findings()).noneMatch(f -> f.rule() == SqlRule.SELECT_STAR);
    assertThat(find(t, "loop.select", "q:get").level()).isEqualTo("높음");
    assertThat(k.isDefault()).isFalse();

    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\nsql.no.such.level = 높음\n", "x.criteria"))
        .hasMessageContaining("x.criteria:2");
    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\nsql.or.level = 아주높음\n", "y.criteria"))
        .hasMessageContaining("y.criteria:2");
  }

  @Test
  void 실측_형식_오류는_파일과_줄을_알린다() {
    assertThatThrownBy(() -> SqlStats.parse("sql\tavg_ms\nx\t1\n", "a.tsv"))
        .hasMessageContaining("a.tsv:1");
    assertThatThrownBy(
            () -> SqlStats.parse("format = sysmri-sql-stats/1\nsql\tavg_ms\nx\t빠름\n", "b.tsv"))
        .hasMessageContaining("b.tsv:3");
    assertThatThrownBy(() -> SqlStats.parse("format = other/1\n", "c.tsv"))
        .hasMessageContaining("c.tsv:1");
  }
}
