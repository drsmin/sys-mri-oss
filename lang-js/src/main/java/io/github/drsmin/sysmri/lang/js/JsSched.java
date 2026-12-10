package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.batch.SchedFact;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JS·TS 플러그인의 스케줄 사실(D-121): node-cron {@code cron.schedule}, cron {@code new CronJob}·{@code
 * CronJob.from}, node-schedule {@code scheduleJob}, NestJS {@code @Cron}·{@code @Interval}. 대상은
 * 함수·메서드 이름으로 싣고 core 가 푼다.
 */
final class JsSched {

  private static final String LANG = JsLinker.LANGUAGE;
  private static final String STR = "['\"`]([^'\"`]+)['\"`]";
  private static final Pattern NODE_CRON =
      Pattern.compile(
          "\\b(?:cron|nodeCron|schedule)\\.schedule\\s*\\(\\s*"
              + STR
              + "\\s*,\\s*(?:async\\s+)?(?!(?:async|function)\\b)(\\w+)?");
  private static final Pattern CRON_JOB =
      Pattern.compile(
          "new\\s+CronJob\\s*\\(\\s*"
              + STR
              + "\\s*,\\s*(?:async\\s+)?(?!(?:async|function)\\b)(\\w+)?");
  private static final Pattern CRON_FROM =
      Pattern.compile(
          "CronJob\\.from\\s*\\(\\s*\\{[^}]*?cronTime\\s*:\\s*"
              + STR
              + "[^}]*?onTick\\s*:\\s*(?:async\\s+)?(?!(?:async|function)\\b)(\\w+)?");
  private static final Pattern SCHEDULE_JOB =
      Pattern.compile(
          "\\bscheduleJob\\s*\\(\\s*(?:['\"][^'\"]*['\"]\\s*,\\s*)?"
              + STR
              + "\\s*,\\s*(?:async\\s+)?(?!(?:async|function)\\b)(\\w+)?");
  private static final Pattern NEST_CRON =
      Pattern.compile("@Cron\\s*\\(\\s*(?:" + STR + "|CronExpression\\.(\\w+))[^)]*\\)");
  private static final Pattern NEST_INTERVAL =
      Pattern.compile("@Interval\\s*\\(\\s*(?:['\"][^'\"]*['\"]\\s*,\\s*)?(\\d+)\\s*\\)");
  private static final Pattern METHOD =
      Pattern.compile(
          "(?:@\\w+\\s*\\([^)]*\\)\\s*)*(?:public\\s+|private\\s+|protected\\s+)?(?:async\\s+)?(\\w+)\\s*\\(");
  private static final Pattern CLASS = Pattern.compile("\\bclass\\s+(\\w+)");
  private static final Pattern EVERY_N = Pattern.compile("EVERY_(\\d+)_(SECONDS|MINUTES|HOURS)");
  private static final Pattern AT = Pattern.compile("EVERY_DAY_AT_(\\d+)(?:_(\\d+))?(AM|PM)");
  private static final Pattern WEEKDAY =
      Pattern.compile("MONDAY_TO_FRIDAY_AT_(\\d+)(?:_(\\d+))?(AM|PM)");

  private JsSched() {}

