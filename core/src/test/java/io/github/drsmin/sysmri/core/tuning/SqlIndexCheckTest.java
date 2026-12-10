package io.github.drsmin.sysmri.core.tuning;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * DDL 인덱스로 조건 컬럼 확인(D-103): 조건 컬럼 중 어느 것으로도 시작하는 인덱스가 없으면 "조건 컬럼 인덱스 없음". 별칭·조인·BETWEEN 양쪽 컬럼· 복합
 * 인덱스 2번째·동적 태그 안에만 있는 선두 조건·변경 문장 갈래, 다른 인덱스 계열 소견 근거 끝의 DDL 확인, 실행 계획 전체 스캔이면 확정(실측).
 */
class SqlIndexCheckTest {

  private static final SqlSchema DDL =
      SqlSchema.parse(
          """
          CREATE TABLE TB_ACCT (ACCT_NO VARCHAR2(14), CUST_NO VARCHAR2(10), STATUS CHAR(2), OPEN_DT CHAR(8),
            CONSTRAINT PK_ACCT PRIMARY KEY (ACCT_NO));
          CREATE TABLE TB_CUST (CUST_NO VARCHAR2(10) PRIMARY KEY, CUST_NM VARCHAR2(50), BIRTH_DT CHAR(8));
          CREATE TABLE TB_HIST (SEQ NUMBER, ACCT_NO VARCHAR2(14), TRN_DT CHAR(8), MEMO VARCHAR2(100),
            CONSTRAINT PK_HIST PRIMARY KEY (SEQ));
          CREATE INDEX IX_HIST_01 ON TB_HIST (TRN_DT, ACCT_NO);
          CREATE TABLE TB_FEE (MIN_AMT NUMBER, MAX_AMT NUMBER, FEE NUMBER, CONSTRAINT PK_FEE PRIMARY KEY (MIN_AMT));
          CREATE INDEX IX_LOG_01 ON TB_LOG (LOG_DT);
          """,
          "ddl.sql");

  private static CodeNode q(String id, String type, String sql, String... more) {
    Map<String, String> a = new HashMap<>(Map.of("sql.type", type, "sql.key", id, "text.sql", sql));
    for (int i = 0; i < more.length; i += 2) {
      a.put(more[i], more[i + 1]);
    }
    return new CodeNode(id, NodeKind.QUERY, "test", id, id + ".xml:1", a);
  }

  private static SqlTuning run(SqlStats stats, CodeNode... qs) {
    return SqlTuning.of(
        new CodeGraph(List.of(qs), List.of()),
        null,
        stats,
        DDL,
        MriCriteria.defaults().sqlTuning());
  }

  private static List<String> rows(SqlTuning t) {
    return t.findings().stream()
        .map(f -> f.rule().id() + "|" + f.level() + "|" + f.certainty().label() + "|" + f.name())
        .toList();
  }

  @Test
  void 선두_컬럼_조건이_없으면_소견이고_별칭_조인_BETWEEN_은_인덱스가_있으면_없다() {
    SqlTuning t =
        run(
            SqlStats.none(),
            q(
                "acct.byCust",
                "SELECT",
                "SELECT A.ACCT_NO, C.CUST_NM FROM TB_ACCT A INNER JOIN TB_CUST C ON C.CUST_NO = A.CUST_NO WHERE A.CUST_NO = ?"),
            q("acct.byNo", "SELECT", "SELECT * FROM TB_ACCT WHERE ACCT_NO = ?"),
            q("hist.byAcct", "SELECT", "SELECT H.MEMO FROM TB_HIST H WHERE H.ACCT_NO = ?"),
            q("hist.byDt", "SELECT", "SELECT MEMO FROM TB_HIST WHERE TRN_DT >= ? AND ACCT_NO = ?"),
            q(
                "fee.of",
                "SELECT",
                "SELECT FEE FROM TB_FEE R WHERE ? BETWEEN R.MIN_AMT AND R.MAX_AMT"),
            q("acct.close", "UPDATE", "UPDATE TB_ACCT SET STATUS = '09' WHERE OPEN_DT < ?"),
            q("log.byUser", "SELECT", "SELECT * FROM TB_LOG WHERE USER_ID = ?"),
            q("x.unknown", "SELECT", "SELECT * FROM TB_NONE WHERE A = ?"));
    assertThat(rows(t))
        .filteredOn(r -> r.startsWith("index.missing"))
        .containsExactlyInAnyOrder(
            "index.missing|높음|확정(문장)|acct.close",
            "index.missing|중간|확정(문장)|acct.byCust",
            "index.missing|중간|확정(문장)|hist.byAcct",
            "index.missing|중간|추정|log.byUser");
    assertThat(evidence(t, "acct.byCust"))
        .isEqualTo("TB_ACCT: 조건 컬럼 CUST_NO 로 시작하는 인덱스가 없다 · 있는 인덱스 PK_ACCT(ACCT_NO)");
    assertThat(evidence(t, "hist.byAcct")).contains("ACCT_NO 는 IX_HIST_01(TRN_DT, ACCT_NO) 의 2번째");
    assertThat(t.ddl()).isEqualTo("ddl.sql · 테이블 5 · 인덱스 6");
  }

