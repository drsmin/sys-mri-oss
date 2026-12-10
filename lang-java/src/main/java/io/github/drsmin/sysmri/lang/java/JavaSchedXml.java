package io.github.drsmin.sysmri.lang.java;

import static io.github.drsmin.sysmri.lang.java.JavaSched.LANG;
import static io.github.drsmin.sysmri.lang.java.JavaSched.RAW_EVERY_MS;
import static io.github.drsmin.sysmri.lang.java.JavaSched.RAW_REFS;
import static io.github.drsmin.sysmri.lang.java.JavaSched.lineOf;
import static io.github.drsmin.sysmri.lang.java.JavaSched.set;
import static io.github.drsmin.sysmri.lang.java.JavaSched.tables;

import io.github.drsmin.sysmri.core.batch.SchedFact;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Java 플러그인 스케줄 사실(D-121)의 설정 파일 몫: Spring XML(Quartz 트리거·잡 상세 빈, {@code <task:scheduled>}, Spring
 * Batch 잡·스텝·청크), {@code quartz_jobs.xml}, {@code .properties}·{@code .yml}(자리 표시자 값·Quartz 클러스터).
 * {@link JavaSched} 가 부른다.
 */
final class JavaSchedXml {

  private static final Pattern XML_TAG = Pattern.compile("<(bean|task:scheduled)\\b([^>]*?)(/?)>");
  private static final Pattern XML_ATTR = Pattern.compile("([\\w:-]+)\\s*=\\s*\"([^\"]*)\"");
  private static final Pattern XML_PROP =
      Pattern.compile(
          "<property\\s+name\\s*=\\s*\"(\\w+)\"\\s*(?:(value|ref)\\s*=\\s*\"([^\"]*)\"\\s*/?>|>\\s*(?:<value>([^<]*)</value>|<ref\\s+(?:bean|local)\\s*=\\s*\"([^\"]+)\"\\s*/>))");
  private static final Pattern XML_JOB =
      Pattern.compile(
          "<((?:batch:)?job)\\s([^>]*\\bid\\s*=\\s*\"[^\"]+\"[^>]*)>([\\s\\S]*?)</\\1>");
  private static final Pattern XML_STEP =
      Pattern.compile("<((?:batch:)?step)\\s([^>]*?)(?:/>|>([\\s\\S]*?)</\\1>)");
  private static final Pattern XML_TASKLET = Pattern.compile("<(?:batch:)?tasklet\\b([^>]*)>");
  private static final Pattern XML_CHUNK = Pattern.compile("<(?:batch:)?chunk\\b([^>]*)>");
  private static final Pattern QJ_JOB = Pattern.compile("<job>([\\s\\S]*?)</job>");
  private static final Pattern QJ_TRIGGER = Pattern.compile("<(cron|simple)>([\\s\\S]*?)</\\1>");

  private JavaSchedXml() {}

  // ── XML ──

  static void xml(String path, String t, JavaSched.Part p) {
    if (t.contains("<job-scheduling-data")
        || (t.contains("<job-class>") && t.contains("<cron-expression>"))) {
      quartzJobs(path, t, p);
      return;
    }
    Map<String, String[]> triggerBeans = new LinkedHashMap<>();
    Matcher m = XML_TAG.matcher(t);
    while (m.find()) {
      Map<String, String> a = attrs(m.group(2));
      if (m.group(1).equals("task:scheduled")) {
        p.facts().add(taskScheduled(path, t, m, a));
      } else {
        bean(path, t, m, a, p, triggerBeans);
      }
    }
    triggerBeans.forEach((id, v) -> p.facts().add(trigger(path, id, v)));
    batchXml(path, t, p);
  }

