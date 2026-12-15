package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotInfo;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * 서버 명령({@code mcp}·{@code serve})이 읽는 스냅샷 하나를 연다: {@code --store URL} · {@code --db 파일} · {@code
 * --src 경로}. {@code --src} 면 그 자리에서 분석해 임시 SQLite 스냅샷으로 두고(검색이 저장소 FTS 를 쓰게) 끝날 때 지운다. 원문 루트는
 * {@code --root}, 없으면 {@code --src}.
 */
final class SnapshotSession {

  /** 연 스냅샷으로 할 일. */
  @FunctionalInterface
  interface Body {
    void run(SnapshotContext ctx) throws IOException, InterruptedException;
  }

  private SnapshotSession() {}

  static void with(Args a, SnapshotRef ref, PatternCommands.GraphLoader loader, Body body)
      throws IOException, InterruptedException {
    Path root = a.get("root") == null ? null : Path.of(a.get("root"));
    Path temp = null;
    String url;
    if (a.get("store") != null) {
      url = a.get("store");
    } else if (a.get("db") != null) {
      url = "sqlite:" + a.get("db");
    } else if (a.get("src") != null) {
      Path src = Path.of(a.get("src"));
      CodeGraph g = loader.load(a);
      temp = Files.createTempFile("sysmri-", ".db");
      url = "sqlite:" + temp;
      try (GraphStore store = GraphStores.open(url)) {
        store.save(ref, g);
      }
      root = root == null ? src : root;
    } else {
      throw new CliException("--db <스냅샷 파일>, --store <URL>, --src <소스 경로> 중 하나가 필요하다");
    }
    try (GraphStore store = GraphStores.open(url)) {
      CodeGraph g =
          store
              .load(ref)
              .orElseThrow(
                  () -> new CliException("스냅샷 " + ref + " 이 없다. 있는 것: " + store.snapshots(null)));
      if (temp == null) {
        // --src 는 loader 가 이미 얹었다(D-144) — 저장된 스냅샷에만 외부 도구 결과를 얹는다
        g = ExternalSast.apply(g, a, System.err, root);
      }
      body.run(context(a, store, ref, g, root));
    } finally {
      if (temp != null) {
        Files.deleteIfExists(temp);
      }
    }
  }

  /** 같은 규칙·목록·가중치·기준으로 문맥 하나를 만든다. */
  private static SnapshotContext context(
      Args a, GraphStore store, SnapshotRef ref, CodeGraph g, Path root) throws IOException {
    return new SnapshotContext(store, ref, g, root, PatternCommands.rules(a), StackCommands.eol(a))
        .useDifficultyWeights(DifficultyCommands.weights(a))
        .useMriCriteria(MriReportCommand.criteria(a))
        .useSqlTuning(
            SqlTuningCommand.stats(a), SqlTuningCommand.schema(a), SqlTuningCommand.inReport(a))
        .useMriTrend(TrendRounds.checked(TrendRounds.load(a), true))
        .useAgentTraces(AgentTuningCommand.traces(a))
        .useCoverage(SastCommand.coverage(a))
        .useContrib(ContribCommand.serverInput(a))
        .useAgentEval(AgentEvalCommand.set(a), AgentEvalCommand.eval(a));
  }

  /** 연 시스템들로 할 일(D-091). */
  @FunctionalInterface
  interface SystemsBody {
    void run(SnapshotSystems systems) throws IOException, InterruptedException;
  }

  /**
   * 서버가 골라 열 시스템들(D-091). {@code --systems} 가 없으면 지금까지의 스냅샷 하나. 있으면 그 파일의 시스템들 — {@code
   * --db}·{@code --store}·{@code --src} 도 주면 그 스냅샷이 맨 앞·기본 시스템이고, 아니면 {@code --system} 이 가리키는 줄(없으면
   * 첫 줄)이 기본이다. 기본 시스템은 바로 열고(틀리면 띄우지 않는다) 나머지는 처음 물을 때 연다.
   */
  static void withSystems(
      Args a, SnapshotRef ref, PatternCommands.GraphLoader loader, SystemsBody body)
      throws IOException, InterruptedException {
    if (a.get("systems") == null) {
      with(a, ref, loader, ctx -> body.run(SnapshotSystems.single(ctx)));
      return;
    }
    List<SystemsFile.Entry> entries = SystemsFile.read(Path.of(a.get("systems")));
    if (a.get("store") != null || a.get("db") != null || a.get("src") != null) {
      with(a, ref, loader, ctx -> runSystems(a, entries, ctx, body));
    } else {
      runSystems(a, entries, null, body);
    }
  }

