package io.github.drsmin.sysmri.lang.python;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.batch.Batch;
import io.github.drsmin.sysmri.core.batch.BatchConfig;
import io.github.drsmin.sysmri.core.batch.SchedFact;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 파이썬 스케줄 사실(D-121): Celery beat·APScheduler·schedule → 작업·테이블. */
class PySchedTest {

  private static final String BEAT =
      """
      from celery.schedules import crontab
      app.conf.beat_schedule = {
          'nightly-settle': {
              'task': 'tasks.settle',
              'schedule': crontab(minute=0, hour=2),
          },
          'poll': {'task': 'tasks.poll', 'schedule': 30.0},
      }
      # 'old': {'task': 'tasks.old', 'schedule': crontab()},
      sched.add_job(cleanup, 'cron', hour=3, day_of_week='mon-fri')
      sched.add_job(refresh, 'interval', minutes=5)
      schedule.every().day.at("04:30").do(report)

      @sched.scheduled_job('cron', minute='*/10')
      def tick():
          pass
      """;

  @Test
  void factsFromBeatApschedulerAndSchedule() {
    List<CodeNode> ns = PySched.scan(new SourceFile("app/jobs.py", BEAT));
    assertThat(ns)
        .extracting(
            n ->
                n.attributes().get(SchedFact.KIND)
                    + " "
                    + n.name()
                    + " "
                    + n.attributes()
                        .getOrDefault(
                            SchedFact.CRON, n.attributes().getOrDefault(SchedFact.EVERY, ""))
                    + " -> "
                    + n.attributes().get(SchedFact.TARGETS))
        .containsExactly(
            "celery nightly-settle 0 2 * * * -> tasks.settle",
            "celery poll 30 -> tasks.poll",
            "apscheduler cleanup 0 0 3 * * mon-fri -> jobs.cleanup",
            "apscheduler refresh 300 -> jobs.refresh",
            "apscheduler tick 0 */10 * * * * -> jobs.tick",
            "schedule-py report 30 4 * * * -> jobs.report");
    assertThat(PySched.apsCron(java.util.Map.of("day_of_week", "0-4", "hour", "1")))
        .isEqualTo("0 0 1 * * 1-5");
  }

  @Test
  void celeryTaskReachesTables() {
    LanguageAnalyzer.Pipeline<PythonAnalyzer.Parsed> p = new PythonAnalyzer().pipeline();
    List<PythonAnalyzer.Parsed> parsed = new ArrayList<>();
    parsed.add(p.parse(new SourceFile("proj/celery_beat.py", BEAT)));
    parsed.add(
        p.parse(
            new SourceFile(
                "tasks.py",
                """
                @app.task
                def settle():
                    cur.execute("INSERT INTO settle_daily (dt, amt) SELECT dt, sum(amt) FROM tx GROUP BY dt")

                @app.task
                def poll():
                    cur.execute("SELECT id FROM tx WHERE done = 0")
                """)));
    LanguageAnalyzer.Result r = p.link(parsed);
    Batch b = Batch.of(new CodeGraph(r.nodes(), r.edges()), BatchConfig.defaults());
    assertThat(b.jobs())
        .extracting(j -> j.name() + " " + j.when() + " W" + j.writes() + " R" + j.reads())
        .contains("nightly-settle 매일 02:00 W[SETTLE_DAILY] R[TX]", "poll 30초마다 W[] R[TX]");
    assertThat(b.findings())
        .extracting(f -> f.rule().id() + "(" + f.variant() + ") " + f.job())
        .contains("restart(insert) nightly-settle");
  }
}
