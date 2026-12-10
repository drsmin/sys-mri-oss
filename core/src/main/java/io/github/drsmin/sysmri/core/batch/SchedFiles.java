package io.github.drsmin.sysmri.core.batch;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 언어와 상관없는 스케줄 파일(D-121): crontab(사용자·{@code /etc/crontab}·{@code cron.d}), 배치 셸 스크립트, Kubernetes
 * CronJob, Control-M 작업 정의 XML(은행 배치 스케줄러). 언어 플러그인 하나(Java)가 불러 사실 노드를 싣는다.
 */
public final class SchedFiles {

  private static final Pattern SCRIPT = Pattern.compile("([\\w.-]+\\.(?:sh|ksh|bash|csh))\\b");
  private static final Pattern JAVA_MAIN =
      Pattern.compile("\\bjava\\b[^\\n;|&]*?\\s((?:[a-z_][\\w]*\\.){2,}[A-Z][\\w$]*)(?=\\s|$|;)");
  private static final Pattern JOB_PARAM =
      Pattern.compile(
          "(?:spring\\.batch\\.job\\.names?|spring\\.batch\\.job\\.name|job\\.name|jobName|JOB_NAME)\\s*=\\s*[\"']?([\\w.-]+)");
  private static final Pattern ENV = Pattern.compile("^[A-Za-z_]\\w*\\s*=.*");
  private static final Pattern USER = Pattern.compile("[a-z_][a-z0-9_-]*");
  private static final Pattern ATTR = Pattern.compile("([A-Z_]+)\\s*=\\s*\"([^\"]*)\"");

  private SchedFiles() {}

  /** crontab 으로 볼 파일인가(이름·폴더). */
  public static boolean crontab(String path) {
    String p = path.replace('\\', '/').toLowerCase(Locale.ROOT);
    String name = p.substring(p.lastIndexOf('/') + 1);
    return name.equals("crontab")
        || name.endsWith(".cron")
        || name.endsWith(".crontab")
        || name.equals("cron.txt")
        || p.contains("/cron.d/");
  }

  /** 배치 셸로 볼 파일인가. */
  public static boolean shell(String path) {
    String n = path.toLowerCase(Locale.ROOT);
    return n.endsWith(".sh") || n.endsWith(".ksh") || n.endsWith(".bash") || n.endsWith(".csh");
  }

  /** 명령 한 줄에서 실행 대상: 셸 → {@code sh:}, Java main 클래스, Spring Batch 잡 이름 → {@code job:}. */
  public static Set<String> commandTargets(String cmd) {
    Set<String> out = new LinkedHashSet<>();
    Matcher s = SCRIPT.matcher(cmd);
    while (s.find()) {
      out.add("sh:" + s.group(1));
    }
    Matcher j = JAVA_MAIN.matcher(cmd);
    while (j.find()) {
      out.add("java:" + j.group(1));
    }
    Matcher b = JOB_PARAM.matcher(cmd);
    while (b.find()) {
      for (String name : b.group(1).split(",")) {
        out.add("job:" + name);
      }
    }
    return out;
  }