  private static void runSystems(
      Args a, List<SystemsFile.Entry> entries, SnapshotContext main, SystemsBody body)
      throws IOException, InterruptedException {
    SnapshotSystems.Builder b = SnapshotSystems.builder();
    SnapshotSystems systems;
    try {
      if (main != null) {
        b.addOpened(main.ref().systemId(), null, main).defaultSystem(main.ref().systemId());
      } else if (a.get("system") != null) {
        b.defaultSystem(a.get("system"));
      }
      for (SystemsFile.Entry e : entries) {
        b.add(e.id(), e.name(), () -> open(a, e));
      }
      systems = b.build();
    } catch (IllegalArgumentException e) {
      throw new CliException("--systems: " + e.getMessage(), e);
    }
    try {
      systems.defaultContext();
      body.run(systems);
    } finally {
      systems.close();
    }
  }

  /**
   * 실행 화면(D-139)이 분석해 둔 스냅샷 하나를 연다: {@code --db}·{@code --system}·{@code --snapshot} 과 문맥 옵션(원문·기준·
   * 번들·{@code --prev-snapshot}). 닫는 것은 돌려준 {@link SnapshotSystems.Opened} 의 몫.
   */
  static SnapshotSystems.Opened openSaved(
      Args a, PreviousAnalysis.Analyzer analyzer, java.io.PrintStream err) throws IOException {
    GraphStore store = GraphStores.open("sqlite:" + a.get("db"));
    try {
      SnapshotRef ref = new SnapshotRef(a.get("system"), a.get("snapshot"));
      CodeGraph g =
          store
              .load(ref)
              .orElseThrow(() -> new CliException("스냅샷 " + ref + " 이 없다: " + a.get("db")));
      Path root = a.get("root") == null ? null : Path.of(a.get("root"));
      SnapshotContext ctx = context(a, store, ref, g, root);
      PreviousAnalysis.attach(a, analyzer, ctx, ref, err);
      return new SnapshotSystems.Opened(ctx, store);
    } catch (IOException | RuntimeException ex) {
      closeQuietly(store, ex);
      throw ex;
    }
  }

  private static SnapshotSystems.Opened open(Args a, SystemsFile.Entry e) throws IOException {
    GraphStore store = GraphStores.open(e.storeUrl());
    try {
      SnapshotRef ref = new SnapshotRef(e.id(), snapshotOf(a, e, store));
      CodeGraph g =
          store
              .load(ref)
              .orElseThrow(
                  () ->
                      new CliException(
                          "시스템 "
                              + e.id()
                              + ": 스냅샷 "
                              + ref
                              + " 이 없다. 있는 것: "
                              + store.snapshots(e.id())));
      return new SnapshotSystems.Opened(context(a, store, ref, g, e.root()), store);
    } catch (IOException | RuntimeException ex) {
      closeQuietly(store, ex);
      throw ex;
    }
  }

  /** 줄의 snapshot= → 명령줄 --snapshot → 그 시스템에서 가장 늦게 저장한 스냅샷. */
  private static String snapshotOf(Args a, SystemsFile.Entry e, GraphStore store) {
    if (e.snapshot() != null) {
      return e.snapshot();
    }
    if (a.get("snapshot") != null) {
      return a.get("snapshot");
    }
    return store.snapshots(e.id()).stream()
        .max(Comparator.comparing(SnapshotInfo::savedAt))
        .map(i -> i.ref().snapshotId())
        .orElseThrow(
            () -> new CliException("시스템 " + e.id() + ": 저장소에 이 시스템 스냅샷이 없다 — " + e.storeUrl()));
  }

  private static void closeQuietly(GraphStore store, Exception cause) {
    try {
      store.close();
    } catch (Exception c) {
      cause.addSuppressed(c);
    }
  }
}
