package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriDigest;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotInfo;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.store.StoreException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 지난 분석(D-074) 읽기: {@code --prev <지난 스냅샷.db | 지난 원문 폴더 | 지난 결과서 요지 파일(D-075)>} 와 {@code
 * --prev-snapshot <id>}(기본 latest). {@code --prev} 없이 {@code --prev-snapshot} 만 주면 {@code --db} 의
 * 다른 스냅샷이다. 표지 이름은 스냅샷이면 저장 시각의 날짜, 원문이면 {@code --prev-date}.
 *
 * @param graph 지난 그래프(요지 파일이면 null)
 * @param meta 지난 분석의 머리 정보(분석 대상·스냅샷·작성일)
 * @param digest 지난 결과서 요지(D-075, 그래프면 null) — 이미 계산된 값이라 이번 규칙으로 다시 계산하지 않는다
 */
record PreviousAnalysis(CodeGraph graph, Map<String, String> meta, MriDigest digest) {

  PreviousAnalysis(CodeGraph graph, Map<String, String> meta) {
    this(graph, meta, null);
  }

  /** 표지·안내용 이름. */
  String describe() {
    return digest != null ? "요지 파일 " + digest.label() : meta.get("분석 대상");
  }

  /** 원문 폴더를 분석하는 쪽(SysmriCli 의 분석기). */
  @FunctionalInterface
  interface Analyzer {
    CodeGraph analyze(Path root) throws IOException;
  }

  /**
   * 웹·MCP 서버 맥락에 붙인다(D-074·D-075). 붙였으면 안내 한 줄.
   *
   * @return 붙였나
   */
  static boolean attach(
      Args a, Analyzer analyzer, SnapshotContext ctx, SnapshotRef ref, java.io.PrintStream err)
      throws IOException {
    PreviousAnalysis prev = load(a, analyzer);
    if (prev == null) {
      return false;
    }
    if (prev.digest() != null) {
      ctx.usePreviousDigest(prev.digest());
    } else {
      ctx.usePrevious(
          new SnapshotRef(ref.systemId(), a.get("prev-snapshot", "prev")),
          prev.graph(),
          prev.meta());
    }
    err.println("지난 분석: " + prev.describe() + " — 결과서·요약 화면·MCP mri_diff 에 \"지난 분석 대비\"를 싣는다");
    return true;
  }

  /** 지난 분석을 주지 않았으면 null. */
  static PreviousAnalysis load(Args a, Analyzer analyzer) throws IOException {
    String prev = a.get("prev");
    String snap = a.get("prev-snapshot");
    if (prev == null && snap == null) {
      if (a.get("prev-date") != null) {
        throw new CliException("--prev-date 는 --prev 와 함께 준다");
      }
      return null;
    }
    PreviousAnalysis folderOrDigest = prev == null ? null : folderOrDigest(a, prev, snap, analyzer);
    if (folderOrDigest != null) {
      return folderOrDigest;
    }
    String db = prev != null ? prev : a.get("db");
    if (db == null) {
      throw new CliException("--prev-snapshot 은 --db(같은 파일의 다른 스냅샷) 또는 --prev <지난 스냅샷.db> 와 함께 준다");
    }
    if (!Files.isRegularFile(Path.of(db))) {
      throw new CliException(
          "--prev 는 지난 스냅샷 .db 파일·지난 원문 폴더·지난 결과서 요지 파일(*.mri-digest.txt)이다: " + db);
    }
    return fromStore(
        a, db, new SnapshotRef(a.get("system", "default"), snap == null ? "latest" : snap));
  }

  private static PreviousAnalysis fromSource(Args a, Path root, Analyzer analyzer)
      throws IOException {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", a.get("system", "default"));
    meta.put("분석 대상", "원문 " + root);
    if (a.get("prev-date") != null) {
      meta.put("작성일", a.get("prev-date"));
    }
    return new PreviousAnalysis(analyzer.analyze(root), meta);
  }

  /** 원문 폴더나 요지 파일이면 그것을, 아니면 null(.db 로 본다). */
  private static PreviousAnalysis folderOrDigest(
      Args a, String prev, String snap, Analyzer analyzer) throws IOException {
    Path p = Path.of(prev);
    boolean dir = Files.isDirectory(p);
    if (!dir && !MriDigest.isDigest(p)) {
      return null;
    }
    if (snap != null) {
      throw new CliException(
          "--prev 가 " + (dir ? "원문 폴더" : "요지 파일") + "면 --prev-snapshot 을 쓰지 않는다");
    }
    return dir ? fromSource(a, p, analyzer) : fromDigest(a, p);
  }

  private static PreviousAnalysis fromDigest(Args a, Path file) throws IOException {
    MriDigest d;
    try {
      d = MriDigest.load(file);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    if (a.get("prev-date") != null) {
      d = d.withDate(a.get("prev-date"));
    }
    return new PreviousAnalysis(null, d.meta(), d);
  }

  private static PreviousAnalysis fromStore(Args a, String db, SnapshotRef ref) throws IOException {
    try (GraphStore store = GraphStores.open("sqlite:" + db)) {
      CodeGraph g =
          store
              .load(ref)
              .orElseThrow(
                  () ->
                      new CliException(
                          db
                              + " 에 지난 스냅샷 "
                              + ref
                              + " 이 없다. 있는 것: "
                              + store.snapshots(ref.systemId())));
      Map<String, String> meta = new LinkedHashMap<>();
      meta.put("시스템", ref.systemId());
      meta.put("분석 대상", "스냅샷 " + ref.snapshotId() + " (" + Path.of(db).getFileName() + ")");
      String date = a.get("prev-date") != null ? a.get("prev-date") : savedDate(store, ref);
      if (date != null) {
        meta.put("작성일", date);
      }
      return new PreviousAnalysis(g, meta);
    } catch (CliException | StoreException e) {
      throw e;
    } catch (Exception e) {
      throw new IOException(e.getMessage(), e);
    }
  }

  /** 스냅샷 저장 날짜(이 컴퓨터 시간대). 모르면 null. */
  private static String savedDate(GraphStore store, SnapshotRef ref) {
    return store.snapshots(ref.systemId()).stream()
        .filter(i -> i.ref().snapshotId().equals(ref.snapshotId()))
        .map(SnapshotInfo::savedAt)
        .map(t -> t.atZone(ZoneId.systemDefault()).toLocalDate().toString())
        .findFirst()
        .orElse(null);
  }
}
