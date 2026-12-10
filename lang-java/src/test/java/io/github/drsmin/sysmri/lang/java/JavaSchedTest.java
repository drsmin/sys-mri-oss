package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.batch.Batch;
import io.github.drsmin.sysmri.core.batch.BatchConfig;
import io.github.drsmin.sysmri.core.batch.BatchHistory;
import io.github.drsmin.sysmri.core.batch.BatchJob;
import io.github.drsmin.sysmri.core.batch.SchedFact;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Java 플러그인 스케줄 사실(D-121): @Scheduled·Quartz·Spring Batch·XML·crontab·셸·Control-M → 배치 판정까지. */
class JavaSchedTest {

  static final Map<String, String> BANK =
      Map.ofEntries(
          Map.entry(
              "src/main/resources/mapper/settle.xml",
              """
              <mapper namespace="settle">
                <insert id="insertDaily">INSERT INTO TB_SETTLE (DT, AMT) SELECT DT, SUM(AMT) FROM TB_TX GROUP BY DT</insert>
                <update id="updateAcctAll">UPDATE TB_ACCT SET SETTLED = 'Y'</update>
                <select id="selectSettle">SELECT DT, AMT FROM TB_SETTLE</select>
                <insert id="insertReport">INSERT INTO TB_REPORT (DT, AMT) VALUES (#{dt}, #{amt})</insert>
                <update id="touchAcct">UPDATE TB_ACCT SET RPT = 'Y' WHERE ID = #{id}</update>
                <select id="findAcct">SELECT ID, BAL FROM TB_ACCT WHERE ID = #{id}</select>
                <update id="saveAcct">UPDATE TB_ACCT SET BAL = #{bal} WHERE ID = #{id}</update>
              </mapper>
              """),
          Map.entry(
              "src/main/java/com/bank/batch/SettleService.java",
              """
              package com.bank.batch;
              import org.mybatis.spring.SqlSessionTemplate;
              @Service
              public class SettleService {
                private SqlSessionTemplate sqlSession;
                public void run() {
                  sqlSession.insert("settle.insertDaily");
                  sqlSession.update("settle.updateAcctAll");
                }
              }
              """),
          Map.entry(
              "src/main/java/com/bank/batch/DailySettleJob.java",
              """
              package com.bank.batch;
              import org.springframework.scheduling.quartz.QuartzJobBean;
              public class DailySettleJob extends QuartzJobBean {
                private SettleService settleService;
                @Override
                protected void executeInternal(JobExecutionContext ctx) {
                  settleService.run();
                }
              }
              """),
          Map.entry(
              "src/main/java/com/bank/batch/QuartzConfig.java",
              """
              package com.bank.batch;
              import org.quartz.*;
              @Configuration
              public class QuartzConfig {
                @Bean
                public JobDetail settleDetail() {
                  return JobBuilder.newJob(DailySettleJob.class).withIdentity("dailySettle").storeDurably().build();
                }
                @Bean
                public Trigger settleTrigger(JobDetail settleDetail) {
                  return TriggerBuilder.newTrigger().forJob(settleDetail)
                      .withSchedule(CronScheduleBuilder.cronSchedule("0 0 2 * * ?")).build();
                }
              }
              """),
          Map.entry(
              "src/main/java/com/bank/batch/ReportService.java",
              """
              package com.bank.batch;
              import org.mybatis.spring.SqlSessionTemplate;
              @Service
              public class ReportService {
                private SqlSessionTemplate sqlSession;
                public void make() {
                  sqlSession.selectList("settle.selectSettle");
                  sqlSession.insert("settle.insertReport");
                  sqlSession.update("settle.touchAcct");
                }
              }
              """),
          Map.entry(
              "src/main/java/com/bank/batch/ReportTask.java",
              """
              package com.bank.batch;
              @Component
              public class ReportTask {
                private ReportService reportService;
                // @Scheduled(cron = "0 0 9 * * *")  주석은 사실이 아니다
                @Scheduled(cron = "${report.cron}", zone = "Asia/Seoul")
                public void make() {
                  reportService.make();
                }
              }
              """),
          Map.entry("src/main/resources/application.properties", "report.cron=0 10 2 * * *\n"),
          Map.entry(
              "src/main/java/com/bank/batch/CloseJobConfig.java",
              """
              package com.bank.batch;
              @Configuration
              public class CloseJobConfig {
                private static final int CHUNK = 1;
                private JobBuilderFactory jobBuilderFactory;
                private StepBuilderFactory stepBuilderFactory;
                private JobLauncher jobLauncher;
                private Job closeJob;

                @Bean
                public Job closeJob() {
                  return jobBuilderFactory.get("closeJob").start(closeStep()).preventRestart().build();
                }

                @Bean
                public Step closeStep() {
                  return stepBuilderFactory.get("closeStep").<Acct, Acct>chunk(CHUNK)
                      .reader(closeReader()).writer(closeWriter()).build();
                }

                @Bean
                public JdbcCursorItemReader<Acct> closeReader() {
                  return new JdbcCursorItemReaderBuilder<Acct>().name("r")
                      .sql("SELECT ID FROM TB_SETTLE " + "WHERE DT = ?").build();
                }

                @Bean
                public JdbcBatchItemWriter<Acct> closeWriter() {
                  return new JdbcBatchItemWriterBuilder<Acct>()
                      .sql("UPDATE TB_ACCT SET CLOSED = 'Y' WHERE ID = :id").build();
                }

                @Scheduled(fixedRate = 60 * 1000)
                public void launch() throws Exception {
                  jobLauncher.run(closeJob, new JobParameters());
                }
              }
              """),
          Map.entry(
              "src/main/java/com/bank/web/AcctController.java",
              """
              package com.bank.web;
              import org.mybatis.spring.SqlSessionTemplate;
              @RestController
              public class AcctController {
                private SqlSessionTemplate sqlSession;
                @GetMapping("/acct")
                public Object find() { return sqlSession.selectOne("settle.findAcct"); }
                @PostMapping("/acct")
                public void save() { sqlSession.update("settle.saveAcct"); }
              }
              """),
          Map.entry(
              "deploy/crontab",
              "# 마감\nMAILTO=ops\n30 1 * * 1-5 /app/batch/run_close.sh >> /log/close.log 2>&1\n"),
          Map.entry(
              "deploy/run_close.sh",
              "#!/bin/sh\nCP=/app/lib/*\n$JAVA_HOME/bin/java -cp $CP com.bank.batch.CloseMain \"$1\"\n"),
          Map.entry(
              "src/main/java/com/bank/batch/CloseMain.java",
              """
              package com.bank.batch;
              public class CloseMain {
                public static void main(String[] args) { new SettleService().run(); }
              }
              """),
          Map.entry(
              "ops/controlm.xml",
              """
              <DEFTABLE>
                <FOLDER FOLDER_NAME="EOD">
                  <JOB JOBNAME="EOD_A" MEMNAME="run_close.sh" TIMEFROM="0300" WEEKDAYS="1,2,3,4,5">
                    <OUTCOND NAME="EOD_A-OK" SIGN="+"/>
                  </JOB>
                  <JOB JOBNAME="EOD_B" CMDLINE="/app/eod_b.sh">
                    <INCOND NAME="EOD_A-OK"/>
                  </JOB>
                </FOLDER>
              </DEFTABLE>
              """));