  private static SchedFact.Builder taskScheduled(
      String path, String t, Matcher m, Map<String, String> a) {
    String ref = a.getOrDefault("ref", "");
    String method = a.containsKey("method") ? a.get("method") : null;
    SchedFact.Builder b =
        new SchedFact.Builder(LANG, path, lineOf(t, m.start()), SchedFact.K_TASK_XML)
            .name(ref + (method != null ? "." + method : ""))
            .add(SchedFact.TARGETS, "bean:" + ref + (method != null ? "#" + method : ""))
            .put(SchedFact.EVIDENCE, m.group().replaceAll("\\s+", " "));
    if (a.containsKey("cron")) {
      b.put(SchedFact.CRON, a.get("cron"));
    } else if (a.containsKey("fixed-delay") || a.containsKey("fixed-rate")) {
      b.put(SchedFact.MODE, a.containsKey("fixed-delay") ? "fixedDelay" : "fixedRate");
      b.put(RAW_EVERY_MS, a.getOrDefault("fixed-delay", a.get("fixed-rate")));
    }
    return b;
  }

  /** {@code <bean>}: id→클래스, 잡 상세·트리거 빈, 리더·라이터 SQL. */
  private static void bean(
      String path,
      String t,
      Matcher m,
      Map<String, String> a,
      JavaSched.Part p,
      Map<String, String[]> triggerBeans) {
    String id = a.getOrDefault("id", a.getOrDefault("name", ""));
    String cls = a.getOrDefault("class", "");
    if (!id.isEmpty() && !cls.isEmpty()) {
      p.beans().put(id, cls);
    }
    if (m.group(3).equals("/")) {
      return;
    }
    int end = t.indexOf("</bean>", m.end());
    Map<String, String> props = props(end < 0 ? "" : t.substring(m.end(), end));
    String simple = cls.substring(cls.lastIndexOf('.') + 1);
    if (isDetail(simple)) {
      p.details().put(id, detail(props));
    } else if (isTrigger(simple, props)) {
      triggerBeans.put(
          id.isEmpty() ? "trigger" + m.start() : id,
          new String[] {
            props.getOrDefault("jobDetail", ""),
            props.get("cronExpression"),
            props.get("repeatInterval"),
            String.valueOf(lineOf(t, m.start()))
          });
    }
    beanSql(path, id, props, p);
    p.details().remove("");
    p.beanSql().remove("");
  }

  private static boolean isDetail(String simple) {
    return simple.startsWith("JobDetail") || simple.equals("MethodInvokingJobDetailFactoryBean");
  }

  private static boolean isTrigger(String simple, Map<String, String> props) {
    return simple.contains("Trigger")
        && (props.containsKey("cronExpression") || props.containsKey("repeatInterval"));
  }

  private static Map<String, String> props(String body) {
    Map<String, String> props = new LinkedHashMap<>();
    Matcher pr = XML_PROP.matcher(body);
    while (pr.find()) {
      String v = pr.group(3);
      if (v == null) {
        v = pr.group(4) != null ? pr.group(4).trim() : pr.group(5);
      }
      props.put(pr.group(1), v);
    }
    return props;
  }

  /** 잡 상세 빈 → {대상, 잠금}. */
  private static String[] detail(Map<String, String> props) {
    String target = "";
    if (props.containsKey("jobClass")) {
      target = LANG + ":" + props.get("jobClass");
    } else if (props.containsKey("targetObject")) {
      target =
          "bean:"
              + props.get("targetObject")
              + (props.containsKey("targetMethod") ? "#" + props.get("targetMethod") : "");
    }
    String lock = "false".equals(props.get("concurrent")) ? "concurrent-false" : "";
    return new String[] {target, lock};
  }

  private static void beanSql(String path, String id, Map<String, String> props, JavaSched.Part p) {
    if (!props.containsKey("sql")
        && !props.containsKey("queryId")
        && !props.containsKey("statementId")) {
      return;
    }
    SchedFact.Builder tmp = new SchedFact.Builder(LANG, path, 0, "tmp");
    if (props.containsKey("sql")) {
      tables(props.get("sql"), tmp);
    }
    for (String k : List.of("queryId", "statementId")) {
      if (props.containsKey(k)) {
        tmp.add(SchedFact.QUERIES, props.get(k));
      }
    }
    p.beanSql()
        .put(
            id,
            new JavaSched.BeanSql(
                set(tmp.get(SchedFact.READS)),
                set(tmp.get(SchedFact.WRITES)),
                set(tmp.get(SchedFact.WRITE_OPS)),
                set(tmp.get(SchedFact.QUERIES)),
                "",
                ""));
  }

