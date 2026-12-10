package io.github.drsmin.sysmri.lang.js;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.batch.SchedFact;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.List;
import org.junit.jupiter.api.Test;

/** JS 스케줄 사실(D-121): node-cron·CronJob·node-schedule·NestJS @Cron/@Interval. */
class JsSchedTest {

  @Test
  void nodeCronAndNest() {
    List<CodeNode> ns =
        JsSched.scan(
            new SourceFile(
                "src/jobs.ts",
                """
                cron.schedule('0 2 * * *', settle);
                // cron.schedule('* * * * *', old);
                const job = new CronJob('*/5 * * * *', async function () {});
                schedule.scheduleJob('report', '30 4 * * 1-5', makeReport);
                @Injectable()
                export class TasksService {
                  @Cron(CronExpression.EVERY_DAY_AT_1AM)
                  async closeDay() {}
                  @Interval(60000)
                  poll() {}
                }
                """));
    assertThat(ns)
        .extracting(
            n ->
                n.attributes().get(SchedFact.KIND)
                    + " "
                    + n.name()
                    + " "
                    + n.attributes()
                        .getOrDefault(
                            SchedFact.CRON, n.attributes().getOrDefault(SchedFact.EVERY, "")))
        .containsExactly(
            "node-cron settle 0 2 * * *",
            "node-cron cron@3 */5 * * * *",
            "node-cron makeReport 30 4 * * 1-5",
            "nest TasksService.closeDay 0 0 1 * * *",
            "nest TasksService.poll 60");
    assertThat(JsSched.nest("EVERY_30_MINUTES")).isEqualTo("0 */30 * * * *");
    assertThat(JsSched.nest("MONDAY_TO_FRIDAY_AT_6PM")).isEqualTo("0 0 18 * * 1-5");
  }
}
