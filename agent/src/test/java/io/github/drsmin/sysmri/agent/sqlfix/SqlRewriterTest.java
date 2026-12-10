package io.github.drsmin.sysmri.agent.sqlfix;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.tuning.SqlSchema;
import io.github.drsmin.sysmri.core.tuning.SqlTuning;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * LLM 개선 SQL(D-104): 벤치 SQL 소견 → 프롬프트 → 응답 해석 → H2 시험 DB(벤치 schema·seed + 지어낸 행)로 결과 비교 → 다르면 다시
 * 부르기. 키 없이 정해 둔 응답으로 돈다.
 */
class SqlRewriterTest {

  private static final Path DB = Path.of("../benchmark/bank-core/db");
  private static final List<Path> SCRIPTS =
      List.of(DB.resolve("schema.sql"), DB.resolve("seed.sql"));

  /** OR 을 두 갈래 UNION 으로(TRN_SEQ 가 키라 중복이 없어 결과가 같다). */
  static final String UNION =
      """
      ```sql
      SELECT H.TRN_SEQ AS trnSeq, H.FROM_ACCT_NO AS fromAcctNo, H.TO_ACCT_NO AS toAcctNo, H.AMOUNT AS amount, H.MEMO AS memo
        FROM TB_TRANSFER_HIST H
       WHERE H.FROM_ACCT_NO = :p1 AND H.TRN_DTM >= TO_DATE(:p3, 'YYYYMMDD') AND H.TRN_DTM < TO_DATE(:p4, 'YYYYMMDD') + 1
      UNION
      SELECT H.TRN_SEQ, H.FROM_ACCT_NO, H.TO_ACCT_NO, H.AMOUNT, H.MEMO
        FROM TB_TRANSFER_HIST H
       WHERE H.TO_ACCT_NO = :p2 AND H.TRN_DTM >= TO_DATE(:p3, 'YYYYMMDD') AND H.TRN_DTM < TO_DATE(:p4, 'YYYYMMDD') + 1
       ORDER BY 1 DESC;
      ```
      ```ddl
      CREATE INDEX IX_TRH_FROM ON TB_TRANSFER_HIST (FROM_ACCT_NO, TRN_DTM)
      CREATE INDEX IX_TRH_TO ON TB_TRANSFER_HIST (TO_ACCT_NO, TRN_DTM)
      ```
      설명:
      - OR 을 두 갈래로 나눠 각 갈래가 인덱스를 타게 했다.
      - TRN_SEQ 가 기본 키라 UNION 이 행을 잃지 않는다.
      """;

  /** 한 갈래를 빠뜨린 틀린 답. */
  static final String WRONG =
      """
      ```sql
      SELECT H.TRN_SEQ, H.FROM_ACCT_NO, H.TO_ACCT_NO, H.AMOUNT, H.MEMO FROM TB_TRANSFER_HIST H
       WHERE H.FROM_ACCT_NO = :p1 AND H.TRN_DTM >= TO_DATE(:p3, 'YYYYMMDD') AND H.TRN_DTM < TO_DATE(:p4, 'YYYYMMDD') + 1
       ORDER BY H.TRN_SEQ DESC
      ```
      설명:
      - 받는 쪽 조건을 뺐다.
      """;

  static final class Scripted implements ChatModel {
    final Deque<String> replies = new ArrayDeque<>();
    final List<List<ChatTurn>> calls = new ArrayList<>();

    Scripted(String... rs) {
      replies.addAll(List.of(rs));
    }

    @Override
    public ChatReply reply(String system, List<ChatTurn> turns) {
      calls.add(List.copyOf(turns));
      return new ChatReply(replies.remove(), "end_turn", "scripted-model", 10, 5, 0);
    }

    @Override
    public String name() {
      return "scripted";
    }
  }

  private static CodeGraph bench() throws IOException {
    return ProjectAnalyzer.installed().analyze(Path.of("..", "benchmark").normalize()).graph();
  }

  private static SqlTuning tuning(CodeGraph g) {
    return SqlTuning.of(
        g,
        CrudMatrix.of(new GraphQuery(g), MriReports.CRUD_OPTIONS),
        MriCriteria.defaults().sqlTuning());
  }

  @Test
  void 결과가_같은_개선_SQL_은_같음이고_틀린_SQL_은_다름이다() {
    String original =
        SqlRewriter.named(
            "SELECT H.TRN_SEQ AS trnSeq, H.FROM_ACCT_NO AS fromAcctNo, H.TO_ACCT_NO AS toAcctNo, H.AMOUNT AS amount,"
                + " H.MEMO AS memo FROM TB_TRANSFER_HIST H WHERE (H.FROM_ACCT_NO = ? OR H.TO_ACCT_NO = ?)"
                + " AND H.TRN_DTM >= TO_DATE(?, 'YYYYMMDD') AND H.TRN_DTM < TO_DATE(?, 'YYYYMMDD') + 1"
                + " ORDER BY H.TRN_SEQ DESC");
    assertThat(original).contains(":p1 OR", ":p2)", "TO_DATE(:p3", "TO_DATE(:p4");
    try (SqlEquivalence eq = new SqlEquivalence(SCRIPTS, 20, 4)) {
      SqlCheck same = eq.check(original, SqlRewriter.parse(UNION).sql());
      assertThat(same.status()).as(same.label()).isEqualTo(SqlCheck.Status.SAME);
      assertThat(same.rows()).isPositive();
      assertThat(eq.setupNote()).contains("테이블 6개").doesNotContain("못 돌린");

      SqlCheck diff = eq.check(original, SqlRewriter.parse(WRONG).sql());
      assertThat(diff.status()).as(diff.label()).isEqualTo(SqlCheck.Status.DIFFERENT);
      assertThat(diff.retry()).isTrue();

      assertThat(eq.check(original, "SELECT NO_SUCH FROM TB_TRANSFER_HIST").status())
          .isEqualTo(SqlCheck.Status.FAILED);
      assertThat(eq.check(original, "SELECT * FROM TB_TRANSFER_HIST WHERE TRN_SEQ = :p9").detail())
          .contains(":p9");
      assertThat(eq.check("SELECT * FROM __DYN__", "SELECT 1 FROM DUAL").status())
          .isEqualTo(SqlCheck.Status.SKIPPED);
    }
  }