  /** 트리거 빈 {잡 상세, cron, 간격(ms), 줄} → Quartz 사실. */
  private static SchedFact.Builder trigger(String path, String id, String[] v) {
    SchedFact.Builder b =
        new SchedFact.Builder(LANG, path, Integer.parseInt(v[3]), SchedFact.K_QUARTZ)
            .name(v[0].isEmpty() ? id : v[0])
            .add(SchedFact.ALIASES, id)
            .put(
                SchedFact.EVIDENCE,
                v[1] != null ? "cronExpression=" + v[1] : "repeatInterval=" + v[2]);
    if (v[1] != null) {
      b.put(SchedFact.CRON, v[1]).put(SchedFact.QUARTZ, "true");
    } else {
      b.put(RAW_EVERY_MS, v[2]);
    }
    if (!v[0].isEmpty()) {
      b.add(SchedFact.TARGETS, "detail:" + v[0]);
    }
    return b;
  }

  private static void batchXml(String path, String t, JavaSched.Part p) {
    Matcher j = XML_JOB.matcher(t);
    while (j.find()) {
      Map<String, String> a = attrs(j.group(2));
      SchedFact.Builder job =
          new SchedFact.Builder(LANG, path, lineOf(t, j.start()), SchedFact.K_JOB)
              .name(a.get("id"))
              .put(SchedFact.EVIDENCE, "<" + j.group(1) + " " + j.group(2).trim() + ">");
      if ("false".equals(a.get("restartable"))) {
        job.put(SchedFact.RESTART, "false");
      }
      Matcher s = XML_STEP.matcher(j.group(3));
      while (s.find()) {
        Map<String, String> sa = attrs(s.group(2));
        String sid = sa.getOrDefault("id", "");
        if (sid.isEmpty()) {
          continue;
        }
        job.add(SchedFact.STEPS, sid);
        p.facts()
            .add(
                step(
                    path,
                    lineOf(t, j.start(3) + s.start()),
                    a.get("id") + "." + sid,
                    sid,
                    s.group(3) == null ? "" : s.group(3)));
      }
      p.facts().add(job);
    }
  }

  /** {@code <step>} 하나: 청크(커밋 간격·리더/라이터 참조·재시도) 또는 태스클릿 참조. */
  private static SchedFact.Builder step(
      String path, int line, String alias, String sid, String body) {
    SchedFact.Builder st =
        new SchedFact.Builder(LANG, path, line, SchedFact.K_STEP)
            .name(sid)
            .add(SchedFact.ALIASES, alias);
    Matcher tk = XML_TASKLET.matcher(body);
    Map<String, String> ta = tk.find() ? attrs(tk.group(1)) : Map.of();
    Matcher ck = XML_CHUNK.matcher(body);
    if (ck.find()) {
      Map<String, String> ca = attrs(ck.group(1));
      st.put(SchedFact.CHUNK, ca.get("commit-interval"));
      st.put(SchedFact.EVIDENCE, "<chunk " + ck.group(1).trim() + ">");
      for (String k : List.of("reader", "processor", "writer")) {
        if (ca.containsKey(k)) {
          st.add(RAW_REFS, ca.get(k) + "|");
        }
      }
      if (ca.containsKey("skip-limit") || ca.containsKey("retry-limit")) {
        st.put(SchedFact.FAULT, "true");
      }
    } else if (ta.containsKey("ref")) {
      st.put(SchedFact.TASKLET, "true");
      st.add(RAW_REFS, ta.get("ref") + "|");
      st.put(SchedFact.EVIDENCE, "<tasklet ref=\"" + ta.get("ref") + "\">");
    }
    return st;
  }

