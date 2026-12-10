package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.batch.SchedFact;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 파이썬 플러그인의 스케줄 사실(D-121): Celery beat({@code beat_schedule}·{@code add_periodic_task}·{@code
 * @periodic_task}), APScheduler({@code add_job}·{@code @scheduled_job}, cron·interval), {@code schedule} 라이브러리.
 * 대상은 작업 이름(점 이름)으로 싣고 core 가 함수·배치 진입점으로 푼다.
 */
final class PySched {

  private static final String LANG = PyLinker.LANGUAGE;
  private static final String WHEN =
      "(crontab\\s*\\([^)]*\\)|timedelta\\s*\\([^)]*\\)|schedule\\s*\\([^)]*\\)|[\\d.]+)";
  private static final Pattern BEAT_TASK =
      Pattern.compile("['\"]task['\"]\\s*:\\s*['\"]([\\w.]+)['\"]");
  private static final Pattern BEAT_SCHEDULE =
      Pattern.compile("['\"]schedule['\"]\\s*:\\s*" + WHEN);
  private static final Pattern PERIODIC =
      Pattern.compile(
          "add_periodic_task\\s*\\(\\s*" + WHEN + "\\s*,\\s*([\\w.]+?)(?:\\.si?)?\\s*\\(");
  private static final Pattern PERIODIC_DECO =
      Pattern.compile(
          "@periodic_task\\s*\\(\\s*run_every\\s*=\\s*"
              + WHEN
              + "[^)]*\\)\\s*\\n\\s*(?:async\\s+)?def\\s+(\\w+)");
  private static final Pattern ADD_JOB =
      Pattern.compile(
          "\\.add_job\\s*\\(\\s*([\\w.]+)\\s*,\\s*(?:trigger\\s*=\\s*)?['\"](cron|interval)['\"]\\s*,?([^)]*)\\)");
  private static final Pattern JOB_DECO =
      Pattern.compile(
          "@\\w+\\.scheduled_job\\s*\\(\\s*['\"](cron|interval)['\"]\\s*,?([^)]*)\\)\\s*\\n\\s*(?:async\\s+)?def\\s+(\\w+)");
  private static final Pattern FROM_CRONTAB =
      Pattern.compile(
          "\\.add_job\\s*\\(\\s*([\\w.]+)\\s*,\\s*(?:trigger\\s*=\\s*)?CronTrigger\\.from_crontab\\s*\\(\\s*['\"]([^'\"]+)['\"]");
  private static final Pattern EVERY =
      Pattern.compile(
          "schedule\\.every\\s*\\(\\s*(\\d*)\\s*\\)\\s*\\.\\s*(seconds?|minutes?|hours?|days?|weeks?|monday|tuesday|wednesday|thursday|friday|saturday|sunday)"
              + "(?:\\s*\\.\\s*at\\s*\\(\\s*['\"]([\\d:]+)['\"]\\s*\\))?\\s*\\.\\s*do\\s*\\(\\s*([\\w.]+)");
  private static final Pattern KW =
      Pattern.compile("(\\w+)\\s*=\\s*(['\"][^'\"]*['\"]|[\\w.*/-]+)");

  private PySched() {}

  static List<CodeNode> scan(SourceFile file) {
    String path = file.path();
    if (!path.endsWith(".py")
        || io.github.drsmin.sysmri.core.quality.QualityScan.testPath(path)) { // D-134
      return List.of();
    }
    String t = uncomment(file.content());
    if (!t.contains("schedule") && !t.contains("add_job") && !t.contains("periodic")) {
      return List.of();
    }
    String stem = path.substring(path.lastIndexOf('/') + 1).replaceFirst("\\.py$", "");
    List<CodeNode> out = new ArrayList<>();
    celery(path, t, stem, out);
    Matcher aj = ADD_JOB.matcher(t);
    while (aj.find()) {
      out.add(
          aps(
              path,
              line(t, aj.start()),
              stem,
              new String[] {aj.group(1), aj.group(2), aj.group(3)},
              aj.group()));
    }
    Matcher jd = JOB_DECO.matcher(t);
    while (jd.find()) {
      out.add(
          aps(
              path,
              line(t, jd.start()),
              stem,
              new String[] {jd.group(3), jd.group(1), jd.group(2)},
              jd.group().split("\n")[0]));
    }
    Matcher fc = FROM_CRONTAB.matcher(t);
    while (fc.find()) {
      out.add(
          new SchedFact.Builder(LANG, path, line(t, fc.start()), SchedFact.K_APSCHEDULER)
              .name(fc.group(1))
              .put(SchedFact.CRON, fc.group(2))
              .add(SchedFact.TARGETS, dotted(stem, fc.group(1)))
              .put(SchedFact.EVIDENCE, fc.group())
              .build());
    }
    Matcher ev = EVERY.matcher(t);
    while (ev.find()) {
      out.add(every(path, t, stem, ev));
    }
    return out;
  }