  static CodeGraph graph(Map<String, String> files) {
    LanguageAnalyzer.Pipeline<JavaAnalyzer.Parsed> p = new JavaAnalyzer().pipeline();
    List<JavaAnalyzer.Parsed> parsed = new ArrayList<>();
    new java.util.TreeMap<>(files).forEach((k, v) -> parsed.add(p.parse(new SourceFile(k, v))));
    LanguageAnalyzer.Result r = p.link(parsed);
    return new CodeGraph(r.nodes(), r.edges());
  }

  private static List<String> facts(CodeGraph g) {
    return g.nodes().values().stream()
        .filter(n -> n.id().startsWith(SchedFact.PREFIX))
        .sorted(java.util.Comparator.comparing(CodeNode::id))
        .map(
            n ->
                n.attributes().get(SchedFact.KIND)
                    + " "
                    + n.name()
                    + " cron="
                    + n.attributes()
                        .getOrDefault(
                            SchedFact.CRON, n.attributes().getOrDefault(SchedFact.EVERY, ""))
                    + " -> "
                    + n.attributes().getOrDefault(SchedFact.TARGETS, ""))
        .toList();
  }

  @Test
  void factsFromSourcesXmlCrontabShellAndControlM() {
    CodeGraph g = graph(BANK);
    assertThat(facts(g))
        .containsExactlyInAnyOrder(
            "controlm EOD_A cron=0 3 * * 1,2,3,4,5 -> sh:run_close.sh",
            "controlm EOD_B cron= -> sh:eod_b.sh",
            "crontab run_close.sh cron=30 1 * * 1-5 -> sh:run_close.sh",
            "shell run_close.sh cron= -> java:com.bank.batch.CloseMain",
            "scheduled CloseJobConfig.launch cron=60 -> java:com.bank.batch.CloseJobConfig#launch,job:closeJob",
            "batch-job closeJob cron= -> ",
            "batch-step closeStep cron= -> java:com.bank.batch.CloseJobConfig#closeReader,java:com.bank.batch.CloseJobConfig#closeWriter",
            "quartz dailySettle cron=0 0 2 * * ? -> java:com.bank.batch.DailySettleJob",
            "scheduled ReportTask.make cron=0 10 2 * * * -> java:com.bank.batch.ReportTask#make");
  }

