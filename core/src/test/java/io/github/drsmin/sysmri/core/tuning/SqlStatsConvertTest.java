package io.github.drsmin.sysmri.core.tuning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 운영 성능 자료 → {@code sysmri-sql-stats/1}(D-103). 시험 자료는 모두 지어낸 가상 예시다(실제 운영 값이 아니다): Oracle AWR
 * 텍스트·HTML, 실행 계획 모음(Oracle·MySQL·PostgreSQL), V$SQL·pg_stat_statements·MySQL 다이제스트 CSV.
 */
class SqlStatsConvertTest {

  private static String res(String name) throws IOException {
    try (InputStream in = SqlStatsConvertTest.class.getResourceAsStream(name)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static final String HIST =
      "SELECT H.TRN_SEQ AS trnSeq, H.FROM_ACCT_NO AS fromAcctNo, H.TO_ACCT_NO AS toAcctNo, H.AMOUNT AS amount,"
          + " H.MEMO AS memo FROM TB_TRANSFER_HIST H WHERE (H.FROM_ACCT_NO = ? OR H.TO_ACCT_NO = ?) AND H.TRN_DTM >="
          + " TO_DATE(?, 'YYYYMMDD') AND H.TRN_DTM < TO_DATE(?, 'YYYYMMDD') + 1 ORDER BY H.TRN_SEQ DESC";

  private static CodeNode q(String id, String sql) {
    return new CodeNode(
        id,
        NodeKind.QUERY,
        "test",
        id,
        id + ".xml:1",
        Map.of("sql.type", "SELECT", "sql.key", id, "text.sql", sql));
  }

  private static final CodeGraph G =
      new CodeGraph(
          List.of(
              q("transfer.selectTransferHistList", HIST),
              q(
                  "account.selectAccountList",
                  "SELECT A.ACCT_NO FROM TB_ACCOUNT A WHERE A.CUST_NO = ?"),
              q(
                  "transfer.selectVipGrade",
                  "SELECT G.GRADE_CD FROM TB_VIP_GRADE G INNER JOIN TB_ACCOUNT A ON A.CUST_NO = G.CUST_NO WHERE A.ACCT_NO = ?"),
              q(
                  "account.selectCustomerCount",
                  "SELECT COUNT(*) FROM TB_CUSTOMER WHERE CUST_NO = ?"),
              q(
                  "transfer.selectFeeRule",
                  "SELECT R.FEE_AMT FROM TB_FEE_RULE R WHERE ? BETWEEN R.MIN_AMT AND R.MAX_AMT")),
          List.of());

  @Test
  void AWR_텍스트는_SQL_Id_로_표를_합치고_끊긴_원문도_SQL_에_맞는다() throws IOException {
    String text = res("awr-sample.txt");
    assertThat(SqlStatsConvert.detect(text)).isEqualTo("awr");
    List<SqlStats.Row> rows = SqlStatsConvert.convert(text, "awr.txt").rows();
    assertThat(rows).hasSize(2);
    SqlStats.Row r = rows.get(0);
    assertThat(r.execs()).isEqualTo(900);
    assertThat(r.avgMs()).isCloseTo(2033.9, org.assertj.core.data.Offset.offset(0.1));
    assertThat(r.rows()).isEqualTo(30.0);
    assertThat(r.where()).isEqualTo("awr.txt:1 (3kq7x9w2m1ab4)");
    SqlTuning t =
        SqlTuning.of(G, null, SqlStats.parse(text, "awr.txt"), MriCriteria.defaults().sqlTuning());
    assertThat(t.stats()).containsExactly("awr.txt (Oracle AWR)");
    assertThat(t.matches()).containsEntry("transfer.selectTransferHistList", "text");
    assertThat(t.unmatched()).hasSize(1);
    assertThat(t.findings())
        .extracting(f -> f.rule().id() + "|" + f.certainty().label())
        .contains("measured.slow|확정(실측)");
  }

  @Test
  void AWR_HTML_은_표_머리_글자로_읽는다() {
    String html =
        """
        <html><body><h3>SQL ordered by Elapsed Time</h3>
        <table border="0" summary="This table displays top SQL by elapsed time">
        <tr><th>Elapsed Time (s)</th><th>Executions</th><th>Elapsed Time per Exec (s)</th><th>SQL Id</th><th>SQL Module</th><th>SQL Text</th></tr>
        <tr><td>12.0</td><td>3,000</td><td>0.00</td><td><a href="#abcd1234efgh5">abcd1234efgh5</a></td><td>JDBC</td><td>SELECT COUNT(*) FROM TB_CUSTOMER WHER</td></tr>
        </table>
        <h3>Complete List of SQL Text</h3>
        <table border="0" summary="This table displays the text of the SQL statements which have been referred to in the report">
        <tr><th>SQL Id</th><th>SQL Text</th></tr>
        <tr><td><a name="abcd1234efgh5"></a>abcd1234efgh5</td><td>SELECT COUNT(*) FROM TB_CUSTOMER WHERE CUST_NO = :B1 AND 1 &lt; 2</td></tr>
        </table></body></html>
        """;
    assertThat(SqlStatsConvert.detect("WORKLOAD REPOSITORY report\n" + html)).isEqualTo("awr");
    List<SqlStats.Row> rows = SqlStatsConvert.convert(html, "awr.html").rows();
    assertThat(rows)
        .singleElement()
        .satisfies(
            r -> {
              assertThat(r.text())
                  .isEqualTo("SELECT COUNT(*) FROM TB_CUSTOMER WHERE CUST_NO = :B1 AND 1 < 2");
              assertThat(r.execs()).isEqualTo(3000);
              assertThat(r.avgMs()).isEqualTo(4.0);
            });
  }

  @Test
  void 실행_계획_모음은_표시_줄_EXPLAIN_문장으로_SQL_을_정하고_접근_경로만_추린다() throws IOException {
    List<SqlStats.Row> rows =
        SqlStatsConvert.convert(res("explain-sample.txt"), "plans.txt").rows();
    assertThat(rows)
        .extracting(r -> r.sql() + "|" + r.plan())
        .containsExactly(
            "account.selectAccountList|TABLE ACCESS FULL TB_ACCOUNT, INDEX UNIQUE SCAN PK_CUSTOMER",
            "null|type=const A (key PRIMARY), type=eq_ref G (key PRIMARY)",
            "null|Index Only Scan using pk_customer on tb_customer");
    assertThat(rows.get(2).avgMs()).isEqualTo(0.058);
    assertThat(rows.get(2).rows()).isEqualTo(1.0);
    SqlTuning t =
        SqlTuning.of(
            G,
            null,
            SqlStats.parse(res("explain-sample.txt"), "plans.txt"),
            MriCriteria.defaults().sqlTuning());
    assertThat(t.matches())
        .containsEntry("account.selectAccountList", "key")
        .containsEntry("transfer.selectVipGrade", "text")
        .containsEntry("account.selectCustomerCount", "text");
    assertThat(t.findings())
        .filteredOn(f -> f.rule().id().startsWith("measured"))
        .extracting(f -> f.rule().id() + "|" + f.name())
        .containsExactly("measured.fullscan|account.selectAccountList");
  }

  @Test
  void 성능_뷰_CSV_는_열_이름으로_단위를_맞춘다() throws IOException {
    SqlStats.Row ora = SqlStatsConvert.convert(res("vsql-sample.csv"), "vsql.csv").rows().get(0);
    assertThat(ora.execs()).isEqualTo(900);
    assertThat(ora.avgMs()).isCloseTo(2033.9, org.assertj.core.data.Offset.offset(0.1)); // µs 합계
    assertThat(ora.rows()).isEqualTo(30.0);
    SqlStats.Row pg =
        SqlStatsConvert.convert(res("pg-stat-statements-sample.csv"), "pg.csv").rows().get(0);
    assertThat(pg.avgMs()).isEqualTo(0.238);
    assertThat(pg.maxMs()).isEqualTo(12.1);
    assertThat(pg.rows()).isEqualTo(1.0);
    SqlStats.Row my =
        SqlStatsConvert.convert(res("mysql-digest-sample.csv"), "my.csv").rows().get(0);
    assertThat(my.text())
        .isEqualTo("SELECT R.FEE_AMT FROM TB_FEE_RULE R WHERE ? BETWEEN R.MIN_AMT AND R.MAX_AMT");
    assertThat(my.avgMs()).isEqualTo(0.2); // ps
    assertThat(my.examined()).isEqualTo(2000.0);
    SqlTuning t =
        SqlTuning.of(
            G,
            null,
            SqlStats.load(
                List.of(
                    path("vsql-sample.csv"),
                    path("pg-stat-statements-sample.csv"),
                    path("mysql-digest-sample.csv"))),
            MriCriteria.defaults().sqlTuning());
    assertThat(t.matches())
        .containsOnlyKeys(
            "transfer.selectTransferHistList",
            "account.selectCustomerCount",
            "transfer.selectFeeRule");
    assertThat(t.unmatched()).hasSize(1);
  }

  @Test
  void 바꾼_표를_다시_읽으면_같고_문장_id_를_채울_수_있다() throws IOException {
    List<SqlStats.Row> rows = SqlStatsConvert.convert(res("vsql-sample.csv"), "vsql.csv").rows();
    List<SqlStats.Row> keyed = SqlStatsConvert.fillKeys(rows, G);
    assertThat(keyed.get(0).sql()).isEqualTo("transfer.selectTransferHistList");
    assertThat(keyed.get(1).sql()).isNull();
    String tsv = SqlStatsConvert.write(keyed, "운영 V$SQL (가상 예시)");
    assertThat(tsv).startsWith("format = sysmri-sql-stats/1\nsource = 운영 V$SQL (가상 예시)\n");
    SqlStats back = SqlStats.parse(tsv, "back.tsv");
    assertThat(back.source()).containsExactly("back.tsv (운영 V$SQL (가상 예시))");
    assertThat(back.rows().get(0).sql()).isEqualTo("transfer.selectTransferHistList");
    assertThat(back.rows().get(0).execs()).isEqualTo(900);
    assertThat(back.rows().get(0).where()).isEqualTo("back.tsv:4 ← vsql.csv:2 (3kq7x9w2m1ab4)");
  }

  @Test
  void 모르는_형식은_파일_이름과_함께_알린다() {
    assertThat(SqlStatsConvert.detect("hello\nworld")).isNull();
    assertThatThrownBy(() -> SqlStatsConvert.convert("hello", "x.txt"))
        .hasMessageStartingWith("x.txt 형식을 모른다");
    // format 줄을 빠뜨린 우리 표는 CSV 로 보지 않는다(파일:줄 오류)
    assertThatThrownBy(() -> SqlStats.parse("sql\tavg_ms\n", "bad.tsv"))
        .hasMessageStartingWith("bad.tsv:1");
  }

  private static java.nio.file.Path path(String name) {
    try {
      return java.nio.file.Path.of(SqlStatsConvertTest.class.getResource(name).toURI());
    } catch (java.net.URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }
}