  /** Celery beat_schedule 사전·add_periodic_task·@periodic_task. */
  private static void celery(String path, String t, String stem, List<CodeNode> out) {
    Matcher bt = BEAT_TASK.matcher(t);
    while (bt.find()) {
      int open = t.lastIndexOf('{', bt.start());
      int close = t.indexOf('}', bt.end());
      Matcher sc = BEAT_SCHEDULE.matcher(open < 0 || close < 0 ? "" : t.substring(open, close));
      if (!sc.find()) {
        continue;
      }
      Matcher key =
          Pattern.compile("['\"]([^'\"]+)['\"]\\s*:\\s*\\{\\s*$")
              .matcher(t.substring(Math.max(0, open - 200), open + 1));
      String name = key.find() ? key.group(1) : bt.group(1);
      out.add(
          when(
                  new SchedFact.Builder(LANG, path, line(t, bt.start()), SchedFact.K_CELERY)
                      .name(name),
                  sc.group(1))
              .add(SchedFact.TARGETS, bt.group(1))
              .add(SchedFact.ALIASES, bt.group(1))
              .put(SchedFact.EVIDENCE, "'task': '" + bt.group(1) + "', 'schedule': " + sc.group(1))
              .build());
    }
    Matcher pt = PERIODIC.matcher(t);
    while (pt.find()) {
      out.add(
          when(
                  new SchedFact.Builder(LANG, path, line(t, pt.start()), SchedFact.K_CELERY)
                      .name(pt.group(2)),
                  pt.group(1))
              .add(SchedFact.TARGETS, dotted(stem, pt.group(2)))
              .put(SchedFact.EVIDENCE, pt.group())
              .build());
    }
    Matcher pd = PERIODIC_DECO.matcher(t);
    while (pd.find()) {
      out.add(
          when(
                  new SchedFact.Builder(LANG, path, line(t, pd.start()), SchedFact.K_CELERY)
                      .name(pd.group(2)),
                  pd.group(1))
              .add(SchedFact.TARGETS, stem + "." + pd.group(2))
              .put(SchedFact.EVIDENCE, pd.group().split("\n")[0])
              .build());
    }
  }

  /** schedule 라이브러리 every(n).unit[.at("HH:MM")].do(fn). */
  private static CodeNode every(String path, String t, String stem, Matcher ev) {
    SchedFact.Builder b =
        new SchedFact.Builder(LANG, path, line(t, ev.start()), SchedFact.K_SCHEDULE_PY)
            .name(ev.group(4))
            .add(SchedFact.TARGETS, dotted(stem, ev.group(4)))
            .put(SchedFact.EVIDENCE, ev.group());
    long n = ev.group(1).isEmpty() ? 1 : Long.parseLong(ev.group(1));
    String unit = ev.group(2);
    String at = ev.group(3);
    if (unit.startsWith("second") || unit.startsWith("minute") || unit.startsWith("hour")) {
      long sec = unit.startsWith("second") ? 1 : unit.startsWith("minute") ? 60 : 3600;
      return b.put(SchedFact.EVERY, String.valueOf(n * sec)).build();
    }
    String[] hm = (at == null ? "00:00" : at).split(":");
    String dow = "*";
    if (unit.startsWith("week")) {
      dow = "1";
    } else if (!unit.startsWith("day")) {
      dow = unit.substring(0, 3).toUpperCase(java.util.Locale.ROOT);
    }
    return b.put(
            SchedFact.CRON, Integer.parseInt(hm[1]) + " " + Integer.parseInt(hm[0]) + " * * " + dow)
        .build();
  }

  /** 이 파일 안 이름이면 "<모듈>.<이름>", 점 이름이면 그대로. */
  private static String dotted(String stem, String name) {
    return name.contains(".") ? name : stem + "." + name;
  }

  /** APScheduler 잡 하나. fka = {함수, 트리거 종류, 인자}. */
  private static CodeNode aps(String path, int line, String stem, String[] fka, String ev) {
    String fn = fka[0];
    String kind = fka[1];
    Map<String, String> kw = kwargs(fka[2]);
    SchedFact.Builder b =
        new SchedFact.Builder(LANG, path, line, SchedFact.K_APSCHEDULER)
            .name(fn)
            .add(SchedFact.TARGETS, dotted(stem, fn))
            .put(SchedFact.EVIDENCE, ev.replaceAll("\\s+", " "));
    if (kind.equals("interval")) {
      long s =
          num(kw, "weeks") * 604800
              + num(kw, "days") * 86400
              + num(kw, "hours") * 3600
              + num(kw, "minutes") * 60
              + num(kw, "seconds");
      b.put(SchedFact.EVERY, String.valueOf(Math.max(1, s)));
    } else {
      b.put(SchedFact.CRON, apsCron(kw));
    }
    if (kw.containsKey("max_instances") && !"1".equals(kw.get("max_instances"))) {
      b.put(SchedFact.ASYNC, "true");
    }
    return b.build();
  }

