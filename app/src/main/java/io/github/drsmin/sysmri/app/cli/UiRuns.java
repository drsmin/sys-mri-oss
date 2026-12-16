package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.web.Launcher;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 실행 화면(D-139)의 작업: 고른 것을 {@link UiPlan} 으로 바꿔 한 번에 하나씩 돌린다. 분석이 끝나면 곧바로 그 스냅샷을 웹 시스템으로 올려(갈아 끼워)
 * 결과서·소견 파일을 만드는 동안에도 화면에서 볼 수 있다. 단계 실행은 {@link StepRunner}(기본은 같은 JRE 로 따로 띄운 {@code sysmri} 프로세스
 * — 메모리를 돌려받고, 멈추기가 확실하고, LLM 키를 그 프로세스 환경 변수로만 넘긴다).
 */
final class UiRuns implements Launcher, AutoCloseable {

  /** 단계 하나를 돌린다. */
  interface StepRunner {
    /**
     * @param line 출력 한 줄씩
     * @param started 돌기 시작하면 멈출 손잡이를 넘긴다
     * @return 종료 코드
     */
    int run(UiPlan.Step step, Consumer<String> line, Consumer<Runnable> started)
        throws IOException, InterruptedException;
  }

  /** 분석해 둔 시스템을 웹에 올린다(run.json 그대로). */
  interface Publisher {
    void publish(Map<String, Object> run);
  }

  private static final int LOG_LINES = 400;

  /** 실패하면 한 번 더 해 보는 단계(선택 단계만 — 필수 단계 실패는 그대로 멈춘다). */
  private static final Set<String> RETRY = Set.of("contrib");

  private static final long RETRY_WAIT_MS = 2000;
  private static final int KEEP_JOBS = 20;