  @Test
  void 변경문은_바뀐_행과_테이블_내용으로_견주고_되돌린다() {
    try (SqlEquivalence eq = new SqlEquivalence(SCRIPTS, 10, 3)) {
      String upd = "UPDATE TB_ACCOUNT SET BALANCE = BALANCE + :p1 WHERE ACCT_NO = :p2";
      SqlCheck same =
          eq.check(
              upd, "UPDATE TB_ACCOUNT A SET A.BALANCE = A.BALANCE + :p1 WHERE A.ACCT_NO = :p2");
      assertThat(same.status()).as(same.label()).isEqualTo(SqlCheck.Status.SAME);
      SqlCheck diff = eq.check(upd, "UPDATE TB_ACCOUNT SET BALANCE = BALANCE + :p1");
      assertThat(diff.status()).as(diff.label()).isEqualTo(SqlCheck.Status.DIFFERENT);
      // 되돌렸으므로 같은 비교가 다시 같다
      assertThat(eq.check(upd, upd).status()).isEqualTo(SqlCheck.Status.SAME);
    }
  }

  @Test
  void 소견_SQL_마다_부르고_다르면_다시_불러_같음을_받고_프롬프트_응답을_남긴다(@TempDir Path rec) throws IOException {
    CodeGraph g = bench();
    SqlTuning t = tuning(g);
    assertThat(SqlRewriter.targets(t, 10).keySet()).hasSize(2);
    // 소견 순서: OR(transfer.selectTransferHistList) → 부정(account.selectAccountList). 부정 쪽은 형식을 두 번 어긴다
    Scripted m = new Scripted(WRONG, UNION, "SQL 은 그대로 둔다.", "그대로 둔다.");
    List<SqlSuggestion> ss;
    try (SqlEquivalence eq = new SqlEquivalence(SCRIPTS, 20, 4)) {
      ss = new SqlRewriter(m, eq, rec).suggest(t, g, SqlSchema.none(), 10, 2, s -> {});
    }
    assertThat(ss).hasSize(2);
    SqlSuggestion or = ss.get(0);
    assertThat(or.name()).isEqualTo("transfer.selectTransferHistList");
    assertThat(or.rules()).containsExactly("or");
    assertThat(or.attempts()).isEqualTo(2);
    assertThat(or.check().status()).as(or.check().label()).isEqualTo(SqlCheck.Status.SAME);
    assertThat(or.ddl()).hasSize(2).first().asString().startsWith("CREATE INDEX IX_TRH_FROM");
    assertThat(or.explanation()).contains("기본 키");
    // 두 번째 부르기에는 비교 결과(다름)를 알려 준다
    assertThat(m.calls.get(1).get(2).text()).contains("결과가 달랐다", "다름");
    assertThat(m.calls.get(0).get(0).text())
        .contains("문장: transfer.selectTransferHistList", "OR 조건", ":p1", "원래 SQL");

    SqlSuggestion neg = ss.get(1);
    assertThat(neg.name()).isEqualTo("account.selectAccountList");
    assertThat(neg.error()).contains("```sql");
    assertThat(neg.check().status()).isEqualTo(SqlCheck.Status.SKIPPED);
    assertThat(rec.resolve("001-transfer.selectTransferHistList.attempt-2.response.md"))
        .content()
        .contains("UNION");
    try (var files = Files.list(rec)) {
      assertThat(files.count()).isEqualTo(8);
    }
    assertThat(SqlSuggestionMaps.byCheck(ss)).containsEntry("같음", 1L).containsEntry("제안 못 받음", 1L);
  }

  @Test
  void 응답_해석과_자리표시_바꾸기() {
    SqlRewriter.Parsed p = SqlRewriter.parse(UNION);
    assertThat(p.sql()).startsWith("SELECT H.TRN_SEQ").doesNotEndWith(";");
    assertThat(SqlRewriter.named("A = ? AND B = '?' AND C = ?"))
        .isEqualTo("A = :p1 AND B = '?' AND C = :p2");
    List<String> order = new ArrayList<>();
    assertThat(SqlEquivalence.toJdbc("X = :p2 OR Y = ':p1' OR Z = :p2", order))
        .isEqualTo("X = ? OR Y = ':p1' OR Z = ?");
    assertThat(order).containsExactly("p2", "p2");
    assertThat(SqlEquivalence.orderedTop("SELECT * FROM (SELECT A FROM T ORDER BY A) X")).isFalse();
    assertThat(SqlEquivalence.orderedTop("SELECT A FROM T ORDER BY A")).isTrue();
    assertThat(SqlEquivalence.statements("A;\n-- x;\nB 'c;d';\n/\n"))
        .containsExactly("A", "B 'c;d'");
    SqlSuggestion s =
        new SqlSuggestion(
            "q",
            "n",
            "l",
            List.of(),
            "SELECT 1 FROM DUAL",
            "select 1  from dual;",
            "",
            List.of(),
            SqlCheck.skipped(""),
            "m",
            1,
            "");
    assertThat(s.unchanged()).isTrue();
  }
}