  /** crontab 한 파일: 줄마다 사실 하나. */
  public static List<CodeNode> crontab(String language, String path, String content) {
    List<CodeNode> out = new ArrayList<>();
    String[] lines = content.replace("\r", "").split("\n");
    boolean system = path.replace('\\', '/').contains("/etc/") || path.contains("cron.d/");
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].trim();
      if (line.isEmpty() || line.startsWith("#") || ENV.matcher(line).matches()) {
        continue;
      }
      String[] t = line.split("\\s+");
      String expr;
      int cmdAt;
      if (t[0].startsWith("@")) {
        if (t[0].equals("@reboot")) {
          continue;
        }
        expr = t[0];
        cmdAt = 1;
      } else if (t.length >= 6) {
        expr = String.join(" ", t[0], t[1], t[2], t[3], t[4]);
        cmdAt = 5;
      } else {
        continue;
      }
      if (system && t.length > cmdAt + 1 && USER.matcher(t[cmdAt]).matches()) {
        cmdAt++;
      }
      String cmd = String.join(" ", java.util.Arrays.copyOfRange(t, cmdAt, t.length));
      Set<String> targets = commandTargets(cmd);
      out.add(
          new SchedFact.Builder(language, path, i + 1, SchedFact.K_CRONTAB)
              .name(name(targets, cmd))
              .put(SchedFact.CRON, expr)
              .addAll(SchedFact.TARGETS, targets)
              .put(SchedFact.EVIDENCE, line)
              .build());
    }
    return out;
  }

  private static String name(Set<String> targets, String cmd) {
    for (String t : targets) {
      String v = t.substring(t.indexOf(':') + 1);
      return t.startsWith("java:") ? v.substring(v.lastIndexOf('.') + 1) : v;
    }
    String first = cmd.split("\\s+")[0];
    return first.substring(first.lastIndexOf('/') + 1);
  }

  /** 배치 셸: 실행 대상(Java main·Spring Batch 잡·다른 셸)이 있을 때만 사실 하나. */
  public static CodeNode shellScript(String language, String path, String content) {
    Set<String> targets = new LinkedHashSet<>();
    String evidence = "";
    int at = 0;
    String[] lines = content.replace("\r", "").split("\n");
    String self = path.substring(path.replace('\\', '/').lastIndexOf('/') + 1);
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].trim();
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }
      Set<String> t = commandTargets(line);
      t.remove("sh:" + self);
      if (!t.isEmpty() && evidence.isEmpty()) {
        evidence = line;
        at = i + 1;
      }
      targets.addAll(t);
    }
    if (targets.isEmpty()) {
      return null;
    }
    return new SchedFact.Builder(language, path, at, SchedFact.K_SHELL)
        .name(self)
        .addAll(SchedFact.TARGETS, targets)
        .put(SchedFact.EVIDENCE, evidence)
        .build();
  }

  /** Kubernetes CronJob(문서마다). */
  public static List<CodeNode> k8s(String language, String path, String content) {
    List<CodeNode> out = new ArrayList<>();
    String text = content.replace("\r", "");
    int offset = 0;
    for (String doc : text.split("(?m)^---\\s*$")) {
      int base = offset;
      offset += doc.length() + 4;
      if (!Pattern.compile("(?m)^kind:\\s*CronJob\\b").matcher(doc).find()) {
        continue;
      }
      Matcher sch =
          Pattern.compile("(?m)^\\s*schedule:\\s*[\"']?([^\"'#\\n]+?)[\"']?\\s*(?:#.*)?$")
              .matcher(doc);
      if (!sch.find()) {
        continue;
      }
      Matcher nm = Pattern.compile("(?m)^\\s*name:\\s*[\"']?([\\w.-]+)").matcher(doc);
      Set<String> targets = new LinkedHashSet<>();
      Matcher cmd = Pattern.compile("(?m)^\\s*(?:-\\s*)?(?:command|args)?:?\\s*(.*)$").matcher(doc);
      while (cmd.find()) {
        targets.addAll(commandTargets(cmd.group(1).replaceAll("[\\[\\]\",']", " ")));
      }
      int line = lineOf(text, base + sch.start(1));
      SchedFact.Builder b =
          new SchedFact.Builder(language, path, line, SchedFact.K_K8S)
              .name(nm.find() ? nm.group(1) : "cronjob")
              .put(SchedFact.CRON, sch.group(1).trim())
              .addAll(SchedFact.TARGETS, targets)
              .put(SchedFact.EVIDENCE, "schedule: " + sch.group(1).trim());
      if (Pattern.compile("concurrencyPolicy:\\s*Forbid").matcher(doc).find()) {
        b.put(SchedFact.LOCK, "forbid");
      }
      Matcher tz = Pattern.compile("timeZone:\\s*[\"']?([\\w/+-]+)").matcher(doc);
      if (tz.find()) {
        b.put(SchedFact.ZONE, tz.group(1));
      }
      out.add(b.build());
    }
    return out;
  }

  /** Control-M 작업 정의 XML 인가. */
  public static boolean controlM(String content) {
    return content.contains("<JOB ") && content.contains("JOBNAME=");
  }

  private record CtmJob(
      String name, Map<String, String> a, int line, List<String> in, List<String> out) {}

  /** Control-M 작업 정의: JOB 마다 사실 하나, INCOND·OUTCOND 로 앞 작업을 잇는다. */
  public static List<CodeNode> controlM(String language, String path, String content) {
    List<CtmJob> jobs = new ArrayList<>();
    Matcher m =
        Pattern.compile("<JOB\\s([^>]*?)(/?)>(.*?)(?:</JOB>|(?=<JOB\\s)|\\z)", Pattern.DOTALL)
            .matcher(content);
    while (m.find()) {
      Map<String, String> a = attrs(m.group(1));
      String body = m.group(2).isEmpty() ? m.group(3) : "";
      List<String> in = new ArrayList<>();
      List<String> outs = new ArrayList<>();
      conds(body, in, outs);
      jobs.add(
          new CtmJob(a.getOrDefault("JOBNAME", "job"), a, lineOf(content, m.start()), in, outs));
    }
    Map<String, List<String>> producers = new LinkedHashMap<>();
    jobs.forEach(
        j ->
            j.out()
                .forEach(o -> producers.computeIfAbsent(o, k -> new ArrayList<>()).add(j.name())));
    List<CodeNode> nodes = new ArrayList<>();
    for (CtmJob j : jobs) {
      SchedFact.Builder b =
          new SchedFact.Builder(language, path, j.line(), SchedFact.K_CONTROLM).name(j.name());
      String from = j.a().getOrDefault("TIMEFROM", "");
      ctmTiming(b, j.a(), from);
      String cmd = j.a().getOrDefault("CMDLINE", "");
      b.addAll(SchedFact.TARGETS, ctmTargets(cmd, j.a().getOrDefault("MEMNAME", "")));
      for (String c : j.in()) {
        producers.getOrDefault(c, List.of()).stream()
            .filter(p -> !p.equals(j.name()))
            .forEach(p -> b.add(SchedFact.AFTER, p));
      }
      b.put(
          SchedFact.EVIDENCE,
          "JOBNAME="
              + j.name()
              + (from.isEmpty() ? "" : " TIMEFROM=" + from)
              + (cmd.isEmpty() ? "" : " CMDLINE=" + cmd));
      nodes.add(b.build());
    }
    return nodes;
  }

  /** INCOND → in, 지우지 않는 OUTCOND → out. */
  private static void conds(String body, List<String> in, List<String> outs) {
    Matcher c = Pattern.compile("<(INCOND|OUTCOND)\\s([^>]*)>").matcher(body);
    while (c.find()) {
      Map<String, String> ca = attrs(c.group(2));
      String n = ca.getOrDefault("NAME", "");
      if (c.group(1).equals("INCOND")) {
        in.add(n);
      } else if (!"DEL".equalsIgnoreCase(ca.getOrDefault("SIGN", "+"))
          && !"-".equals(ca.get("SIGN"))) {
        outs.add(n);
      }
    }
  }

  /** CYCLIC+INTERVAL → 간격, TIMEFROM(HHMM)+WEEKDAYS → cron. */
  private static void ctmTiming(SchedFact.Builder b, Map<String, String> a, String from) {
    String cyclic = a.getOrDefault("CYCLIC", "0");
    Matcher iv = Pattern.compile("(\\d+)([MHD])").matcher(a.getOrDefault("INTERVAL", ""));
    if (("1".equals(cyclic) || "Y".equalsIgnoreCase(cyclic)) && iv.find()) {
      long unit =
          switch (iv.group(2)) {
            case "H" -> 3600;
            case "D" -> 86400;
            default -> 60;
          };
      b.put(SchedFact.EVERY, String.valueOf(Long.parseLong(iv.group(1)) * unit));
      b.put(SchedFact.MODE, "cyclic");
    } else if (from.matches("\\d{4}")) {
      String dow = weekdays(a.getOrDefault("WEEKDAYS", ""));
      b.put(
          SchedFact.CRON,
          Integer.parseInt(from.substring(2))
              + " "
              + Integer.parseInt(from.substring(0, 2))
              + " "
              + monthDays(a.getOrDefault("DAYS", ""))
              + " * "
              + dow);
    }
  }

  private static Set<String> ctmTargets(String cmd, String mem) {
    Set<String> targets = commandTargets(cmd);
    if (!mem.isEmpty()) {
      targets.addAll(commandTargets(mem));
      if (targets.isEmpty()) {
        targets.add("sh:" + mem);
      }
    }
    return targets;
  }

  /** Control-M DAYS(그 달 날짜 목록, ALL) → cron 날짜 칸. 그 밖(LASTDAY·달력)은 *. */
  private static String monthDays(String d) {
    String s = d.trim();
    return s.matches("\\d{1,2}(,\\d{1,2})*") ? s : "*";
  }

  /** Control-M WEEKDAYS(0=일, ALL) → cron 요일 칸. */
  private static String weekdays(String w) {
    String s = w.trim();
    if (s.isEmpty() || s.equalsIgnoreCase("ALL")) {
      return "*";
    }
    return s.matches("[0-6](,[0-6])*") ? s : "*";
  }

  private static Map<String, String> attrs(String s) {
    Map<String, String> a = new LinkedHashMap<>();
    Matcher m = ATTR.matcher(s);
    while (m.find()) {
      a.put(m.group(1), m.group(2));
    }
    return a;
  }

  static int lineOf(String text, int pos) {
    int n = 1;
    for (int i = 0; i < pos && i < text.length(); i++) {
      if (text.charAt(i) == '\n') {
        n++;
      }
    }
    return n;
  }
}
