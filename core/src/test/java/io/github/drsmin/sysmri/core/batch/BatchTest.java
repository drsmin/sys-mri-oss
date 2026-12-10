package io.github.drsmin.sysmri.core.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 배치·스케줄(D-121) core: cron 해석·사람 말·막대, 이력 CSV, 언어 무관 스케줄 파일, 기준 키. */
class BatchTest {

  @Test
  void cronFormsAndHumanText() {
    assertThat(Cron.parse("0 2 * * *", false).human()).isEqualTo("매일 02:00");
    assertThat(Cron.parse("0 0 2 * * ?", true).human()).isEqualTo("매일 02:00");
    assertThat(Cron.parse("0 30 1 ? * MON-FRI", true).human()).isEqualTo("평일 01:30");
    assertThat(Cron.parse("0 0 1 ? * 2-6", true).days())
        .isEqualTo(Cron.parse("0 1 * * 1-5", false).days());
    assertThat(Cron.parse("0 */10 8-18 * * *", false).human()).isEqualTo("매일 08:00~18:50 10분마다");
    assertThat(Cron.parse("@daily", false).human()).isEqualTo("매일 00:00");
    assertThat(Cron.parse("0 0 L * *", false).human()).isEqualTo("말일 00:00");
    assertThat(Cron.parse("*/15 * * * * *", false).perDay()).isEqualTo(1440L * 4);
    assertThat(Cron.parse("0 2 * * *", false).bar()).isEqualTo("··■·····················");
    assertThat(Cron.parse("0 2 * *", false).error()).contains("칸 수");
    assertThat(Cron.parse("0 25 * * *", false).error()).contains("범위 밖");
    assertThat(Cron.parse("${x.cron}", false).error()).contains("자리 표시자");
    assertThat(Cron.every(300, "300초").human()).isEqualTo("5분마다");
    assertThat(Cron.every(300, "300초").gapMinutes()).isEqualTo(5);
    assertThat(Cron.parse("0 0,12 * * *", false).gapMinutes()).isEqualTo(720);
  }

  @Test
  void historyCsvColumnsAndStats() {
    BatchHistory h =
        BatchHistory.parse(
            "﻿JOB_NAME;START_TIME;DURATION;STATUS\nsettleJob;2026-12-01T02:00:00;600;0\nsettleJob;2026/12/02 02:00;1800;1\n",
            "h.csv");
    List<BatchHistory.Run> runs = h.find(List.of("SettleJob"));
    assertThat(runs).hasSize(2);
    BatchHistory.Stats s = BatchHistory.stats(runs);
    assertThat(s.failed()).isEqualTo(1);
    assertThat(s.p95()).isEqualTo(30.0);
    assertThat(runs.get(0).startMinute()).isEqualTo(120);
    assertThatThrownBy(() -> BatchHistory.parse("a,b\n1,2\n", "x.csv"))
        .hasMessageContaining("job_name");
  }

  @Test
  void neutralFilesCrontabK8sControlM() {
    List<CodeNode> cron =
        SchedFiles.crontab(
            "java",
            "etc/cron.d/bank",
            "SHELL=/bin/sh\n0 3 * * * batch /app/eod.sh && /app/report.sh\n@reboot /app/start.sh\n");
    assertThat(cron).hasSize(1);
    assertThat(cron.get(0).attributes())
        .containsEntry(SchedFact.CRON, "0 3 * * *")
        .containsEntry(SchedFact.TARGETS, "sh:eod.sh,sh:report.sh");
    List<CodeNode> k8s =
        SchedFiles.k8s(
            "java",
            "k8s/cron.yaml",
            "apiVersion: batch/v1\nkind: CronJob\nmetadata:\n  name: nightly\nspec:\n  schedule: \"0 1 * * *\"\n"
                + "  concurrencyPolicy: Forbid\n  jobTemplate:\n    spec:\n      template:\n        spec:\n          containers:\n"
                + "          - name: app\n            args: [\"--spring.batch.job.names=closeJob\"]\n");
    assertThat(k8s.get(0).attributes())
        .containsEntry(SchedFact.NAME, "nightly")
        .containsEntry(SchedFact.LOCK, "forbid")
        .containsEntry(SchedFact.TARGETS, "job:closeJob");
    List<CodeNode> cm =
        SchedFiles.controlM(
            "java",
            "ctm.xml",
            "<JOB JOBNAME=\"A\" CYCLIC=\"1\" INTERVAL=\"00010M\" CMDLINE=\"java -cp x com.bank.batch.AMain\"><OUTCOND NAME=\"A-OK\"/></JOB>"
                + "<JOB JOBNAME=\"B\" TIMEFROM=\"2330\" DAYS=\"1,15\"><INCOND NAME=\"A-OK\"/></JOB>");
    assertThat(cm)
        .extracting(
            n ->
                n.name()
                    + " "
                    + n.attributes()
                        .getOrDefault(
                            SchedFact.EVERY, n.attributes().getOrDefault(SchedFact.CRON, ""))
                    + " "
                    + n.attributes().getOrDefault(SchedFact.AFTER, "")
                    + " "
                    + n.attributes().getOrDefault(SchedFact.TARGETS, ""))
        .containsExactly("A 600  java:com.bank.batch.AMain", "B 30 23 1,15 * * A ");
  }

  @Test
  void criteriaKeys() {
    BatchConfig c = MriCriteria.defaults().batch();
    assertThat(c.level(BatchRule.ONLINE_LOCK, "full")).isEqualTo("높음");
    assertThat(c.level(BatchRule.ONLINE_LOCK, "zzz")).isEqualTo("중간");
    assertThat(c.online().get(9 * 60)).isTrue();
    assertThat(c.online().get(20 * 60)).isFalse();
    assertThat(BatchConfig.hours("22:00-02:00").get(60)).isTrue();
    assertThatThrownBy(() -> BatchConfig.hours("9시")).hasMessageContaining("08:00-18:00");
    assertThat(new BatchConfig(Map.of("online.hours", "09:00-16:00")).onlineText())
        .isEqualTo("09:00-16:00");
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\nbatch.online.hours = 09:00-17:00\nbatch.write.overlap.level.measured = 중간\nbatch.window.minutes = 45\n",
            "t");
    assertThat(k.batch().windowMinutes()).isEqualTo(45);
    assertThat(k.batch().level(BatchRule.WRITE_OVERLAP, "measured")).isEqualTo("중간");
    assertThatThrownBy(
            () -> MriCriteria.parse("format = sysmri-mri-criteria/1\nbatch.nope.level = 높음\n", "t"))
        .hasMessageContaining("batch.nope");
    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\nbatch.online.hours = 아홉시\n", "t"))
        .hasMessageContaining("online.hours");
  }
}