  static List<CodeNode> scan(SourceFile file) {
    if (io.github.drsmin.sysmri.core.quality.QualityScan.testPath(file.path())) {
      return List.of(); // 시험 코드(D-134)
    }
    String t = uncomment(file.content());
    if (!t.contains("chedule") && !t.contains("Cron") && !t.contains("@Interval")) {
      return List.of();
    }
    String path = file.path();
    List<CodeNode> out = new ArrayList<>();
    for (Pattern p : List.of(NODE_CRON, CRON_JOB, CRON_FROM, SCHEDULE_JOB)) {
      Matcher m = p.matcher(t);
      while (m.find()) {
        String fn = m.group(2);
        out.add(
            new SchedFact.Builder(LANG, path, line(t, m.start()), SchedFact.K_NODE_CRON)
                .name(fn == null ? "cron@" + line(t, m.start()) : fn)
                .put(SchedFact.CRON, m.group(1))
                .add(SchedFact.TARGETS, fn)
                .put(SchedFact.EVIDENCE, m.group().replaceAll("\\s+", " "))
                .build());
      }
    }
    Matcher c = NEST_CRON.matcher(t);
    while (c.find()) {
      String expr = c.group(1) != null ? c.group(1) : nest(c.group(2));
      out.add(nestFact(path, t, c, SchedFact.CRON, expr));
    }
    Matcher iv = NEST_INTERVAL.matcher(t);
    while (iv.find()) {
      out.add(
          nestFact(
              path,
              t,
              iv,
              SchedFact.EVERY,
              String.valueOf(Math.max(1, Long.parseLong(iv.group(1)) / 1000))));
    }
    return out;
  }

  private static CodeNode nestFact(String path, String t, Matcher m, String key, String value) {
    Matcher mm = METHOD.matcher(t);
    String method = mm.find(m.end()) ? mm.group(1) : "";
    String cls = null;
    Matcher cm = CLASS.matcher(t);
    while (cm.find() && cm.start() < m.start()) {
      cls = cm.group(1);
    }
    String name = (cls == null ? "" : cls + ".") + method;
    return new SchedFact.Builder(LANG, path, line(t, m.start()), SchedFact.K_NEST)
        .name(name)
        .put(key, value)
        .add(SchedFact.TARGETS, name)
        .put(SchedFact.EVIDENCE, m.group())
        .build();
  }

  private static final Map<String, String> NEST_NAMES =
      Map.of(
          "EVERY_SECOND", "* * * * * *",
          "EVERY_MINUTE", "0 * * * * *",
          "EVERY_HOUR", "0 0 * * * *",
          "EVERY_DAY_AT_MIDNIGHT", "0 0 0 * * *",
          "EVERY_DAY", "0 0 0 * * *",
          "EVERY_DAY_AT_NOON", "0 0 12 * * *",
          "EVERY_WEEK", "0 0 0 * * 0",
          "EVERY_WEEKDAY", "0 0 0 * * 1-5",
          "EVERY_WEEKEND", "0 0 0 * * 6,0",
          "EVERY_1ST_DAY_OF_MONTH_AT_MIDNIGHT", "0 0 0 1 * *");

  /** NestJS {@code CronExpression} 이름 → 6칸 식(모르면 이름 그대로 — cron.check 가 잡는다). */
  static String nest(String name) {
    String n = name.toUpperCase(Locale.ROOT);
    String known = NEST_NAMES.get(n);
    if (known != null) {
      return known;
    }
    Matcher e = EVERY_N.matcher(n);
    if (e.matches()) {
      String v = "*/" + e.group(1);
      return switch (e.group(2)) {
        case "SECONDS" -> v + " * * * * *";
        case "MINUTES" -> "0 " + v + " * * * *";
        default -> "0 0 " + v + " * * *";
      };
    }
    Matcher a = AT.matcher(n);
    if (a.matches()) {
      return "0 " + min(a) + " " + hour(a) + " * * *";
    }
    Matcher w = WEEKDAY.matcher(n);
    if (w.matches()) {
      return "0 " + min(w) + " " + hour(w) + " * * 1-5";
    }
    return "CronExpression." + name;
  }

  private static int hour(Matcher m) {
    int h = Integer.parseInt(m.group(1)) % 12;
    return m.group(3).equals("PM") ? h + 12 : h;
  }

  private static int min(Matcher m) {
    return m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
  }

  private static String uncomment(String s) {
    StringBuilder b = new StringBuilder();
    for (String l : s.replace("\r", "").split("\n", -1)) {
      b.append(l.stripLeading().startsWith("//") ? "" : l).append('\n');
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