  private static void quartzJobs(String path, String t, JavaSched.Part p) {
    Map<String, String> classes = new LinkedHashMap<>();
    Matcher j = QJ_JOB.matcher(t);
    while (j.find()) {
      String name = tag(j.group(1), "name");
      String cls = tag(j.group(1), "job-class");
      if (!name.isEmpty() && !cls.isEmpty()) {
        classes.put(name, cls);
      }
    }
    Matcher tr = QJ_TRIGGER.matcher(t);
    while (tr.find()) {
      String body = tr.group(2);
      String job = tag(body, "job-name");
      SchedFact.Builder b =
          new SchedFact.Builder(LANG, path, lineOf(t, tr.start()), SchedFact.K_QUARTZ)
              .name(job.isEmpty() ? tag(body, "name") : job)
              .add(SchedFact.ALIASES, tag(body, "name"));
      if (tr.group(1).equals("cron")) {
        b.put(SchedFact.CRON, tag(body, "cron-expression")).put(SchedFact.QUARTZ, "true");
        b.put(
            SchedFact.EVIDENCE,
            "<cron-expression>" + tag(body, "cron-expression") + "</cron-expression>");
      } else {
        b.put(RAW_EVERY_MS, tag(body, "repeat-interval"));
        b.put(
            SchedFact.EVIDENCE,
            "<repeat-interval>" + tag(body, "repeat-interval") + "</repeat-interval>");
      }
      String cls = classes.get(job);
      if (cls != null) {
        b.add(SchedFact.TARGETS, LANG + ":" + cls);
        b.add(SchedFact.ALIASES, cls.substring(cls.lastIndexOf('.') + 1));
      }
      p.facts().add(b);
    }
  }

  private static String tag(String body, String name) {
    Matcher m = Pattern.compile("<" + name + ">\\s*([^<]*?)\\s*</" + name + ">").matcher(body);
    return m.find() ? m.group(1) : "";
  }

  private static Map<String, String> attrs(String s) {
    Map<String, String> a = new LinkedHashMap<>();
    Matcher m = XML_ATTR.matcher(s);
    while (m.find()) {
      a.put(m.group(1), m.group(2));
    }
    return a;
  }

  // ── 설정 ──

  static void properties(String path, String t, JavaSched.Part p) {
    String[] lines = t.split("\n");
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i].trim();
      if (l.isEmpty() || l.startsWith("#") || l.startsWith("!")) {
        continue;
      }
      Matcher m = Pattern.compile("^([^=:\\s]+)\\s*[=:]\\s*(.*)$").matcher(l);
      if (m.matches()) {
        p.props().putIfAbsent(m.group(1), m.group(2).trim());
        clustered(path, i + 1, m.group(1), m.group(2).trim(), p);
      }
    }
  }

  /** 들여쓰기로 펼친 yml 키(목록·여러 문서는 단순하게). */
  static void yaml(String path, String t, JavaSched.Part p) {
    List<int[]> stackIndent = new ArrayList<>();
    List<String> stackKey = new ArrayList<>();
    String[] lines = t.split("\n");
    for (int i = 0; i < lines.length; i++) {
      String raw = lines[i];
      String l = raw.trim();
      if (l.isEmpty() || l.startsWith("#") || l.startsWith("-") || l.equals("---")) {
        continue;
      }
      Matcher m = Pattern.compile("^([\\w.\\-\\[\\]]+)\\s*:\\s*(.*?)\\s*(?:#.*)?$").matcher(l);
      if (!m.matches()) {
        continue;
      }
      int indent = raw.length() - raw.stripLeading().length();
      while (!stackIndent.isEmpty() && stackIndent.get(stackIndent.size() - 1)[0] >= indent) {
        stackIndent.remove(stackIndent.size() - 1);
        stackKey.remove(stackKey.size() - 1);
      }
      String key = (stackKey.isEmpty() ? "" : String.join(".", stackKey) + ".") + m.group(1);
      String v = m.group(2);
      if (v.isEmpty()) {
        stackIndent.add(new int[] {indent});
        stackKey.add(m.group(1));
      } else {
        String val = v.replaceAll("^[\"']|[\"']$", "");
        p.props().putIfAbsent(key, val);
        clustered(path, i + 1, key, val, p);
      }
    }
  }

  private static void clustered(String path, int line, String key, String value, JavaSched.Part p) {
    if (key.toLowerCase(Locale.ROOT).endsWith("isclustered") && value.equalsIgnoreCase("true")) {
      p.ready()
          .add(
              new SchedFact.Builder(LANG, path, line, SchedFact.K_CONFIG)
                  .name("quartz-cluster")
                  .put(SchedFact.LOCK, "clustered")
                  .put(SchedFact.EVIDENCE, key + "=" + value)
                  .build());
    }
  }
}