  @Test
  void 선두_컬럼_조건이_동적_태그_안에만_있으면_추정_갈래_optional() {
    SqlTuning t =
        run(
            SqlStats.none(),
            q(
                "hist.search",
                "SELECT",
                "SELECT MEMO FROM TB_HIST WHERE ACCT_NO = ? AND TRN_DT >= ?",
                "sql.dynamic",
                "1",
                "sql.always",
                "SELECT MEMO FROM TB_HIST WHERE ACCT_NO = ?"));
    assertThat(rows(t)).containsExactly("index.missing|참고|추정|hist.search");
    assertThat(evidence(t, "hist.search"))
        .contains("늘 붙는 조건 ACCT_NO", "IX_HIST_01(TRN_DT, ACCT_NO) 의 선두 컬럼 조건은 동적 태그 안에만");
  }

  @Test
  void 다른_인덱스_계열_소견_근거에_DDL_확인을_붙이고_전체_스캔_계획이면_확정실측() {
    SqlStats plan =
        SqlStats.parse(
            "format = sysmri-sql-stats/1\nsql\tplan\nhist.byAcct\tTABLE ACCESS FULL TB_HIST\n",
            "p.tsv");
    SqlTuning t =
        run(
            plan,
            q("hist.byAcct", "SELECT", "SELECT H.MEMO FROM TB_HIST H WHERE H.ACCT_NO = ?"),
            q(
                "cust.like",
                "SELECT",
                "SELECT CUST_NM FROM TB_CUST WHERE CUST_NO = ? OR CUST_NM LIKE CONCAT('%', ?)"));
    assertThat(rows(t)).contains("index.missing|중간|확정(실측)|hist.byAcct");
    assertThat(evidence(t, "cust.like", SqlRule.OR_CONDITION))
        .endsWith("DDL: TB_CUST.CUST_NO → PK(CUST_NO) 1번째, TB_CUST.CUST_NM 인덱스 없음");
  }

  @Test
  void DDL_이_없으면_소견도_근거도_예전_그대로() {
    CodeNode n = q("hist.byAcct", "SELECT", "SELECT H.MEMO FROM TB_HIST H WHERE H.ACCT_NO <> ?");
    SqlTuning without =
        SqlTuning.of(
            new CodeGraph(List.of(n), List.of()),
            null,
            SqlStats.none(),
            MriCriteria.defaults().sqlTuning());
    assertThat(without.ddl()).isEmpty();
    assertThat(without.findings()).extracting(f -> f.rule().id()).containsExactly("negation");
    assertThat(without.findings().get(0).evidence()).doesNotContain("DDL");
  }

  private static String evidence(SqlTuning t, String name) {
    return evidence(t, name, SqlRule.INDEX_MISSING);
  }

  private static String evidence(SqlTuning t, String name, SqlRule rule) {
    return t.findings().stream()
        .filter(f -> f.name().equals(name) && f.rule() == rule)
        .findFirst()
        .orElseThrow()
        .evidence();
  }
}
