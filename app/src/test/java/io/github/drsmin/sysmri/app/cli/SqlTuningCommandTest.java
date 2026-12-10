package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code sysmri sql-tuning}(D-102): 벤치마크 SQL 의 정적 소견, 문장 id 로 맞춘 실측(전체 스캔 계획이면 인덱스 소견이 확정(실측)),
 * 거르기·형식, 결과서 SQL 튜닝 장(기본, {@code --no-sql-tuning} 이면 뺌, D-106).
 */
class SqlTuningCommandTest {

  @TempDir Path tmp;

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(CliHarness h) {
    return (Map<String, Object>) Json.parse(h.out());
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> findings(Map<String, Object> m) {
    return (List<Map<String, Object>>) m.get("findings");
  }

  @Test
  void 벤치_SQL_의_정적_소견은_확정문장이고_화면거래가_붙는다() {
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("sql-tuning", "--src", "../benchmark", "--json")).as(h.err()).isZero();
    Map<String, Object> m = json(h);
    assertThat(m).containsEntry("queries", 13L).containsEntry("total", 2L);
    assertThat(findings(m))
        .extracting(f -> f.get("rule") + "|" + f.get("name") + "|" + f.get("certainty"))
        .containsExactly(
            "or|transfer.selectTransferHistList|확정(문장)",
            "negation|account.selectAccountList|확정(문장)");
    assertThat(findings(m).get(1).get("entries").toString()).contains("계좌 조회");
    assertThat(h.err()).contains("SQL 13개 · 소견 2건");

    CliHarness only = CliHarness.withInput("");
    assertThat(only.run("sql-tuning", "--src", "../benchmark", "--json", "--rule", "or")).isZero();
    assertThat(json(only)).containsEntry("matched", 1L);
    assertThat(CliHarness.withInput("").run("sql-tuning", "--src", "../benchmark", "--level", "x"))
        .isEqualTo(2);
  }

  @Test
  void 실측을_문장_id_로_맞추고_못_맞춘_행을_밝히며_md_xlsx_로_낸다() throws IOException {
    Path stats = tmp.resolve("stats.tsv");
    Files.writeString(
        stats,
        "format = sysmri-sql-stats/1\nsource = 가상 예시\n"
            + "sql\texecs\tavg_ms\tmax_ms\trows\texamined\tplan\n"
            + "account.selectAccountList\t900\t1800\t5000\t20\t300000\tTABLE ACCESS FULL TB_ACCOUNT\n"
            + "no.such\t1\t1\t1\t1\t1\t\n");
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run("sql-tuning", "--src", "../benchmark", "--json", "--sql-stats", stats.toString()))
        .as(h.err())
        .isZero();
    Map<String, Object> m = json(h);
    assertThat(m.get("measured").toString()).contains("matched=1").contains("unmatched=1");
    assertThat(findings(m))
        .filteredOn(f -> f.get("name").equals("account.selectAccountList"))
        .extracting(f -> f.get("rule") + "|" + f.get("certainty"))
        .containsExactlyInAnyOrder(
            "measured.slow|확정(실측)", "measured.fullscan|확정(실측)", "negation|확정(실측)");
    assertThat(h.err()).contains("실측 1행 맞춤, 1행 못 맞춤");

    Path md = tmp.resolve("t.md");
    Path xlsx = tmp.resolve("t.xlsx");
    String[] base = {"sql-tuning", "--src", "../benchmark", "--sql-stats", stats.toString()};
    assertThat(CliHarness.withInput("").run(concat(base, "--out", md.toString()))).isZero();
    assertThat(Files.readString(md))
        .contains("# SQL 튜닝 포인트", "## 못 맞춘 실측 SQL", "no.such", "확정(실측)");
    assertThat(CliHarness.withInput("").run(concat(base, "--out", xlsx.toString()))).isZero();
    assertThat(Files.size(xlsx)).isPositive();

