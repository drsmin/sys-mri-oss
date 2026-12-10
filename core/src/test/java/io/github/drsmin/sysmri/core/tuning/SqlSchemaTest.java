package io.github.drsmin.sysmri.core.tuning;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** DDL 읽기(D-103): 방언(Oracle·MySQL·PostgreSQL·H2)·따옴표·스키마 이름·함수 본문·문장 끝 표시가 섞여도 테이블·인덱스를 읽는다. */
class SqlSchemaTest {

  private static List<String> labels(SqlSchema s, String table) {
    return s.table(table).indexes().stream().map(SqlSchema.Index::label).toList();
  }

  @Test
  void 오라클_덤프_따옴표_스키마_슬래시_줄과_ALTER_로_더한_키() {
    SqlSchema s =
        SqlSchema.parse(
            """
            -- 덤프 (가상 예시)
            CREATE TABLE "BANK"."TB_ORDER"
               (	"ORD_NO" VARCHAR2(20 BYTE) NOT NULL ENABLE,
            	"CUST_NO" VARCHAR2(10 BYTE),
            	"ORD_DT" CHAR(8 BYTE),
            	"AMT" NUMBER(15,0) DEFAULT 0
               ) SEGMENT CREATION IMMEDIATE PCTFREE 10 TABLESPACE "USERS"
            /
            CREATE UNIQUE INDEX "BANK"."PK_ORDER" ON "BANK"."TB_ORDER" ("ORD_NO") PCTFREE 10
            /
            CREATE INDEX BANK.IX_ORDER_01 ON BANK.TB_ORDER (ORD_DT DESC, UPPER("CUST_NO"));
            ALTER TABLE "BANK"."TB_ORDER" ADD CONSTRAINT "UK_ORDER" UNIQUE ("CUST_NO", "ORD_DT") USING INDEX ENABLE;
            ALTER TABLE TB_ORDER ADD (MEMO VARCHAR2(100));
            /* 주석; 안의 쌍반점 */
            """,
            "order.sql");
    SqlSchema.Table t = s.table("bank.tb_order");
    assertThat(t.columns()).containsExactly("ORD_NO", "CUST_NO", "ORD_DT", "AMT");
    assertThat(labels(s, "TB_ORDER"))
        .containsExactly(
            "PK_ORDER(ORD_NO)", "IX_ORDER_01(ORD_DT, UPPER(CUST_NO))", "UK_ORDER(CUST_NO, ORD_DT)");
    assertThat(t.where()).isEqualTo("order.sql:2");
    assertThat(s.indexCount()).isEqualTo(3);
  }

  @Test
  void MySQL_안쪽_KEY_와_PostgreSQL_H2_함수_본문() {
    SqlSchema s =
        SqlSchema.parse(
            """
            CREATE TABLE IF NOT EXISTS `tb_job_hist` (
              `job_id` bigint NOT NULL AUTO_INCREMENT,
              `job_nm` varchar(100) DEFAULT NULL COMMENT '이름, 설명; 쉼표',
              `reg_dt` datetime NOT NULL,
              PRIMARY KEY (`job_id`),
              UNIQUE KEY `uk_job_nm` (`job_nm`(50)),
              KEY `ix_reg_dt` (`reg_dt`) USING BTREE,
              FULLTEXT KEY `ft_nm` (`job_nm`),
              CONSTRAINT `fk_x` FOREIGN KEY (`job_nm`) REFERENCES `tb_job` (`job_nm`)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

            CREATE ALIAS FN_X AS $$
            String x(String a) { return a + ";"; }
            $$;

            CREATE TABLE public.tc_cd (cd_grp varchar(30) NOT NULL, cd_val varchar(30) PRIMARY KEY, nm text UNIQUE);
            CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_cd_grp ON ONLY public.tc_cd USING btree (cd_grp);
            """,
            "mysql.sql");
    assertThat(s.table("TB_JOB_HIST").columns()).containsExactly("JOB_ID", "JOB_NM", "REG_DT");
    assertThat(labels(s, "TB_JOB_HIST"))
        .containsExactly("PK_TB_JOB_HIST(JOB_ID)", "UK_JOB_NM(JOB_NM)", "IX_REG_DT(REG_DT)");
    assertThat(labels(s, "TC_CD")).containsExactly("PK(CD_VAL)", "UK(NM)", "IX_CD_GRP(CD_GRP)");
    assertThat(s.tables()).containsOnlyKeys("TB_JOB_HIST", "TC_CD");
  }

  @Test
  void 인덱스_문장으로만_안_테이블은_컬럼_정의가_없다() {
    SqlSchema s = SqlSchema.parse("CREATE INDEX IX_A ON TB_A (A1, A2);", "ix.sql");
    assertThat(s.table("TB_A").defined()).isFalse();
    assertThat(s.table("TB_A").indexes().get(0).position("A2")).isEqualTo(2);
  }
}