  private final UiWorkspace ws;
  private final StepRunner runner;
  private final Publisher publisher;
  private final Clock clock;
  private final List<String> places;
  private final ExecutorService worker =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "sysmri-ui-run");
            t.setDaemon(true);
            return t;
          });
  private final Map<String, Job> jobs = new LinkedHashMap<>();
  private int seq;

  UiRuns(UiWorkspace ws, StepRunner runner, Publisher publisher, Clock clock, List<String> places) {
    this.ws = ws;
    this.runner = runner;
    this.publisher = publisher;
    this.clock = clock;
    this.places = places;
  }

  /** 단계 상태. */
  enum State {
    QUEUED,
    RUNNING,
    DONE,
    WARNED,
    FAILED,
    CANCELLED,
    SKIPPED
  }

  private static final class StepRun {
    volatile UiPlan.Step step;
    volatile State state = State.QUEUED;
    volatile Instant started;
    volatile Instant finished;
    volatile Integer exit;

    StepRun(UiPlan.Step step) {
      this.step = step;
    }
  }

  private final class Job {
    final String id;
    final UiPlan plan;
    final Instant created;
    final List<StepRun> steps = new ArrayList<>();
    final ArrayDeque<String> log = new ArrayDeque<>();
    volatile State state = State.QUEUED;
    volatile Instant finished;
    volatile boolean cancelled;
    volatile Runnable stop;
    volatile String message;

    Job(String id, UiPlan plan) {
      this.id = id;
      this.plan = plan;
      this.created = clock.instant();
      plan.steps().forEach(s -> steps.add(new StepRun(s)));
    }

    void line(String s) {
      synchronized (log) {
        log.addLast(s);
        while (log.size() > LOG_LINES) {
          log.removeFirst();
        }
      }
    }

    Map<String, Object> toMap(boolean withLog) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", id);
      m.put("system", plan.id());
      m.put("name", plan.name());
      m.put("src", plan.src().toString());
      m.put("snapshot", plan.snapshot());
      m.put("state", state.name().toLowerCase(Locale.ROOT));
      m.put("finished", state != State.QUEUED && state != State.RUNNING);
      m.put("created", created.toString());
      m.put("finishedAt", finished == null ? null : finished.toString());
      m.put(
          "elapsedMs",
          Duration.between(created, finished == null ? clock.instant() : finished).toMillis());
      if (message != null) {
        m.put("message", message);
      }
      List<Map<String, Object>> l = new ArrayList<>();
      for (StepRun s : steps) {
        l.add(stepMap(s));
      }
      m.put("steps", l);
      if (withLog) {
        synchronized (log) {
          m.put("log", List.copyOf(log));
        }
        m.put("folder", ws.resultsDir(plan.id(), plan.snapshot()).toString());
        try {
          m.put("files", UiWorkspace.files(ws.resultsDir(plan.id(), plan.snapshot())));
        } catch (IOException e) {
          m.put("files", List.of());
        }
      }
      return m;
    }
  }

  private Map<String, Object> stepMap(StepRun s) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("key", s.step.key());
    m.put("label", s.step.label());
    m.put(
        "command",
        UiPlan.commandLine(s.step.argv())
            + (s.step.stdout() == null ? "" : " > \"" + s.step.stdout().getFileName() + "\""));
    m.put("state", s.state.name().toLowerCase(Locale.ROOT));
    m.put("optional", s.step.optional());
    if (s.started != null) {
      m.put(
          "elapsedMs",
          Duration.between(s.started, s.finished == null ? clock.instant() : s.finished)
              .toMillis());
    }
    if (s.exit != null) {
      m.put("exit", s.exit);
    }
    return m;
  }

  @Override
  public Map<String, Object> state() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("workspace", ws.root().toString());
    try {
      Map<String, Object> s = ws.settings();
      m.put("recent", s.getOrDefault("recent", List.of()));
      m.put("last", s.getOrDefault("last", Map.of()));
      m.put("systems", systems());
    } catch (IOException e) {
      m.put("error", "작업 폴더를 읽지 못했다: " + e.getMessage());
    }
    m.put("places", places);
    m.put("defaults", defaults());
    m.put("sets", List.copyOf(UiPlan.SETS.keySet()));
    m.put("formats", UiPlan.FORMATS);
    List<Map<String, Object>> l = new ArrayList<>();
    synchronized (jobs) {
      for (Job j : jobs.values()) {
        l.add(0, j.toMap(false));
      }
    }
    m.put("jobs", l);
    return m;
  }

  /** 번들이 주는 기본값(반입본 sysmri.cmd 가 정한 환경 변수) — 화면이 "기본 사용"으로 보인다. */
  private static Map<String, Object> defaults() {
    Map<String, Object> d = new LinkedHashMap<>();
    d.put("vuln", System.getenv("SYSMRI_VULN"));
    d.put("boms", System.getenv("SYSMRI_BOMS"));
    d.put("font", System.getenv("SYSMRI_FONT"));
    d.put("openrouterKey", System.getenv("OPENROUTER_API_KEY") != null);
    d.put("openaiKey", System.getenv("OPENAI_API_KEY") != null);
    return d;
  }

  private List<Map<String, Object>> systems() throws IOException {
    List<Map<String, Object>> l = new ArrayList<>();
    for (Map<String, Object> r : ws.runs()) {
      Map<String, Object> m = new LinkedHashMap<>();
      for (String k : List.of("id", "name", "src", "snapshot", "finished")) {
        m.put(k, r.get(k));
      }
      String id = String.valueOf(r.get("id"));
      String snap = String.valueOf(r.get("snapshot"));
      m.put("folder", ws.resultsDir(id, snap).toString());
      m.put("files", UiWorkspace.files(ws.resultsDir(id, snap)));
      l.add(0, m);
    }
    return l;
  }

  @Override
  public Map<String, Object> browse(String path) throws IOException {
    return ws.browse(path, places);
  }

  @Override
  public Map<String, Object> submit(Map<String, Object> request) throws IOException {
    String snapshot = UiPlan.snapshotId(LocalDateTime.now(clock));
    String prev = null;
    String asked = UiPlan.text(request, "system");
    Map<String, Object> old =
        ws.run(asked != null ? asked : UiPlan.idFrom(Path.of(String.valueOf(request.get("src")))));
    if (old != null && Files.exists(ws.db(String.valueOf(old.get("id"))))) {
      prev = String.valueOf(old.get("snapshot"));
    }
    UiPlan plan = UiPlan.of(request, ws, snapshot, prev);
    Job job;
    synchronized (jobs) {
      for (Job j : jobs.values()) {
        if (j.plan.id().equals(plan.id())
            && (j.state == State.QUEUED || j.state == State.RUNNING)) {
          throw new IllegalStateException("이미 " + plan.id() + " 분석이 돌고 있다 — 끝나거나 멈춘 뒤 다시 맡긴다");
        }
      }
      job = new Job("j" + (++seq), plan);
      jobs.put(job.id, job);
      while (jobs.size() > KEEP_JOBS) {
        jobs.remove(jobs.keySet().iterator().next());
      }
    }
    ws.remember(plan.src().toString(), plan.choice());
    worker.submit(() -> execute(job));
    return job.toMap(true);
  }

  @Override
  public Map<String, Object> job(String id) {
    Job j;
    synchronized (jobs) {
      j = jobs.get(id);
    }
    return j == null ? null : j.toMap(true);
  }

  @Override
  public Map<String, Object> cancel(String id) {
    Job j;
    synchronized (jobs) {
      j = jobs.get(id);
    }
    if (j == null) {
      return null;
    }
    j.cancelled = true;
    Runnable stop = j.stop;
    if (stop != null) {
      stop.run();
    }
    return j.toMap(true);
  }

  @Override
  public Path file(String system, String name) {
    try {
      Map<String, Object> r = ws.run(system);
      if (r == null || name == null || name.contains("/") || name.contains("\\")) {
        return null;
      }
      Path dir = ws.resultsDir(system, String.valueOf(r.get("snapshot")));
      Path f = dir.resolve(name).normalize();
      return f.startsWith(dir) && Files.isRegularFile(f) ? f : null;
    } catch (IOException | IllegalArgumentException e) {
      return null;
    }
  }

  @Override
  public void openFolder(String system) throws IOException {
    Path dir = ws.root();
    if (system != null) {
      Map<String, Object> r = ws.run(system);
      if (r == null) {
        throw new IllegalArgumentException("그런 시스템이 없다: " + system);
      }
      Path res = ws.resultsDir(system, String.valueOf(r.get("snapshot")));
      dir = Files.isDirectory(res) ? res : ws.systemDir(system);
    }
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    List<String> cmd =
        os.contains("win")
            ? List.of("explorer.exe", dir.toString())
            : os.contains("mac")
                ? List.of("open", dir.toString())
                : List.of("xdg-open", dir.toString());
    try {
      new ProcessBuilder(cmd).start();
    } catch (IOException e) {
      throw new IllegalStateException("폴더를 열지 못했다(" + dir + "): " + e.getMessage(), e);
    }
  }

  private void execute(Job job) {
    job.state = State.RUNNING;
    boolean ok = true;
    for (StepRun s : job.steps) {
      if (job.cancelled || !ok) {
        s.state = job.cancelled ? State.CANCELLED : State.SKIPPED;
        continue;
      }
      ok = runWithRetry(job, s);
      if (ok && "analyze".equals(s.step.key())) {
        ok = publish(job, false);
      } else if ("contrib".equals(s.step.key())) {
        publish(job, s.state == State.DONE);
        if (s.state != State.DONE) {
          withoutHistory(job);
        }
      }
    }
    if (ok && !job.cancelled) {
      publish(job, gitDone(job));
    }
    job.finished = clock.instant();
    job.state = end(job, ok);
    job.line(
        "── "
            + (job.state == State.DONE ? "끝" : job.state.name().toLowerCase(Locale.ROOT))
            + " ──");
  }

  /** 형상 이력은 한 번씩 까닭 없이 실패할 때가 있다(12-16 윈도우, 다시 돌리면 성공) — {@link #RETRY} 단계는 한 번 더 해 본다. */
  private boolean runWithRetry(Job job, StepRun s) {
    boolean ok = runStep(job, s);
    if (RETRY.contains(s.step.key()) && s.state == State.WARNED && !job.cancelled) {
      job.line("한 번 더 시도: " + s.step.label());
      sleep(RETRY_WAIT_MS);
      ok = runStep(job, s);
    }
    return ok;
  }

  private static void sleep(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * 기여도 단계가 실패(경고)하면 이력 파일이 생기지 않는다. 뒤 단계(결과서)가 그 없는 {@code --git-history} 를 받으면 "형상 이력 파일이 없다"로
   * 결과서가 전부 실패하므로, 남은 단계는 {@code --no-git} 으로 바꿔 기여도 없이 만든다(결과서 담당자 장에 까닭이 남는다).
   */
  private void withoutHistory(Job job) {
    Path h = UiPlan.history(ws, job.plan.id(), job.plan.snapshot());
    if (Files.isRegularFile(h)) {
      return;
    }
    boolean changed = false;
    for (StepRun r : job.steps) {
      if (r.state != State.QUEUED) {
        continue;
      }
      List<String> argv = noHistory(r.step.argv(), h.toString());
      if (argv != r.step.argv()) {
        UiPlan.Step st = r.step;
        r.step = new UiPlan.Step(st.key(), st.label(), argv, st.stdout(), st.optional(), st.env());
        changed = true;
      }
    }
    if (changed) {
      job.line("형상 이력을 모으지 못해 남은 단계는 기여도 없이(--no-git) 만든다 — 까닭은 위 기여도 단계 로그");
    }
  }

  /** {@code --git-history <h>} 를 {@code --no-git} 으로. 없으면 같은 목록을 그대로 돌려준다. */
  static List<String> noHistory(List<String> argv, String h) {
    int i = argv.indexOf("--git-history");
    if (i < 0 || i + 1 >= argv.size() || !argv.get(i + 1).equals(h)) {
      return argv;
    }
    List<String> a = new ArrayList<>(argv.subList(0, i));
    a.add("--no-git");
    a.addAll(argv.subList(i + 2, argv.size()));
    return List.copyOf(a);
  }

  private static State end(Job job, boolean ok) {
    if (job.cancelled) {
      return State.CANCELLED;
    }
    if (!ok) {
      return State.FAILED;
    }
    return job.steps.stream().anyMatch(s -> s.state == State.WARNED) ? State.WARNED : State.DONE;
  }

  private static boolean gitDone(Job job) {
    return job.steps.stream()
        .anyMatch(s -> "contrib".equals(s.step.key()) && s.state == State.DONE);
  }

  /** 한 단계. 필수 단계가 실패하면 false. */
  private boolean runStep(Job job, StepRun s) {
    s.state = State.RUNNING;
    s.started = clock.instant();
    job.line("$ " + UiPlan.commandLine(s.step.argv()));
    try {
      Files.createDirectories(ws.resultsDir(job.plan.id(), job.plan.snapshot()));
      int code = runner.run(s.step, job::line, stop -> job.stop = stop);
      s.exit = code;
      s.state =
          job.cancelled
              ? State.CANCELLED
              : code == 0 ? State.DONE : s.step.optional() ? State.WARNED : State.FAILED;
    } catch (IOException e) {
      job.line("실패: " + e.getMessage());
      s.state = s.step.optional() ? State.WARNED : State.FAILED;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      job.cancelled = true;
      s.state = State.CANCELLED;
    } finally {
      job.stop = null;
      s.finished = clock.instant();
    }
    if (s.state == State.FAILED) {
      job.message = s.step.label() + " 실패 — 아래 로그를 본다";
    }
    return s.state != State.FAILED && s.state != State.CANCELLED;
  }

  /** run.json 을 쓰고 웹 시스템으로 올린다. */
  private boolean publish(Job job, boolean git) {
    UiPlan p = job.plan;
    Map<String, Object> run = new LinkedHashMap<>();
    run.put("id", p.id());
    run.put("name", p.name());
    run.put("src", p.src().toString());
    run.put("db", ws.db(p.id()).toString());
    run.put("snapshot", p.snapshot());
    List<String> ctx = new ArrayList<>(p.context());
    if (git) {
      ctx.addAll(List.of("--git-history", UiPlan.history(ws, p.id(), p.snapshot()).toString()));
    } else {
      ctx.add("--no-git");
    }
    run.put("context", ctx);
    run.put("choice", p.choice());
    run.put("finished", clock.instant().toString());
    try {
      ws.saveRun(p.id(), run);
      publisher.publish(run);
      return true;
    } catch (IOException | RuntimeException e) {
      job.line("웹에 올리지 못했다: " + e.getMessage());
      job.message = "분석 결과를 열지 못했다: " + e.getMessage();
      return false;
    }
  }

  @Override
  public void close() {
    synchronized (jobs) {
      for (Job j : jobs.values()) {
        j.cancelled = true;
        Runnable stop = j.stop;
        if (stop != null) {
          stop.run();
        }
      }
    }
    worker.shutdownNow();
  }

  /** 분석해 둔 시스템을 모두 웹에 올린다(띄울 때). 마지막 것이 기본 시스템. */
  void publishSaved(Consumer<String> warn) throws IOException {
    for (Map<String, Object> r : ws.runs()) {
      try {
        publisher.publish(r);
      } catch (RuntimeException e) {
        warn.accept("작업 폴더의 " + r.get("id") + " 를 올리지 못했다: " + e.getMessage());
      }
    }
  }
}