    Path bad = tmp.resolve("bad.tsv");
    Files.writeString(bad, "sql\tavg_ms\n");
    CliHarness b = CliHarness.withInput("");
    assertThat(b.run("sql-tuning", "--src", "../benchmark", "--sql-stats", bad.toString()))
        .isEqualTo(2);
    assertThat(b.err()).contains("bad.tsv:1");
  }

  @Test
  void 결과서는_SQL_튜닝_장이_기본이고_no_sql_tuning_이면_없다() throws IOException {
    Path with = tmp.resolve("with.md");
    Path without = tmp.resolve("without.md");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("mri-report", "--src", "../benchmark", "--out", with.toString()))
        .as(h.err())
        .isZero();
    assertThat(Files.readString(with)).contains("SQL 튜닝 포인트", "확정(문장)", "추정");
    assertThat(
            CliHarness.withInput("")
                .run(
                    "mri-report",
                    "--src",
                    "../benchmark",
                    "--no-sql-tuning",
                    "--out",
                    without.toString()))
        .isZero();
    assertThat(Files.readString(without)).doesNotContain("SQL 튜닝 포인트");
  }

  private static final String DDL = "../benchmark/bank-core/db/schema.sql";
  private static final String SAMPLES =
      "../core/src/test/resources/io/github/drsmin/sysmri/core/tuning/";

  @Test
  void DDL_을_주면_조건_컬럼_인덱스_없음이_확정문장으로_나오고_인덱스를_더하면_빠진다() throws IOException {
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("sql-tuning", "--src", "../benchmark", "--json", "--ddl", DDL))
        .as(h.err())
        .isZero();
    Map<String, Object> m = json(h);
    assertThat(m.get("ddl").toString()).startsWith("schema.sql · 테이블 6 · 인덱스 6");
    assertThat(findings(m))
        .filteredOn(f -> f.get("rule").equals("index.missing"))
        .extracting(f -> f.get("name") + "|" + f.get("certainty"))
        .containsExactlyInAnyOrder(
            "account.selectAccountList|확정(문장)",
            "transfer.selectTransferHistList|확정(문장)",
            "branchList.jsp#1|확정(문장)"); // JSP 안 JDBC: USE_YN 조건(작은 코드 테이블이라 둬도 되는 경우)
    assertThat(findings(m))
        .filteredOn(f -> f.get("rule").equals("or"))
        .extracting(f -> f.get("evidence").toString())
        .singleElement()
        .asString()
        .contains("DDL: TB_TRANSFER_HIST.FROM_ACCT_NO 인덱스 없음");
    assertThat(h.err()).contains("DDL schema.sql");

    CliHarness more = CliHarness.withInput("");
    assertThat(
            more.run(
                "sql-tuning",
                "--src",
                "../benchmark",
                "--json",
                "--rule",
                "index.missing",
                "--ddl",
                DDL + "," + SAMPLES + "bank-ddl-extra.sql"))
        .isZero();
    assertThat(findings(json(more)))
        .extracting(f -> f.get("name"))
        .containsExactlyInAnyOrder("account.selectAccountList", "branchList.jsp#1");
    assertThat(
            CliHarness.withInput("").run("sql-tuning", "--src", "../benchmark", "--ddl", "no.sql"))
        .isEqualTo(2);
  }

  @Test
  void sql_stats_는_AWR_계획_CSV_를_표로_바꾸고_문장_id_를_채우며_sql_stats_로_그대로도_받는다() throws IOException {
    Path out = tmp.resolve("stats.tsv");
    String in =
        SAMPLES + "awr-sample.txt," + SAMPLES + "explain-sample.txt," + SAMPLES + "vsql-sample.csv";
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "sql-stats",
                "--in",
                in,
                "--src",
                "../benchmark",
                "--out",
                out.toString(),
                "--source",
                "가상 예시"))
        .as(h.err())
        .isZero();
    String tsv = Files.readString(out);
    assertThat(tsv)
        .startsWith("format = sysmri-sql-stats/1\nsource = 가상 예시\n")
        .contains("transfer.selectTransferHistList\t", "account.selectAccountList\t");
    assertThat(h.err())
        .contains("awr-sample.txt awr 2행", "explain-sample.txt explain 3행", "문장 id 채움:");

    CliHarness raw = CliHarness.withInput("");
    assertThat(
            raw.run(
                "sql-tuning", "--src", "../benchmark", "--json", "--sql-stats", in, "--ddl", DDL))
        .as(raw.err())
        .isZero();
    Map<String, Object> m = json(raw);
    assertThat(m.get("measured").toString()).contains("Oracle AWR", "실행 계획", "성능 뷰 CSV");
    assertThat(findings(m))
        .filteredOn(f -> f.get("name").equals("account.selectAccountList"))
        .extracting(f -> f.get("rule") + "|" + f.get("certainty"))
        .contains("index.missing|확정(실측)", "measured.fullscan|확정(실측)");
    assertThat(CliHarness.withInput("").run("sql-stats")).isEqualTo(2);
  }

  private static String[] concat(String[] a, String... b) {
    String[] out = java.util.Arrays.copyOf(a, a.length + b.length);
    System.arraycopy(b, 0, out, a.length, b.length);
    return out;
  }

  @Test
  @SuppressWarnings("unchecked")
  void llm_을_주면_소견_SQL_에_개선_SQL_제안과_시험_DB_결과_비교가_붙고_없으면_예전_그대로다() throws IOException {
    String union =
        """
        ```sql
        SELECT H.TRN_SEQ, H.FROM_ACCT_NO, H.TO_ACCT_NO, H.AMOUNT, H.MEMO FROM TB_TRANSFER_HIST H
         WHERE H.FROM_ACCT_NO = :p1 AND H.TRN_DTM >= TO_DATE(:p3, 'YYYYMMDD') AND H.TRN_DTM < TO_DATE(:p4, 'YYYYMMDD') + 1
        UNION
        SELECT H.TRN_SEQ, H.FROM_ACCT_NO, H.TO_ACCT_NO, H.AMOUNT, H.MEMO FROM TB_TRANSFER_HIST H
         WHERE H.TO_ACCT_NO = :p2 AND H.TRN_DTM >= TO_DATE(:p3, 'YYYYMMDD') AND H.TRN_DTM < TO_DATE(:p4, 'YYYYMMDD') + 1
         ORDER BY 1 DESC
        ```
        설명:
        - OR 을 두 갈래로 나눴다.
        """;
    String keep =
        """
        ```sql
        SELECT 1 FROM DUAL
        ```
        설명:
        - 결과가 다를 수 있다.
        """;
    Path replies = tmp.resolve("replies.txt");
    Files.writeString(replies, String.join("\n=====\n", keep, keep, keep, keep, union));
    Path rec = tmp.resolve("rec");
    CliHarness h = CliHarness.withInput("");
    String[] base = {
      "sql-tuning", "--src", "../benchmark", "--llm", "file", "--llm-model", replies.toString()
    };
    assertThat(
            h.run(
                concat(
                    base,
                    "--json",
                    "--ddl",
                    DDL,
                    "--verify-db",
                    DDL + ",../benchmark/bank-core/db/seed.sql",
                    "--llm-record",
                    rec.toString())))
        .as(h.err())
        .isZero();
    Map<String, Object> llm = (Map<String, Object>) json(h).get("llm");
    assertThat(llm).containsEntry("label", "제안(검증 전)").containsEntry("model", "file");
    assertThat(llm.get("verifyDb").toString()).contains("H2", "테이블 6개");
    List<Map<String, Object>> ss = (List<Map<String, Object>>) llm.get("suggestions");
    assertThat(ss)
        .extracting(s -> s.get("name") + "|" + ((Map<String, Object>) s.get("check")).get("status"))
        .containsExactly(
            "account.selectAccountList|different", // 다르면 비교 결과를 주고 한 번 더 부른다
            "branchList.jsp#1|different",
            "transfer.selectTransferHistList|same");
    assertThat(ss.get(0)).containsEntry("attempts", 2L);
    assertThat(ss.get(2)).containsEntry("attempts", 1L);
    assertThat(h.err()).contains("LLM 개선 SQL 3건", "제안(검증 전)");
    assertThat(rec.resolve("003-transfer.selectTransferHistList.attempt-1.prompt.md"))
        .content()
        .contains("문장: transfer.selectTransferHistList", "TB_TRANSFER_HIST(TRN_SEQ");

    // md 표, 그리고 --llm 없이 llm 옵션만 주면 입력 오류
    Path md = tmp.resolve("llm.md");
    Files.writeString(replies, union + "\n=====\n" + union + "\n=====\n" + union);
    assertThat(
            CliHarness.withInput("")
                .run(concat(base, "--no-verify", "--llm-limit", "1", "--out", md.toString())))
        .isZero();
    assertThat(Files.readString(md))
        .contains("## LLM 개선 SQL (1)", "제안(검증 전)", "확인 못함 — 시험 DB 없음", "UNION");
    assertThat(
            CliHarness.withInput("").run("sql-tuning", "--src", "../benchmark", "--verify-db", DDL))
        .isEqualTo(2);
  }
}