  @Test
  void 시험_코드_속_스케줄은_사실로_보지_않는다() {
    // D-134: sys-mri 자체 점검 — 시험 클래스 텍스트 블록 속 예시 @Scheduled 가 운영 배치로 잡혔다.
    CodeGraph g =
        graph(
            Map.of(
                "lang-java/src/test/java/a/SchedTest.java",
                """
                package a;
                class SchedTest {
                  @Scheduled(cron = "0 0 2 * * *")
                  public void run() {}
                }
                """));
    assertThat(facts(g)).isEmpty();
  }

  @Test
  void verdictTimetableOrderOverlapOnlineRestartCommit() {
    Batch b = Batch.of(graph(BANK), BatchConfig.defaults());
    assertThat(b.jobs())
        .extracting(j -> j.name() + " | " + j.when() + " | W" + j.writes() + " R" + j.reads())
        .containsExactly(
            "CloseJobConfig.launch | 1분마다 | W[TB_ACCT] R[TB_SETTLE]",
            "run_close.sh | 평일 01:30 | W[TB_ACCT, TB_SETTLE] R[TB_TX]",
            "dailySettle | 매일 02:00 | W[TB_ACCT, TB_SETTLE] R[TB_TX]",
            "ReportTask.make | 매일 02:10 | W[TB_ACCT, TB_REPORT] R[TB_SETTLE]",
            "EOD_A | 평일 03:00 | W[TB_ACCT, TB_SETTLE] R[TB_TX]",
            "EOD_B | 모름(외부 스케줄러) | W[] R[]");
    assertThat(b.findings())
        .extracting(
            f ->
                f.level()
                    + " "
                    + f.rule().id()
                    + "("
                    + f.variant()
                    + ") "
                    + f.job()
                    + (f.other().isEmpty() ? "" : "·" + f.other())
                    + " "
                    + f.tables())
        .contains(
            "중간 order.implicit(gap) ReportTask.make·dailySettle [TB_SETTLE]",
            "중간 write.overlap() dailySettle·ReportTask.make [TB_ACCT]",
            "중간 online.lock(write) CloseJobConfig.launch [TB_ACCT]",
            "중간 restart(insert) dailySettle [TB_SETTLE]",
            "중간 restart(insert) ReportTask.make [TB_REPORT]",
            "중간 commit.interval(one) CloseJobConfig.launch·closeStep []",
            "참고 restart(prevent) CloseJobConfig.launch []",
            "참고 cluster.lock(scheduled) ReportTask.make [TB_ACCT, TB_REPORT]",
            "참고 cluster.lock(quartz) dailySettle [TB_ACCT, TB_SETTLE]",
            "참고 cron.check(frequent) CloseJobConfig.launch [TB_ACCT]");
    assertThat(b.links())
        .extracting(l -> l.from() + ">" + l.to() + " " + l.kind())
        .contains("dailySettle>ReportTask.make 겹침");
  }

  @Test
  void historyMakesItMeasured() {
    String csv =
        """
        job_name,start_time,end_time,status
        dailySettle,2026-12-01 02:00:00,2026-12-01 02:45:00,COMPLETED
        ReportTask.make,2026-12-01 02:10:00,2026-12-01 02:12:00,COMPLETED
        dailySettle,2026-12-02 02:00:00,2026-12-02 08:30:00,FAILED
        ghost_job,2026-12-02 01:00:00,2026-12-02 01:01:00,COMPLETED
        """;
    Batch b = Batch.of(graph(BANK), BatchConfig.defaults(), BatchHistory.parse(csv, "h.csv"));
    assertThat(b.historyRuns()).isEqualTo(3);
    assertThat(b.historyUnmatched()).containsExactly("ghost_job");
    BatchJob settle =
        b.jobs().stream().filter(j -> j.name().equals("dailySettle")).findFirst().orElseThrow();
    assertThat(settle.stats().runs()).isEqualTo(2);
    assertThat(b.findings())
        .extracting(
            f ->
                f.level()
                    + " "
                    + f.certainty().label()
                    + " "
                    + f.rule().id()
                    + "("
                    + f.variant()
                    + ") "
                    + f.job())
        .contains(
            "높음 확정(실측) write.overlap(measured) dailySettle",
            "중간 확정(실측) order.implicit(gap) ReportTask.make",
            "중간 확정(실측) long.run(long) dailySettle",
            "중간 확정(실측) long.run(online) dailySettle");
  }
}
