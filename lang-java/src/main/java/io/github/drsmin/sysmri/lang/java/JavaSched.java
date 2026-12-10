package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.batch.SchedFact;
import io.github.drsmin.sysmri.core.batch.SchedFiles;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Java 플러그인의 스케줄 사실(D-121): {@code @Scheduled}(ShedLock·@Async·JobLauncher 호출), Quartz(Java
 * 설정·Spring XML 트리거 빈·{@code quartz_jobs.xml}·클러스터 설정·{@code @DisallowConcurrentExecution}), Spring
 * Batch(Java DSL·XML 잡·스텝·청크· 리더/라이터 SQL), Spring {@code <task:scheduled>}, 설정 값 자리 표시자. 언어와 상관없는
 * crontab·셸·Control-M·K8s CronJob 도 이 플러그인이 {@link SchedFiles} 로 싣는다. 파일마다 {@link #scan} 하고, 빈
 * 이름·자리 표시자·스텝 참조는 {@link #link} 에서 한꺼번에 푼다.
 */
final class JavaSched {

  static final String LANG = JavaLinker.LANGUAGE;
  static final String RAW_EVERY_MS = "tmp.everyMs";
  static final String RAW_REFS = "tmp.refs";

  private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");
  private static final Pattern IMPORT =
      Pattern.compile("(?m)^\\s*import\\s+([\\w.]+)\\.(\\w+)\\s*;");
  private static final Pattern CLASS = Pattern.compile("\\b(?:class|enum|record)\\s+(\\w+)");
  private static final Pattern SCHEDULED = Pattern.compile("@Scheduled\\s*\\(([^)]*)\\)");
  private static final Pattern ARG =
      Pattern.compile("(\\w+)\\s*=\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|[\\w.]+(?:\\s*\\*\\s*[\\w.]+)*)");
  private static final Pattern METHOD_NAME = Pattern.compile("(?<![@\\w.])(\\w+)\\s*\\(");
  private static final Set<String> NOT_METHOD =
      Set.of("if", "for", "while", "switch", "catch", "synchronized", "return", "new", "throw");
  private static final Pattern LAUNCH =
      Pattern.compile(
          "\\b\\w*(?:[Ll]auncher|[Oo]perator)\\s*\\.\\s*(?:run|start)\\s*\\(\\s*(\"[^\"]+\"|\\w+)");
  private static final Pattern Q_JOB =
      Pattern.compile("(?:newJob|setJobClass|ofType)\\s*\\(\\s*(\\w+)\\.class\\s*\\)");
  private static final Pattern Q_IDENTITY =
      Pattern.compile("^[^;]{0,200}?\\.withIdentity\\s*\\(\\s*\"([^\"]+)\"");
  private static final Pattern Q_CRON =
      Pattern.compile(
          "(?:cronSchedule|setCronExpression|CronExpression)\\s*\\(\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|[\\w.]+)\\s*\\)");
  private static final Pattern Q_SIMPLE =
      Pattern.compile(
          "withIntervalIn(Milliseconds|Seconds|Minutes|Hours)\\s*\\(\\s*(\\d+)\\s*\\)|setRepeatInterval\\s*\\(\\s*([\\d\\sL*]+)\\)");
  private static final Pattern DISALLOW =
      Pattern.compile("@DisallowConcurrentExecution[\\s\\S]{0,400}?\\bclass\\s+(\\w+)");
  private static final Pattern METHOD =
      Pattern.compile(
          "(?m)^[ \\t]*(?:@\\w+(?:\\([^)]*\\))?\\s*)*(?:(?:public|protected|private|static|final)\\s+)*"
              + "([\\w.]+(?:<[^>{};]*>)?)\\s+(\\w+)\\s*\\([^)]*\\)\\s*(?:throws\\s+[\\w.,\\s]+)?\\{");
  private static final Pattern SB_JOB =
      Pattern.compile(
          "(?:\\w*[Jj]ob[Bb]uilder[Ff]actory\\s*\\.\\s*get|new\\s+JobBuilder)\\s*\\(\\s*\"([^\"]+)\"");
  private static final Pattern SB_STEP =
      Pattern.compile(
          "(?:\\w*[Ss]tep[Bb]uilder[Ff]actory\\s*\\.\\s*get|new\\s+StepBuilder)\\s*\\(\\s*\"([^\"]+)\"");
  private static final Pattern SB_FLOW =
      Pattern.compile("\\.(?:start|next|from|to|flow)\\s*\\(\\s*(\\w+)\\s*[(),]");
  private static final Pattern SB_CHUNK =
      Pattern.compile("\\.\\s*(?:<[^>]*>\\s*)?chunk\\s*\\(\\s*([\\w.]+)");
  private static final Pattern SB_TASKLET = Pattern.compile("\\.tasklet\\s*\\(\\s*(\\(|\\w+)");
  private static final Pattern SB_PART =
      Pattern.compile("\\.(reader|processor|writer)\\s*\\(\\s*(\\w+)");
  private static final Pattern SB_SQL =
      Pattern.compile(
          "(?:\\.sql|setSql|\\.selectClause|\\.fromClause)\\s*\\(\\s*((?:\"(?:[^\"\\\\]|\\\\.)*\"|\\s*\\+\\s*|\"\"\"[\\s\\S]*?\"\"\")+)\\)");
  private static final Pattern SB_QUERY =
      Pattern.compile("(?:queryId|setQueryId|statementId|setStatementId)\\s*\\(\\s*\"([^\"]+)\"");
  private static final Pattern LITERAL =
      Pattern.compile("\"\"\"([\\s\\S]*?)\"\"\"|\"((?:[^\"\\\\]|\\\\.)*)\"");
  private static final Set<String> BUILTIN_PREFIX =
      Set.of(
          "Jdbc",
          "MyBatis",
          "Jpa",
          "FlatFile",
          "StaxEvent",
          "Repository",
          "Composite",
          "Hibernate",
          "Json",
          "Mongo",
          "Kafka",
          "Amqp",
          "Jms",
          "Classifier");
  private static final Set<String> BUILTIN =
      Set.of(
          "ItemReader",
          "ItemWriter",
          "ItemProcessor",
          "ItemStreamReader",
          "ItemStreamWriter",
          "Tasklet",
          "Step",
          "Job",
          "Flow",
          "Object",
          "String");

  private JavaSched() {}

  /**
   * 파일 하나의 몫.
   *
   * @param facts 사실(link 에서 풀고 짓는다)
   * @param ready 바로 실을 노드(crontab·셸·Control-M·K8s)
   * @param props 설정 키 → 값(자리 표시자)
   * @param beans 빈 id → 클래스(XML 빈·Java 클래스 이름 첫 글자 소문자)
   * @param details XML 잡 상세 빈 id → 대상·잠금
   * @param beanSql 빈(메서드) 이름 → 리더·라이터 SQL 정보
   * @param disallow {@code @DisallowConcurrentExecution} 클래스
   */
  record Part(
      List<SchedFact.Builder> facts,
      List<CodeNode> ready,
      Map<String, String> props,
      Map<String, String> beans,
      Map<String, String[]> details,
      Map<String, BeanSql> beanSql,
      Set<String> disallow) {

    static Part empty() {
      return new Part(
          new ArrayList<>(),
          new ArrayList<>(),
          new LinkedHashMap<>(),
          new LinkedHashMap<>(),
          new LinkedHashMap<>(),
          new LinkedHashMap<>(),
          new LinkedHashSet<>());
    }

    boolean isEmpty() {
      return facts.isEmpty()
          && ready.isEmpty()
          && props.isEmpty()
          && beans.isEmpty()
          && details.isEmpty()
          && beanSql.isEmpty()
          && disallow.isEmpty();
    }
  }

  /** 리더·라이터 빈의 SQL·매퍼 문장·대상 타입. */
  record BeanSql(
      Set<String> reads,
      Set<String> writes,
      Set<String> ops,
      Set<String> queries,
      String type,
      String method) {}

  static Part scan(SourceFile file, JavaSourceKind kind) {
    Part p = Part.empty();
    String path = file.path();
    if (io.github.drsmin.sysmri.core.quality.QualityScan.testPath(path)) {
      return p; // 시험 코드 안 예시 잡·스케줄은 운영 시각표가 아니다(D-134)
    }
    String text = file.content().replace("\r\n", "\n").replace('\r', '\n');
    String lower = path.toLowerCase(Locale.ROOT);
    try {
      if (SchedFiles.crontab(path)) {
        p.ready().addAll(SchedFiles.crontab(LANG, path, text));
      } else if (SchedFiles.shell(path)) {
        CodeNode n = SchedFiles.shellScript(LANG, path, text);
        if (n != null) {
          p.ready().add(n);
        }
      } else if (kind == JavaSourceKind.JAVA) {
        java(path, stripComments(text), p);
      } else if (kind == JavaSourceKind.XML) {
        if (SchedFiles.controlM(text)) {
          p.ready().addAll(SchedFiles.controlM(LANG, path, text));
        } else {
          JavaSchedXml.xml(
              path,
              Pattern.compile("(?s)<!--.*?-->")
                  .matcher(text)
                  .replaceAll(m -> Matcher.quoteReplacement(m.group().replaceAll("[^\\n]", " "))),
              p);
        }
      } else if (lower.endsWith(".properties")) {
        JavaSchedXml.properties(path, text, p);
      } else if (lower.endsWith(".yml") || lower.endsWith(".yaml")) {
        p.ready().addAll(SchedFiles.k8s(LANG, path, text));
        JavaSchedXml.yaml(path, text, p);
      }
    } catch (RuntimeException e) {
      return Part.empty(); // 스케줄 사실은 덤 — 한 파일이 이상해도 분석은 이어 간다
    }
    return p;
  }

  // ── Java ──

  private static void java(String path, String t, Part p) {
    if (!t.contains("@Scheduled")
        && !t.contains("Quartz")
        && !t.contains("quartz")
        && !t.contains("Job")
        && !t.contains("Step")
        && !t.contains("@Component")
        && !t.contains("@Service")) {
      return;
    }
    Matcher pk = PACKAGE.matcher(t);
    String pkg = pk.find() ? pk.group(1) : "";
    Map<String, String> imports = new TreeMap<>();
    Matcher im = IMPORT.matcher(t);
    while (im.find()) {
      imports.put(im.group(2), im.group(1) + "." + im.group(2));
    }
    Matcher cm = CLASS.matcher(t);
    if (cm.find()) {
      String main = cm.group(1);
      p.beans()
          .put(Character.toLowerCase(main.charAt(0)) + main.substring(1), fq(pkg, imports, main));
    }
    Matcher d = DISALLOW.matcher(t);
    while (d.find()) {
      p.disallow().add(fq(pkg, imports, d.group(1)));
    }
    scheduled(path, t, pkg, imports, p);
    quartz(path, t, pkg, imports, p);
    springBatch(path, t, pkg, imports, p);
  }

  private static String fq(String pkg, Map<String, String> imports, String simple) {
    String s = imports.get(simple);
    if (s != null) {
      return s;
    }
    return pkg.isEmpty() ? simple : pkg + "." + simple;
  }

  private static String classAt(String t, int pos) {
    Matcher m = CLASS.matcher(t);
    String last = null;
    while (m.find() && m.start() < pos) {
      last = m.group(1);
    }
    return last;
  }

  private static void scheduled(
      String path, String t, String pkg, Map<String, String> imports, Part p) {
    Matcher m = SCHEDULED.matcher(t);
    while (m.find()) {
      Map<String, String> args = new LinkedHashMap<>();
      Matcher a = ARG.matcher(m.group(1));
      while (a.find()) {
        args.put(a.group(1), a.group(2));
      }
      String cls = classAt(t, m.start());
      int methodAt = cls == null ? -1 : methodAfter(t, m.end());
      if (methodAt < 0) {
        continue;
      }
      Matcher mn = METHOD_NAME.matcher(t.substring(methodAt));
      String method = mn.lookingAt() ? mn.group(1) : "";
      SchedFact.Builder b =
          new SchedFact.Builder(LANG, path, lineOf(t, m.start()), SchedFact.K_SCHEDULED)
              .name(cls + "." + method)
              .add(SchedFact.TARGETS, LANG + ":" + fq(pkg, imports, cls) + "#" + method)
              .put(SchedFact.EVIDENCE, m.group().replaceAll("\\s+", " "));
      timing(b, t, args);
      String head = t.substring(Math.max(0, m.start() - 300), Math.max(m.start(), methodAt));
      String block =
          head.substring(Math.max(0, Math.max(head.lastIndexOf(';'), head.lastIndexOf('}')) + 1))
              + t.substring(m.end(), methodAt);
      if (block.contains("@SchedulerLock")) {
        b.put(SchedFact.LOCK, "shedlock");
      }
      if (block.contains("@Async")) {
        b.put(SchedFact.ASYNC, "true");
      }
      Matcher l = LAUNCH.matcher(body(t, methodAt));
      while (l.find()) {
        b.add(SchedFact.TARGETS, "job:" + unquote(l.group(1)));
      }
      p.facts().add(b);
    }
  }

  /** 어노테이션 뒤 첫 메서드 이름의 자리. 없으면 -1. */
  private static int methodAfter(String t, int after) {
    String rest = t.substring(after, Math.min(t.length(), after + 800));
    Matcher mn = METHOD_NAME.matcher(rest);
    while (mn.find()) {
      if (!NOT_METHOD.contains(mn.group(1)) && !inParens(rest, mn.start())) {
        return after + mn.start();
      }
    }
    return -1;
  }

  /** {@code @Scheduled} 인자: cron·fixedRate/Delay(× timeUnit)·zone. */
  private static void timing(SchedFact.Builder b, String t, Map<String, String> args) {
    String cron = args.get("cron");
    if (cron != null) {
      b.put(SchedFact.CRON, constant(t, cron));
    }
    long factor = unitMillis(args.getOrDefault("timeUnit", "MILLISECONDS"));
    for (String k : List.of("fixedRate", "fixedDelay", "fixedRateString", "fixedDelayString")) {
      String v = args.get(k);
      if (v != null) {
        b.put(SchedFact.MODE, k.replace("String", ""));
        b.put(RAW_EVERY_MS, constant(t, v) + (factor == 1 ? "" : "*" + factor));
        break;
      }
    }
    String zone = args.get("zone");
    if (zone != null) {
      b.put(SchedFact.ZONE, unquote(zone));
    }
  }

  private static long unitMillis(String unit) {
    if (unit.endsWith("MILLISECONDS")) {
      return 1;
    }
    if (unit.endsWith("SECONDS")) {
      return 1000;
    }
    return unit.endsWith("MINUTES") ? 60000 : unit.endsWith("HOURS") ? 3600000 : 1;
  }

  /** {@code rest} 의 pos 가 열린 괄호 안인가(어노테이션 인자 안 호출은 메서드가 아니다). */
  private static boolean inParens(String s, int pos) {
    int depth = 0;
    for (int i = 0; i < pos; i++) {
      char c = s.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')') {
        depth--;
      }
    }
    return depth > 0;
  }

  /** 문자열 상수 이름이면 같은 파일의 {@code NAME = "…"} 값으로. 따옴표는 뗀다. */
  private static String constant(String t, String v) {
    String s = v.trim();
    if (s.startsWith("\"")) {
      return unquote(s);
    }
    String name = s.substring(s.lastIndexOf('.') + 1);
    if (!name.matches("[A-Za-z_]\\w*")) {
      return s;
    }
    Matcher c =
        Pattern.compile(
                "\\b" + Pattern.quote(name) + "\\s*=\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|[\\d_]+L?)")
            .matcher(t);
    return c.find() ? unquote(c.group(1)).replace("_", "").replaceAll("L$", "") : s;
  }

  private static String unquote(String s) {
    String x = s.trim();
    return x.length() >= 2 && x.startsWith("\"") && x.endsWith("\"")
        ? x.substring(1, x.length() - 1)
        : x;
  }

  private static void quartz(
      String path, String t, String pkg, Map<String, String> imports, Part p) {
    if (!t.contains("org.quartz") && !t.contains("Quartz") && !t.contains("JobDetail")) {
      return;
    }
    List<String[]> jobs = new ArrayList<>(); // {fqcn, identity}
    Matcher j = Q_JOB.matcher(t);
    while (j.find()) {
      Matcher id = Q_IDENTITY.matcher(t.substring(j.end()));
      jobs.add(new String[] {fq(pkg, imports, j.group(1)), id.find() ? id.group(1) : ""});
    }
    List<SchedFact.Builder> triggers = new ArrayList<>();
    Matcher c = Q_CRON.matcher(t);
    while (c.find()) {
      triggers.add(
          new SchedFact.Builder(LANG, path, lineOf(t, c.start()), SchedFact.K_QUARTZ)
              .put(SchedFact.CRON, constant(t, c.group(1)))
              .put(SchedFact.QUARTZ, "true")
              .put(SchedFact.EVIDENCE, c.group()));
    }
    Matcher s = Q_SIMPLE.matcher(t);
    while (s.find()) {
      String ms = simpleMillis(s);
      triggers.add(
          new SchedFact.Builder(LANG, path, lineOf(t, s.start()), SchedFact.K_QUARTZ)
              .put(RAW_EVERY_MS, ms)
              .put(SchedFact.EVIDENCE, s.group()));
    }
    for (int i = 0; i < triggers.size(); i++) {
      String[] job =
          jobs.size() == 1 ? jobs.get(0) : jobs.size() == triggers.size() ? jobs.get(i) : null;
      p.facts().add(named(triggers.get(i), job));
    }
  }

  private static String simpleMillis(Matcher s) {
    if (s.group(1) == null) {
      return s.group(3).replaceAll("[\\sL]", "");
    }
    long unit =
        switch (s.group(1)) {
          case "Seconds" -> 1000L;
          case "Minutes" -> 60000L;
          case "Hours" -> 3600000L;
          default -> 1L;
        };
    return String.valueOf(Long.parseLong(s.group(2)) * unit);
  }

  /** 트리거에 잡 {fqcn, identity} 를 붙인다. 짝을 모르면 근거 해시로 이름. */
  private static SchedFact.Builder named(SchedFact.Builder b, String[] job) {
    if (job == null) {
      return b.name("trigger@" + b.get(SchedFact.EVIDENCE).hashCode());
    }
    b.add(SchedFact.TARGETS, LANG + ":" + job[0]);
    String simple = job[0].substring(job[0].lastIndexOf('.') + 1);
    return b.name(job[1].isEmpty() ? simple : job[1]).add(SchedFact.ALIASES, simple);
  }

  private static void springBatch(
      String path, String t, String pkg, Map<String, String> imports, Part p) {
    if (!t.contains("Job")
        && !t.contains("Step")
        && !t.contains("ItemReader")
        && !t.contains("ItemWriter")) {
      return;
    }
    Matcher m = METHOD.matcher(t);
    while (m.find()) {
      String ret = m.group(1);
      String name = m.group(2);
      if (NOT_METHOD.contains(name)) {
        continue;
      }
      String body = body(t, m.end() - 1);
      String owner = classAt(t, m.start());
      String methodId = owner == null ? "" : LANG + ":" + fq(pkg, imports, owner) + "#" + name;
      SchedFact.Builder at =
          new SchedFact.Builder(LANG, path, lineOf(t, m.start(2)), "tmp")
              .add(SchedFact.ALIASES, name);
      Matcher jm = SB_JOB.matcher(body);
      Matcher sm = SB_STEP.matcher(body);
      if (jm.find()) {
        p.facts().add(sbJob(at, jm, body));
      } else if (sm.find()) {
        SchedFact.Builder b = sbStep(at, sm, body, t);
        stepRefs(b, body, t, pkg, imports, methodId);
        p.facts().add(b);
      } else if (itemBean(ret, body)) {
        SchedFact.Builder tmp = new SchedFact.Builder(LANG, path, 0, "tmp");
        sql(body, tmp);
        String type = ret.replaceAll("<.*$", "");
        p.beanSql()
            .put(
                name,
                new BeanSql(
                    set(tmp.get(SchedFact.READS)),
                    set(tmp.get(SchedFact.WRITES)),
                    set(tmp.get(SchedFact.WRITE_OPS)),
                    set(tmp.get(SchedFact.QUERIES)),
                    builtin(type) ? "" : LANG + ":" + fq(pkg, imports, type),
                    methodId));
      }
    }
  }

  /** 스텝의 태스클릿·리더·프로세서·라이터 참조. */
  private static void stepRefs(
      SchedFact.Builder b,
      String body,
      String t,
      String pkg,
      Map<String, String> imports,
      String methodId) {
    Matcher tk = SB_TASKLET.matcher(body);
    if (tk.find()) {
      b.put(SchedFact.TASKLET, "true");
      if (tk.group(1).equals("(")) {
        b.add(SchedFact.TARGETS, methodId); // 람다 태스클릿: 이 빈 메서드가 부르는 것을 따라간다
      } else {
        b.add(RAW_REFS, ref(t, tk.group(1), pkg, imports));
      }
    }
    Matcher pr = SB_PART.matcher(body);
    while (pr.find()) {
      b.add(RAW_REFS, ref(t, pr.group(2), pkg, imports));
    }
  }

  private static boolean itemBean(String ret, String body) {
    return ret.contains("Reader")
        || ret.contains("Writer")
        || ret.contains("Processor")
        || ret.contains("Tasklet")
        || SB_SQL.matcher(body).find()
        || SB_QUERY.matcher(body).find();
  }

  /** {@code jobBuilder.get("x")}·{@code new JobBuilder("x")} 빈: 스텝 흐름·preventRestart. */
  private static SchedFact.Builder sbJob(SchedFact.Builder at, Matcher jm, String body) {
    SchedFact.Builder b =
        at.copy(SchedFact.K_JOB).name(jm.group(1)).put(SchedFact.EVIDENCE, jm.group());
    Matcher f = SB_FLOW.matcher(body);
    while (f.find()) {
      b.add(SchedFact.STEPS, f.group(1));
    }
    if (body.contains(".preventRestart()")) {
      b.put(SchedFact.RESTART, "false");
      b.put(SchedFact.EVIDENCE, jm.group() + " … .preventRestart()");
    }
    return b;
  }

  /** 스텝 빈: 청크 크기(상수 풀기)·재시도·SQL. */
  private static SchedFact.Builder sbStep(SchedFact.Builder at, Matcher sm, String body, String t) {
    SchedFact.Builder b =
        at.copy(SchedFact.K_STEP).name(sm.group(1)).put(SchedFact.EVIDENCE, sm.group());
    Matcher ch = SB_CHUNK.matcher(body);
    if (ch.find()) {
      String v = constant(t, ch.group(1));
      b.put(SchedFact.CHUNK, v);
      b.put(
          SchedFact.EVIDENCE,
          sm.group() + " … chunk(" + ch.group(1) + (v.equals(ch.group(1)) ? "" : "=" + v) + ")");
    }
    if (body.contains("faultTolerant") || body.contains(".skip(") || body.contains(".retry(")) {
      b.put(SchedFact.FAULT, "true");
    }
    sql(body, b);
    return b;
  }

  static Set<String> set(String csv) {
    Set<String> s = new LinkedHashSet<>();
    if (csv != null) {
      for (String x : csv.split(",")) {
        if (!x.isBlank()) {
          s.add(x.trim());
        }
      }
    }
    return s;
  }

  /** 스텝의 리더·라이터·태스클릿 참조 → "이름|선언 타입(fqcn 또는 빈)". */
  private static String ref(String t, String name, String pkg, Map<String, String> imports) {
    Matcher d =
        Pattern.compile("\\b([A-Z]\\w*)(?:<[^>;{}]*>)?\\s+" + Pattern.quote(name) + "\\s*[;,)=]")
            .matcher(t);
    String type = d.find() ? d.group(1) : "";
    return name
        + "|"
        + (type.isEmpty() || builtin(type) ? "" : LANG + ":" + fq(pkg, imports, type));
  }

  private static boolean builtin(String type) {
    String simple = type.substring(type.lastIndexOf('.') + 1);
    return BUILTIN.contains(simple) || BUILTIN_PREFIX.stream().anyMatch(simple::startsWith);
  }

  /** 빈 메서드 본문의 SQL·매퍼 문장 → 읽는·쓰는 테이블. */
  private static void sql(String body, SchedFact.Builder b) {
    Matcher s = SB_SQL.matcher(body);
    while (s.find()) {
      StringBuilder sql = new StringBuilder();
      Matcher lit = LITERAL.matcher(s.group(1));
      while (lit.find()) {
        sql.append(lit.group(1) != null ? lit.group(1) : lit.group(2)).append(' ');
      }
      tables(sql.toString(), b);
    }
    Matcher q = SB_QUERY.matcher(body);
    while (q.find()) {
      b.add(SchedFact.QUERIES, q.group(1));
    }
  }

  static void tables(String sql, SchedFact.Builder b) {
    if (sql.isBlank()) {
      return;
    }
    SqlTables.Analysis a = SqlTables.analyze(sql.trim());
    a.reads().forEach(x -> b.add(SchedFact.READS, x));
    a.writes().forEach(x -> b.add(SchedFact.WRITES, x));
    if (!a.writes().isEmpty()) {
      b.add(SchedFact.WRITE_OPS, a.type());
      if (sql.matches(
          "(?is).*(\\bMERGE\\b|ON\\s+DUPLICATE\\s+KEY|ON\\s+CONFLICT|NOT\\s+EXISTS).*")) {
        b.add(SchedFact.WRITE_OPS, "UPSERT");
      }
    }
  }

  /** {@code open} 의 {@code {} 부터 짝 맞는 {@code }} 까지(없으면 300자). */
  private static String body(String t, int from) {
    int open = t.indexOf('{', from);
    if (open < 0) {
      return "";
    }
    int depth = 0;
    for (int i = open; i < t.length(); i++) {
      char c = t.charAt(i);
      if (c == '"') {
        i = skipString(t, i);
        continue;
      }
      if (c == '{') {
        depth++;
      } else if (c == '}' && --depth == 0) {
        return t.substring(open, i + 1);
      }
    }
    return t.substring(open, Math.min(t.length(), open + 300));
  }

  private static int skipString(String t, int i) {
    if (t.startsWith("\"\"\"", i)) {
      int end = t.indexOf("\"\"\"", i + 3);
      return end < 0 ? t.length() : end + 2;
    }
    for (int j = i + 1; j < t.length(); j++) {
      char c = t.charAt(j);
      if (c == '\\') {
        j++;
      } else if (c == '"' || c == '\n') {
        return j;
      }
    }
    return t.length();
  }

  /** 주석을 같은 길이 빈칸으로(문자열·줄 위치는 그대로). */
  static String stripComments(String s) {
    char[] c = s.toCharArray();
    int i = 0;
    while (i < c.length) {
      char next = i + 1 < c.length ? c[i + 1] : 0;
      if (c[i] == '"') {
        i = skipString(s, i) + 1;
      } else if (c[i] == '\'') {
        i += next == '\\' ? 4 : 3;
      } else if (c[i] == '/' && next == '/') {
        i = blank(c, i, s.indexOf('\n', i), 0);
      } else if (c[i] == '/' && next == '*') {
        int end = s.indexOf("*/", i + 2);
        i = blank(c, i, end, 2);
      } else {
        i++;
      }
    }
    return new String(c);
  }

  /** c[from, to+extra) 를 빈칸으로(줄바꿈은 둔다). to 가 -1 이면 끝까지. 다음 자리를 돌려준다. */
  private static int blank(char[] c, int from, int to, int extra) {
    int end = to < 0 ? c.length : Math.min(c.length, to + extra);
    for (int i = from; i < end; i++) {
      if (c[i] != '\n') {
        c[i] = ' ';
      }
    }
    return to < 0 ? c.length : end;
  }

  static int lineOf(String t, int pos) {
    int n = 1;
    for (int i = 0; i < pos && i < t.length(); i++) {
      if (t.charAt(i) == '\n') {
        n++;
      }
    }
    return n;
  }

  /** 모든 파일의 몫을 모아 노드를 짓는다({@link JavaSchedLink}). */
  static List<CodeNode> link(List<Part> parts) {
    return JavaSchedLink.link(parts);
  }
}