  /** APScheduler cron 인자 → 6칸 식. 지정한 가장 작은 칸보다 작은 칸은 최솟값, 큰 칸은 *. */
  static String apsCron(Map<String, String> kw) {
    String[] order = {"second", "minute", "hour", "day", "month"};
    int least = -1;
    for (int i = 0; i < order.length; i++) {
      if (kw.containsKey(order[i])) {
        least = i;
        break;
      }
    }
    String[] f = new String[5];
    for (int i = 0; i < order.length; i++) {
      String v = kw.get(order[i]);
      f[i] = v != null ? v : (least >= 0 && i < least) ? (i == 3 || i == 4 ? "1" : "0") : "*";
    }
    if (least < 0) {
      f[0] = "0";
    }
    String dow = apsDow(kw.getOrDefault("day_of_week", "*"));
    return String.join(" ", f[0], f[1], f[2], f[3], f[4], dow);
  }

  /** APScheduler 요일 숫자 0=월 → 유닉스 0=일. 이름·* 은 그대로. */
  private static String apsDow(String dow) {
    if (!dow.matches("[0-6](-[0-6])?(,[0-6](-[0-6])?)*")) {
      return dow;
    }
    StringBuilder b = new StringBuilder();
    Matcher m = Pattern.compile("\\d").matcher(dow);
    int last = 0;
    while (m.find()) {
      b.append(dow, last, m.start()).append((Integer.parseInt(m.group()) + 1) % 7);
      last = m.end();
    }
    String out = b.append(dow.substring(last)).toString();
    return out.matches("\\d-0") ? out.charAt(0) + "-7" : out;
  }

  /** celery crontab(...)·timedelta(...)·schedule(...)·초. */
  private static SchedFact.Builder when(SchedFact.Builder b, String w) {
    String s = w.trim();
    Map<String, String> kw =
        kwargs(s.contains("(") ? s.substring(s.indexOf('(') + 1, s.lastIndexOf(')')) : "");
    if (s.startsWith("crontab")) {
      b.put(
          SchedFact.CRON,
          String.join(
              " ",
              kw.getOrDefault("minute", "*"),
              kw.getOrDefault("hour", "*"),
              kw.getOrDefault("day_of_month", "*"),
              kw.getOrDefault("month_of_year", "*"),
              kw.getOrDefault("day_of_week", "*")));
    } else if (s.startsWith("timedelta")) {
      long sec =
          num(kw, "weeks") * 604800
              + num(kw, "days") * 86400
              + num(kw, "hours") * 3600
              + num(kw, "minutes") * 60
              + num(kw, "seconds");
      b.put(SchedFact.EVERY, String.valueOf(Math.max(1, sec)));
    } else if (s.startsWith("schedule")) {
      String r = kw.getOrDefault("run_every", s.replaceAll("^schedule\\s*\\(\\s*|\\)$", ""));
      if (r.matches("[\\d.]+")) {
        b.put(SchedFact.EVERY, String.valueOf((long) Double.parseDouble(r)));
      }
    } else if (s.matches("[\\d.]+")) {
      b.put(SchedFact.EVERY, String.valueOf(Math.max(1, (long) Double.parseDouble(s))));
    }
    return b;
  }

  private static long num(Map<String, String> kw, String k) {
    String v = kw.get(k);
    if (v == null) {
      return 0;
    }
    try {
      return (long) Double.parseDouble(v);
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static Map<String, String> kwargs(String s) {
    Map<String, String> m = new LinkedHashMap<>();
    Matcher k = KW.matcher(s);
    while (k.find()) {
      m.put(k.group(1), k.group(2).replaceAll("^['\"]|['\"]$", ""));
    }
    return m;
  }

  private static String uncomment(String s) {
    StringBuilder b = new StringBuilder();
    for (String l : s.replace("\r", "").split("\n", -1)) {
      b.append(l.stripLeading().startsWith("#") ? "" : l).append('\n');
    }
    return b.toString();
  }

  private static int line(String t, int pos) {
    int n = 1;
    for (int i = 0; i < pos; i++) {
      if (t.charAt(i) == '\n') {
        n++;
      }
    }
    return n;
  }

  /** 코드 보안·개인정보 노드에 이어 붙인다(점검하지 않는 파일이면 null 그대로). */
  static List<CodeNode> with(List<CodeNode> sast, SourceFile file) {
    if (sast == null) {
      return null;
    }
    List<CodeNode> out = new ArrayList<>(sast);
    out.addAll(scan(file));
    return out;
  }
}
