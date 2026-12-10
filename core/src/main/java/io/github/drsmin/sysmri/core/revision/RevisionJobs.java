package io.github.drsmin.sysmri.core.revision;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * 웹에서 고른 브랜치·태그·커밋을 백그라운드로 분석해 같은 저장소에 스냅샷으로 둔다(D-130). 한 번에 하나씩 돈다(분석은 메모리를 많이 쓴다). 리비전은 {@link
 * GitRevisions#checkout} 으로 작업 폴더에 꺼내므로 원본 작업 트리는 그대로다. 최근 {@code keep} 개 꺼낸 폴더는 원문 보기용으로 남기고 오래된
 * 것부터 지운다. 같은 커밋을 이미 분석한 스냅샷이 있으면 다시 돌리지 않는다({@code force} 면 다시).
 */
public final class RevisionJobs implements AutoCloseable {

  /** 원문 폴더를 그래프로 바꾸는 쪽(app 의 분석기). */
  @FunctionalInterface
  public interface Analyzer {
    CodeGraph analyze(Path root) throws IOException;
  }

  /** 작업 단계. */
  public enum State {
    QUEUED,
    CHECKOUT,
    ANALYZE,
    SAVE,
    DONE,
    FAILED;

    boolean finished() {
      return this == DONE || this == FAILED;
    }
  }

  /** 기다리는 작업 상한(돌고 있는 것 제외). */
  public static final int MAX_PENDING = 4;

  /** 기억할 작업 수(끝난 것 포함, 오래된 것부터 잊는다). */
  static final int MAX_JOBS = 30;

  /** 스냅샷 id 앞붙임. */
  public static final String PREFIX = "git-";

  private final Analyzer analyzer;
  private final Path workDir;
  private final int keep;
  private final Clock clock;
  private final ExecutorService pool;
  private final Deque<Job> jobs = new ArrayDeque<>();
  private final Deque<Path> checkouts = new ArrayDeque<>();
  private int seq;

  /**
   * @param workDir 리비전을 꺼낼 곳(없으면 만든다). 그 안에 이 서버만 쓰는 하위 폴더를 새로 만들고 닫을 때 그 하위 폴더만 지운다
   * @param keep 원문 보기용으로 남길 꺼낸 폴더 수(0 이면 분석 뒤 바로 지운다)
   */
  public RevisionJobs(Analyzer analyzer, Path workDir, int keep, Clock clock) throws IOException {
    this.analyzer = Objects.requireNonNull(analyzer, "analyzer");
    Path parent = Files.createDirectories(workDir.toAbsolutePath().normalize());
    this.workDir = Files.createTempDirectory(parent, "sysmri-branches-");
    this.keep = Math.max(0, keep);
    this.clock = Objects.requireNonNull(clock, "clock");
    this.pool =
        Executors.newSingleThreadExecutor(
            r -> {
              Thread t = new Thread(r, "sysmri-revision");
              t.setDaemon(true);
              return t;
            });
  }

  public Path workDir() {
    return workDir;
  }

  /** 작업 하나(화면이 받는 모양은 {@link #toMap}). */
  public final class Job {
    private final String id;
    private final String system;
    private final GitRevisions.Resolved rev;
    private final String snapshot;
    private final String by;
    private final Instant created;
    private volatile State state = State.QUEUED;
    private volatile String message;
    private volatile Instant finished;
    private volatile Path root;
    private volatile int nodes = -1;
    private volatile int edges = -1;
    private volatile boolean reused;

    private Job(String id, String system, GitRevisions.Resolved rev, String snapshot, String by) {
      this.id = id;
      this.system = system;
      this.rev = rev;
      this.snapshot = snapshot;
      this.by = by;
      this.created = clock.instant();
    }

    public String id() {
      return id;
    }

    public String system() {
      return system;
    }

    public String snapshot() {
      return snapshot;
    }

    public State state() {
      return state;
    }

    public GitRevisions.Resolved revision() {
      return rev;
    }

    /** 분석한 원문 폴더(원문 보기용, 지웠거나 다시 쓴 스냅샷이면 null). */
    public Path root() {
      return root;
    }

    public String message() {
      return message;
    }

    public Map<String, Object> toMap() {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", id);
      m.put("system", system);
      m.put("rev", rev.label());
      m.put("kind", rev.kind());
      m.put("sha", rev.sha());
      m.put("snapshot", snapshot);
      m.put("state", state.name().toLowerCase(Locale.ROOT));
      m.put("finished", state.finished());
      m.put("reused", reused);
      m.put("created", created.toString());
      m.put("finishedAt", finished == null ? null : finished.toString());
      if (nodes >= 0) {
        m.put("nodes", nodes);
        m.put("edges", edges);
      }
      if (by != null) {
        m.put("by", by);
      }
      if (message != null) {
        m.put("message", message);
      }
      return m;
    }
  }

  /** 스냅샷 id: {@code git-<이름>-<커밋 앞 8자리>}(저장소 id 규칙에 맞게 다른 글자는 {@code _}). */
  public static String snapshotId(GitRevisions.Resolved rev) {
    String sha8 = rev.sha().substring(0, 8);
    if ("commit".equals(rev.kind())) {
      return PREFIX + sha8;
    }
    String slug = rev.label().replaceAll("[^A-Za-z0-9._-]", "_");
    if (slug.length() > 80) {
      slug = slug.substring(0, 80);
    }
    return PREFIX + slug + "-" + sha8;
  }

  /**
   * 분석을 맡긴다. 같은 커밋을 이미 저장했으면(그리고 {@code force} 가 아니면) 바로 끝난 작업을, 같은 것이 돌고 있으면 그 작업을 돌려준다.
   *
   * @param base 기준 시스템 문맥(저장소·원문 루트)
   * @param onDone 성공하면 (작업, 스냅샷 참조) — 서버가 그 스냅샷을 골라 열 수 있게 등록한다
   * @throws IllegalArgumentException 고른 값이 틀렸을 때
   * @throws IllegalStateException 기다리는 작업이 너무 많을 때
   * @throws IOException 원문 루트가 git 저장소가 아니거나 git 이 실패했을 때
   */
  public Job submit(
      SnapshotContext base,
      String input,
      boolean force,
      String by,
      BiConsumer<Job, SnapshotRef> onDone)
      throws IOException {
    Path src = base.sourceRoot();
    if (src == null) {
      throw new IllegalStateException("원문 루트가 없어 브랜치를 꺼낼 저장소를 모른다 — serve 를 --root <원문 폴더> 로 띄운다");
    }
    GitRevisions.Repo repo = GitRevisions.open(src);
    GitRevisions.Resolved rev = GitRevisions.resolve(repo, GitRevisions.refs(repo), input);
    String system = base.ref().systemId();
    String snap = snapshotId(rev);
    synchronized (this) {
      for (Job j : jobs) {
        if (j.system.equals(system) && j.snapshot.equals(snap) && !j.state.finished()) {
          return j;
        }
      }
      Job job = new Job("r" + (++seq), system, rev, snap, by);
      SnapshotRef ref = new SnapshotRef(system, snap);
      if (!force && saved(base.store(), ref)) {
        job.reused = true;
        job.root = earlierRoot(system, snap);
        job.message = "같은 커밋을 이미 분석해 둔 스냅샷을 쓴다(다시 돌리려면 force)";
        finish(job, State.DONE);
        remember(job);
        onDone.accept(job, ref);
        return job;
      }
      long pending = jobs.stream().filter(j -> j.state == State.QUEUED).count();
      if (pending >= MAX_PENDING) {
        throw new IllegalStateException("기다리는 분석이 " + pending + "개다 — 끝난 뒤 다시 맡긴다");
      }
      remember(job);
      pool.submit(() -> run(job, repo, base.store(), ref, onDone));
      return job;
    }
  }

  /** 같은 스냅샷을 앞서 꺼낸 폴더가 아직 있으면 그것(원문 보기용). */
  private Path earlierRoot(String system, String snap) {
    for (Job j : jobs) {
      if (j.system.equals(system) && j.snapshot.equals(snap) && j.root != null) {
        return j.root;
      }
    }
    return null;
  }

  private static boolean saved(GraphStore store, SnapshotRef ref) {
    return store.snapshots(ref.systemId()).stream().anyMatch(s -> s.ref().equals(ref));
  }

  private void run(
      Job job,
      GitRevisions.Repo repo,
      GraphStore store,
      SnapshotRef ref,
      BiConsumer<Job, SnapshotRef> onDone) {
    Path dir = workDir.resolve(job.id);
    Path tree = dir.resolve("tree");
    Path index = dir.resolve("index");
    boolean kept = false;
    try {
      job.state = State.CHECKOUT;
      Files.createDirectories(dir);
      GitRevisions.checkout(repo, job.rev.sha(), tree, index);
      Files.deleteIfExists(index);
      Path root = repo.prefix().isEmpty() ? tree : tree.resolve(repo.prefix()).normalize();
      if (!root.startsWith(tree) || !Files.isDirectory(root)) {
        throw new IOException("이 리비전에는 원문 루트 폴더 " + repo.prefix() + " 가 없다");
      }
      job.state = State.ANALYZE;
      CodeGraph g = analyzer.analyze(root);
      job.state = State.SAVE;
      store.save(ref, g);
      job.nodes = g.nodes().size();
      job.edges = g.edges().size();
      kept = keep > 0;
      job.root = kept ? root : null;
      finish(job, State.DONE);
      if (kept) {
        keepCheckout(dir);
      }
      onDone.accept(job, ref);
    } catch (IOException | RuntimeException e) {
      job.message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
      finish(job, State.FAILED);
    } finally {
      if (!kept) {
        deleteTree(dir);
      }
    }
  }

  private void finish(Job job, State s) {
    job.finished = clock.instant();
    job.state = s;
  }

  private synchronized void remember(Job job) {
    jobs.addFirst(job);
    while (jobs.size() > MAX_JOBS && jobs.peekLast().state.finished()) {
      jobs.removeLast();
    }
  }

  private synchronized void keepCheckout(Path dir) {
    checkouts.addLast(dir);
    while (checkouts.size() > keep) {
      Path old = checkouts.removeFirst();
      for (Job j : jobs) {
        if (j.root != null && j.root.startsWith(old)) {
          j.root = null;
        }
      }
      deleteTree(old);
    }
  }

  /** 작업들(최근 것이 앞). system 이 null 이면 전부. */
  public synchronized List<Job> jobs(String system) {
    List<Job> l = new ArrayList<>();
    for (Job j : jobs) {
      if (system == null || j.system.equals(system)) {
        l.add(j);
      }
    }
    return l;
  }

  /** 돌거나 기다리는 작업이 있나. */
  public synchronized boolean busy() {
    return jobs.stream().anyMatch(j -> !j.state.finished());
  }

  /** 멈추고 꺼낸 폴더를 지운다(여러 번 불러도 된다 — Ctrl+C 때 종료 훅에서도 부른다). */
  @Override
  public void close() {
    pool.shutdownNow();
    try {
      pool.awaitTermination(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    synchronized (this) {
      checkouts.clear();
    }
    deleteTree(workDir);
  }

  /** 폴더를 통째로 지운다(실패는 넘어간다 — 임시 폴더다). 심볼릭 링크는 따라가지 않는다. */
  static void deleteTree(Path dir) {
    if (!Files.exists(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
      return;
    }
    try {
      Files.walkFileTree(
          dir,
          new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
              Files.deleteIfExists(f);
              return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
              Files.deleteIfExists(d);
              return FileVisitResult.CONTINUE;
            }
          });
    } catch (IOException e) {
      // 남은 것은 다음 정리 때
    }
  }
}
