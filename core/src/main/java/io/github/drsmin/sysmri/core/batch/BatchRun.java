package io.github.drsmin.sysmri.core.batch;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** 배치·스케줄 판정 한 번(D-121): 사실 → 작업 → 대상 풀기 → 테이블 → 시각 → 소견. {@link Batch#of} 가 부른다. */
final class BatchRun {

  /** 실행 시각을 갖는 사실(작업 하나가 된다). */
  private static final Set<String> TRIGGERS =
      Set.of(
          SchedFact.K_SCHEDULED,
          SchedFact.K_TASK_XML,
          SchedFact.K_QUARTZ,
          SchedFact.K_CRONTAB,
          SchedFact.K_K8S,
          SchedFact.K_CONTROLM,
          SchedFact.K_CELERY,
          SchedFact.K_APSCHEDULER,
          SchedFact.K_SCHEDULE_PY,
          SchedFact.K_NODE_CRON,
          SchedFact.K_NEST);

  private static final Set<String> RUN_METHODS =
      Set.of(
          "execute",
          "executeInternal",
          "main",
          "run",
          "call",
          "read",
          "write",
          "process",
          "handle");

  private static final Pattern UPSERT =
      Pattern.compile(
          "(?is)\\bMERGE\\b|ON\\s+DUPLICATE\\s+KEY|ON\\s+CONFLICT|INSERT\\s+IGNORE|NOT\\s+EXISTS|REPLACE\\s+INTO|\\bUPSERT\\b");
  private static final Pattern WHERE = Pattern.compile("(?i)\\bWHERE\\b");

  private final CodeGraph g;
  private final BatchConfig cfg;
  private final BatchHistory hist;
  private final GraphQuery q;
  private final QueryOptions opts = QueryOptions.DEFAULT;
  private final List<CodeNode> facts = new ArrayList<>();
  private final Map<String, List<CodeNode>> shells = new TreeMap<>();
  private final Map<String, List<CodeNode>> sbJobs = new TreeMap<>();
  private final Map<String, List<CodeNode>> steps = new TreeMap<>();
  private final Map<String, List<String>> fnByOwner = new TreeMap<>();
  private final Map<String, List<String>> byName = new TreeMap<>();
  private final Set<String> clustered = new TreeSet<>();

  BatchRun(CodeGraph g, BatchConfig cfg, BatchHistory hist) {
    this.g = g;
    this.cfg = cfg;
    this.hist = hist;
    this.q = new GraphQuery(g);
  }

  Batch run() {
    index();
    List<BatchWork> jobs = jobs();
    if (jobs.isEmpty()) {
      return new Batch(
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          facts.size(),
          0,
          unmatched(jobs),
          cfg.onlineText());
    }
    jobs.forEach(this::tables);
    Map<String, Online> online = online();
    jobs.forEach(this::timing);
    Map<String, Set<String>> explicit = explicit(jobs);
    BatchRules rules = new BatchRules(cfg, clustered);
    List<BatchFinding> out = rules.out;
    List<Batch.Link> links = new ArrayList<>();
    for (BatchWork a : jobs) {
      for (BatchWork b : jobs) {
        if (a != b) {
          rules.pair(a, b, explicit, links);
        }
      }
    }
    for (int i = 0; i < jobs.size(); i++) {
      for (int j = i + 1; j < jobs.size(); j++) {
        rules.overlap(jobs.get(i), jobs.get(j), explicit);
      }
    }
    for (BatchWork w : jobs) {
      rules.onlineLock(w, online);
      rules.clusterLock(w);
      rules.overrun(w);
      rules.restart(w);
      rules.commit(w);
      rules.cronCheck(w);
      rules.longRun(w);
    }
    out.sort(
        Comparator.comparingInt((BatchFinding f) -> Batch.rank(f.level()))
            .thenComparing(BatchFinding::certainty)
            .thenComparing(BatchFinding::rule)
            .thenComparing(BatchFinding::job)
            .thenComparing(BatchFinding::other));
    links.sort(Comparator.comparing(Batch.Link::from).thenComparing(Batch.Link::to));
    List<BatchJob> done =
        jobs.stream()
            .map(this::done)
            .sorted(Comparator.comparingInt(BatchJob::first).thenComparing(BatchJob::name))
            .toList();
    int runs = jobs.stream().mapToInt(w -> w.runs.size()).sum();
    return new Batch(
        done,
        out,
        links,
        uses(jobs, online),
        facts.size(),
        runs,
        unmatched(jobs),
        cfg.onlineText());
  }

  // ── 색인 ──

  private void index() {
    for (CodeNode n : new TreeMap<>(g.nodes()).values()) {
      if (n.kind() == NodeKind.CONTAINER && n.id().startsWith(SchedFact.PREFIX)) {
        indexFact(n);
      } else if (n.kind() == NodeKind.FUNCTION) {
        indexFunction(n);
      } else if (n.kind() == NodeKind.ENTRYPOINT) {
        byName.computeIfAbsent(key(n.name()), k -> new ArrayList<>()).add(n.id());
      }
    }
  }

  private void indexFact(CodeNode n) {
    facts.add(n);
    String kind = n.attributes().getOrDefault(SchedFact.KIND, "");
    Map<String, List<CodeNode>> by =
        switch (kind) {
          case SchedFact.K_SHELL -> shells;
          case SchedFact.K_JOB -> sbJobs;
          case SchedFact.K_STEP -> steps;
          default -> null;
        };
    if (by != null) {
      keys(n).forEach(k -> by.computeIfAbsent(k, x -> new ArrayList<>()).add(n));
    } else if (SchedFact.K_CONFIG.equals(kind)
        && "clustered".equals(n.attributes().get(SchedFact.LOCK))) {
      clustered.add(n.language());
    }
  }

  private void indexFunction(CodeNode n) {
    String id = n.id();
    int paren = id.indexOf('(');
    String base = paren < 0 ? id : id.substring(0, paren);
    fnByOwner.computeIfAbsent(base, k -> new ArrayList<>()).add(id);
    byName.computeIfAbsent(key(n.name()), k -> new ArrayList<>()).add(id);
    int dot = n.name().lastIndexOf('.');
    if (dot >= 0) {
      byName.computeIfAbsent(key(n.name().substring(dot + 1)), k -> new ArrayList<>()).add(id);
    }
  }

  /** 이름·다른 이름 → 맞춤 열쇠(셸은 확장자 없는 것도). */
  private static Set<String> keys(CodeNode n) {
    Set<String> out = new LinkedHashSet<>();
    String name = n.attributes().getOrDefault(SchedFact.NAME, "");
    out.add(key(name));
    int dot = name.lastIndexOf('.');
    if (dot > 0 && SchedFact.K_SHELL.equals(n.attributes().get(SchedFact.KIND))) {
      out.add(key(name.substring(0, dot)));
    }
    String al = n.attributes().get(SchedFact.ALIASES);
    if (al != null) {
      Arrays.stream(al.split(",")).map(BatchRun::key).forEach(out::add);
    }
    out.remove("");
    return out;
  }

  private static String key(String s) {
    return BatchHistory.key(s);
  }

  private static List<String> list(String csv) {
    if (csv == null || csv.isBlank()) {
      return List.of();
    }
    return Arrays.stream(csv.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
  }

  // ── 작업 ──

  private List<BatchWork> jobs() {
    List<BatchWork> jobs = new ArrayList<>();
    Set<String> covered = new HashSet<>();
    Set<CodeNode> launchedJobs = new HashSet<>();
    for (CodeNode f : facts) {
      String kind = f.attributes().getOrDefault(SchedFact.KIND, "");
      if (TRIGGERS.contains(kind)) {
        BatchWork w = trigger(f, kind);
        w.seeds.stream().filter(s -> s.startsWith("batch:")).forEach(covered::add);
        launchedJobs.addAll(w.sbJobFacts);
        jobs.add(w);
      }
    }
    // 시각을 못 찾은 Spring Batch 잡(외부 스케줄러·JobLauncher 명령으로 돈다)
    Set<CodeNode> seenJobs = new HashSet<>();
    for (List<CodeNode> js : sbJobs.values()) {
      for (CodeNode j : js) {
        if (launchedJobs.contains(j) || !seenJobs.add(j)) {
          continue;
        }
        BatchWork w = new BatchWork(j.name(), SchedFact.K_JOB, j.language(), j.location(), j);
        w.aliases.addAll(list(j.attributes().get(SchedFact.ALIASES)));
        sbJob(j, w, new HashSet<>());
        w.seeds.stream().filter(s -> s.startsWith("batch:")).forEach(covered::add);
        jobs.add(w);
      }
    }
    // 스케줄을 못 찾은 배치 진입점(D-093 Quartz 잡·태스클릿·Celery 작업 등)
    for (CodeNode n : new TreeMap<>(g.nodes()).values()) {
      if (n.kind() == NodeKind.ENTRYPOINT
          && "batch".equals(n.attributes().get("entry.type"))
          && !covered.contains(n.id())) {
        jobs.add(entry(n));
      }
    }
    return jobs;
  }

  private BatchWork trigger(CodeNode f, String kind) {
    BatchWork w = new BatchWork(f.name(), kind, f.language(), f.location(), f);
    String expr = f.attributes().get(SchedFact.CRON);
    String every = f.attributes().get(SchedFact.EVERY);
    if (expr != null) {
      w.cron = Cron.parse(expr, "true".equals(f.attributes().get(SchedFact.QUARTZ)));
    } else if (every != null) {
      try {
        long sec = (long) Double.parseDouble(every);
        w.cron = Cron.every(sec, every + "초");
      } catch (NumberFormatException e) {
        w.cron = Cron.error(every, "간격을 풀지 못했다");
      }
    }
    w.lock = f.attributes().getOrDefault(SchedFact.LOCK, "");
    w.after.addAll(list(f.attributes().get(SchedFact.AFTER)));
    w.aliases.addAll(list(f.attributes().get(SchedFact.ALIASES)));
    for (String t : list(f.attributes().get(SchedFact.TARGETS))) {
      resolve(t, w, new HashSet<>());
    }
    inline(w, f);
    return w;
  }

  private static BatchWork entry(CodeNode n) {
    BatchWork w = new BatchWork(n.name(), "entry", n.language(), n.location(), null);
    w.seeds.add(n.id());
    w.targets.add(n.id());
    String raw = n.id().substring("batch:".length());
    w.aliases.add(raw);
    w.aliases.add(raw.substring(raw.lastIndexOf('.') + 1));
    return w;
  }

  /** 실행 대상 하나를 푼다. */
  private void resolve(String t, BatchWork w, Set<String> seen) {
    if (!seen.add(t) || seen.size() > 200) {
      return;
    }
    if (t.startsWith("sh:")) {
      shell(t.substring(3), w, seen);
    } else if (t.startsWith("job:")) {
      named(t.substring(4), "잡 ", sbJobs, w, j -> sbJob(j, w, seen));
    } else if (t.startsWith("step:")) {
      named(t.substring(5), "스텝 ", steps, w, st -> step(st, w, seen));
    } else if (!graph(t, w)) {
      w.unresolved.add(t);
    }
  }

  private void shell(String name, BatchWork w, Set<String> seen) {
    List<CodeNode> sh = shells.getOrDefault(key(name), List.of());
    if (sh.isEmpty()) {
      w.unresolved.add(name);
      return;
    }
    w.targets.add(name);
    w.aliases.add(name.replaceFirst("\\.[a-z]+$", ""));
    for (CodeNode s : sh) {
      list(s.attributes().get(SchedFact.TARGETS)).forEach(x -> resolve(x, w, seen));
    }
  }

  /** 잡·스텝 이름: 사실이 있으면 그것을, 없으면 그래프에서 찾는다. */
  private void named(
      String name,
      String label,
      Map<String, List<CodeNode>> by,
      BatchWork w,
      java.util.function.Consumer<CodeNode> each) {
    List<CodeNode> found = by.getOrDefault(key(name), List.of());
    if (found.stream().map(BatchRun::file).distinct().count() > 3) {
      w.unresolved.add(label + name + "(같은 이름 " + found.size() + "곳)");
      return;
    }
    if (found.isEmpty()) {
      if (!graph(name, w)) {
        w.unresolved.add(label + name);
      }
      return;
    }
    found.forEach(each);
  }

  private void sbJob(CodeNode j, BatchWork w, Set<String> seen) {
    if (w.sbJobFacts.contains(j)) {
      return;
    }
    w.sbJobFacts.add(j);
    w.targets.add("잡 " + j.name());
    w.aliases.add(j.name());
    w.aliases.addAll(list(j.attributes().get(SchedFact.ALIASES)));
    for (String ref : list(j.attributes().get(SchedFact.STEPS))) {
      List<CodeNode> ss = near(j, steps.getOrDefault(key(ref), List.of()));
      if (ss.isEmpty()) {
        // 스텝 대신 다른 잡·흐름을 잇는 경우
        if (!sbJobs.getOrDefault(key(ref), List.of()).isEmpty()) {
          resolve("job:" + ref, w, seen);
        } else {
          w.unresolved.add("스텝 " + ref);
        }
        continue;
      }
      ss.forEach(s -> step(s, w, seen));
    }
    list(j.attributes().get(SchedFact.TARGETS)).forEach(x -> resolve(x, w, seen));
    inline(w, j);
  }

  /** 같은 이름 스텝이 여러 파일에 있으면(step1 같은 흔한 이름) 잡과 같은 파일 것만. 같은 파일에 없으면 한 곳에만 있을 때만 쓴다. */
  static List<CodeNode> near(CodeNode job, List<CodeNode> found) {
    if (found.size() <= 1) {
      return found;
    }
    String file = file(job);
    List<CodeNode> same = found.stream().filter(s -> file(s).equals(file)).toList();
    if (!same.isEmpty()) {
      return same;
    }
    return found.stream().map(BatchRun::file).distinct().count() == 1 ? found : List.of();
  }

  private static String file(CodeNode n) {
    String loc = n.location();
    int colon = loc.lastIndexOf(':');
    return colon < 0 ? loc : loc.substring(0, colon);
  }

  private void step(CodeNode s, BatchWork w, Set<String> seen) {
    if (w.stepFacts.contains(s)) {
      return;
    }
    w.stepFacts.add(s);
    list(s.attributes().get(SchedFact.TARGETS)).forEach(x -> resolve(x, w, seen));
    inline(w, s);
  }

  /** 사실에 직접 적힌 SQL 테이블·매퍼 문장. */
  private void inline(BatchWork w, CodeNode f) {
    list(f.attributes().get(SchedFact.READS)).forEach(t -> w.reads.add(up(t)));
    List<String> ops = list(f.attributes().get(SchedFact.WRITE_OPS));
    for (String t : list(f.attributes().get(SchedFact.WRITES))) {
      w.writes.add(up(t));
      w.ops
          .computeIfAbsent(up(t), x -> new TreeSet<>())
          .addAll(ops.isEmpty() ? List.of("WRITE") : ops);
      if (ops.contains("UPSERT")) {
        w.upsert.add(up(t));
      }
    }
    for (String qid : list(f.attributes().get(SchedFact.QUERIES))) {
      for (CodeNode n : g.nodes().values()) {
        if (n.kind() == NodeKind.QUERY
            && (n.id().endsWith(":" + qid) || n.id().endsWith("." + qid) || n.id().equals(qid))) {
          w.seeds.add(n.id());
        }
      }
    }
  }

  private static String up(String t) {
    return t.toUpperCase(Locale.ROOT);
  }

  /** 그래프 노드로 푼다: id·배치 진입점·메서드·타입(실행 메서드)·이름. */
  private boolean graph(String t, BatchWork w) {
    CodeNode n = g.nodes().get(t);
    if (n != null) {
      return node(n, t, w);
    }
    String bare = t.contains(":") && !t.contains("#") ? t.substring(t.indexOf(':') + 1) : t;
    if (g.nodes().containsKey("batch:" + bare)) {
      seed(w, "batch:" + bare);
      return true;
    }
    List<String> hits = fnByOwner.getOrDefault(t, List.of());
    if (hits.isEmpty()) {
      hits = dotted(bare);
    }
    if (hits.isEmpty()) {
      List<String> named = byName.getOrDefault(key(bare), List.of());
      hits = named.size() <= 3 ? named : List.of();
    }
    hits.forEach(m -> seed(w, m));
    return !hits.isEmpty();
  }

  /** 노드 id 로 바로: 타입이면 배치 진입점이나 실행 메서드. */
  private boolean node(CodeNode n, String t, BatchWork w) {
    if (n.kind() != NodeKind.TYPE) {
      seed(w, t);
      return true;
    }
    String fq = t.substring(t.indexOf(':') + 1);
    List<String> ms = g.nodes().containsKey("batch:" + fq) ? List.of("batch:" + fq) : methodsOf(t);
    ms.forEach(m -> seed(w, m));
    return !ms.isEmpty();
  }

  /** 점 이름 pkg.mod.fn → <언어>:pkg.mod#fn. */
  private List<String> dotted(String bare) {
    int dot = bare.lastIndexOf('.');
    if (dot <= 0) {
      return List.of();
    }
    String mod = bare.substring(0, dot) + "#" + bare.substring(dot + 1);
    return fnByOwner.keySet().stream()
        .filter(k -> k.endsWith(":" + mod) || k.endsWith("." + mod) || k.endsWith("/" + mod))
        .flatMap(k -> fnByOwner.get(k).stream())
        .toList();
  }

  private List<String> methodsOf(String typeId) {
    List<String> all = new ArrayList<>();
    List<String> run = new ArrayList<>();
    fnByOwner.forEach(
        (k, v) -> {
          if (k.startsWith(typeId + "#")) {
            all.addAll(v);
            if (RUN_METHODS.contains(k.substring(typeId.length() + 1))) {
              run.addAll(v);
            }
          }
        });
    return run.isEmpty() ? all : run;
  }

  private void seed(BatchWork w, String id) {
    w.seeds.add(id);
    CodeNode n = g.nodes().get(id);
    w.targets.add(n == null ? id : n.name());
    if (n != null) {
      w.aliases.add(n.name());
      int dot = n.name().lastIndexOf('.');
      if (dot > 0) {
        w.aliases.add(n.name().substring(0, dot));
        w.aliases.add(n.name().substring(dot + 1));
      }
    }
  }

  // ── 테이블 ──

  private void tables(BatchWork w) {
    if (w.seeds.isEmpty()) {
      return;
    }
    CrudMatrix.Row row = CrudMatrix.from(q, w.name, w.name, w.seeds, opts);
    row.cells()
        .forEach(
            (tid, cell) -> {
              String t = table(tid);
              String crud = cell.crud();
              if (crud.contains("R")) {
                w.reads.add(t);
              }
              if (crud.contains("C") || crud.contains("U") || crud.contains("D")) {
                w.writes.add(t);
                cell.queries().forEach(qid -> writeOp(w, t, g.nodes().get(qid)));
              }
            });
  }

  /** 쓰는 SQL 하나의 종류·UPSERT·WHERE 없는 UPDATE/DELETE. */
  private static void writeOp(BatchWork w, String t, CodeNode qn) {
    if (qn == null) {
      return;
    }
    String type = qn.attributes().getOrDefault("sql.type", "").toUpperCase(Locale.ROOT);
    String sql = qn.attributes().getOrDefault("text.sql", "");
    boolean select =
        type.isEmpty()
            ? sql.trim().toUpperCase(Locale.ROOT).startsWith("SELECT")
            : type.equals("SELECT");
    if (select) {
      return;
    }
    w.ops.computeIfAbsent(t, x -> new TreeSet<>()).add(type.isEmpty() ? "WRITE" : type);
    if (UPSERT.matcher(sql).find()) {
      w.upsert.add(t);
    }
    if ((type.equals("UPDATE") || type.equals("DELETE"))
        && !sql.isEmpty()
        && !WHERE.matcher(sql).find()) {
      w.noWhere.add(t);
    }
  }

  private static String table(String id) {
    return (id.startsWith("table:") ? id.substring("table:".length()) : id)
        .toUpperCase(Locale.ROOT);
  }

  /** 온라인(화면·API·거래)이 테이블을 쓰고 읽나. */
  record Online(Set<String> writers, Set<String> readers) {}

  private Map<String, Online> online() {
    Map<String, Online> m = new TreeMap<>();
    CrudMatrix crud = CrudMatrix.of(q, opts);
    List<CrudMatrix.Row> rows = new ArrayList<>();
    for (CrudMatrix.Row r : crud.screens()) {
      CodeNode n = g.nodes().get(r.id());
      String type = n == null ? "" : n.attributes().getOrDefault("entry.type", "");
      if (!type.equals("batch") && !type.equals("agent")) {
        rows.add(r);
      }
    }
    rows.addAll(crud.transactions());
    for (CrudMatrix.Row r : rows) {
      r.cells()
          .forEach(
              (tid, cell) -> {
                Online o =
                    m.computeIfAbsent(
                        table(tid), x -> new Online(new TreeSet<>(), new TreeSet<>()));
                String c = cell.crud();
                if (c.contains("C") || c.contains("U") || c.contains("D")) {
                  o.writers.add(r.name());
                } else if (c.contains("R")) {
                  o.readers.add(r.name());
                }
              });
    }
    return m;
  }

  // ── 시각·실측 ──

  private void timing(BatchWork w) {
    Set<String> names = new LinkedHashSet<>(w.aliases);
    w.runs = hist.find(names);
    w.stats = BatchHistory.stats(w.runs);
    if (!w.timed()) {
      return;
    }
    int gap = w.cron.gapMinutes();
    int dur =
        w.stats != null
            ? (int) Math.ceil(Math.max(1, w.stats.p95()))
            : Math.min(cfg.windowMinutes(), gap);
    w.dur = Math.max(1, dur);
    BitSet m = w.cron.minutes();
    for (int s = m.nextSetBit(0); s >= 0; s = m.nextSetBit(s + 1)) {
      for (int i = 0; i < Math.min(w.dur, Cron.DAY); i++) {
        w.active.set((s + i) % Cron.DAY);
      }
    }
  }

  private List<String> unmatched(List<BatchWork> jobs) {
    if (hist.empty()) {
      return List.of();
    }
    Set<String> used = new HashSet<>();
    for (BatchWork w : jobs) {
      w.runs.forEach(r -> used.add(BatchHistory.key(r.name())));
    }
    List<String> out = new ArrayList<>();
    hist.jobs()
        .forEach(
            (k, runs) -> {
              if (!used.contains(k)) {
                out.add(runs.get(0).name());
              }
            });
    return out;
  }

  // ── 명시한 선후 ──

  /** 작업 이름 → 명시로 이어진(앞뒤 모두, 거쳐 가는 것 포함) 작업 이름들. */
  private Map<String, Set<String>> explicit(List<BatchWork> jobs) {
    Map<String, BatchWork> byKey = new LinkedHashMap<>();
    for (BatchWork w : jobs) {
      w.aliases.forEach(a -> byKey.putIfAbsent(key(a), w));
    }
    Map<String, Set<String>> adj = new TreeMap<>();
    for (BatchWork w : jobs) {
      for (String a : w.after) {
        BatchWork p = byKey.get(key(a));
        if (p != null && p != w) {
          adj.computeIfAbsent(w.name, x -> new TreeSet<>()).add(p.name);
          adj.computeIfAbsent(p.name, x -> new TreeSet<>()).add(w.name);
        }
      }
    }
    // 같은 연결 묶음이면 명시로 묶인 것으로 본다(스케줄러 흐름 하나)
    Map<String, Set<String>> comp = new TreeMap<>();
    for (String start : adj.keySet()) {
      if (comp.containsKey(start)) {
        continue;
      }
      Set<String> c = new TreeSet<>();
      List<String> stack = new ArrayList<>(List.of(start));
      while (!stack.isEmpty()) {
        String x = stack.remove(stack.size() - 1);
        if (c.add(x)) {
          stack.addAll(adj.getOrDefault(x, Set.of()));
        }
      }
      c.forEach(x -> comp.put(x, c));
    }
    return comp;
  }

  // ── 소견·결과 ──

  private BatchJob done(BatchWork w) {
    return new BatchJob(
        w.name,
        w.kind,
        w.language,
        w.location,
        w.cron,
        new ArrayList<>(w.reads),
        new ArrayList<>(w.writes),
        new ArrayList<>(w.after),
        new ArrayList<>(w.targets),
        new ArrayList<>(w.unresolved),
        w.lock,
        w.stats);
  }

  private List<Batch.TableUse> uses(List<BatchWork> jobs, Map<String, Online> online) {
    Map<String, Set<String>> wr = new TreeMap<>();
    Map<String, Set<String>> rd = new TreeMap<>();
    for (BatchWork w : jobs) {
      w.writes.forEach(t -> wr.computeIfAbsent(t, x -> new TreeSet<>()).add(w.name));
      w.reads.forEach(t -> rd.computeIfAbsent(t, x -> new TreeSet<>()).add(w.name));
    }
    Set<String> all = new TreeSet<>(wr.keySet());
    all.addAll(rd.keySet());
    List<Batch.TableUse> out = new ArrayList<>();
    for (String t : all) {
      Online o = online.getOrDefault(t, new Online(Set.of(), Set.of()));
      List<String> sample = new ArrayList<>(o.writers);
      sample.addAll(o.readers);
      out.add(
          new Batch.TableUse(
              t,
              new ArrayList<>(wr.getOrDefault(t, Set.of())),
              new ArrayList<>(rd.getOrDefault(t, Set.of())),
              o.writers.size(),
              o.readers.size(),
              sample.stream().limit(3).toList()));
    }
    return out;
  }
}
