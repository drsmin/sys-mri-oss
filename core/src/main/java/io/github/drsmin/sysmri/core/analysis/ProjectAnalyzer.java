package io.github.drsmin.sysmri.core.analysis;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 소스 루트 하나를 분석해 {@link CodeGraph} 를 만든다(NFR-10, D-016).
 *
 * <p>파일마다 가상 스레드 하나로 읽고 해석한다(파일 간 공유 상태 없음). 모든 파일이 끝나면 플러그인별 {@code link} 로 파일 간 참조를 풀고, 끝으로 플러그인
 * 결과를 합친다. 어느 플러그인도 만들지 않은 노드를 가리키는 엣지는 버리고 개수만 보고한다.
 */
public final class ProjectAnalyzer {

  /** 내려가지 않는 디렉터리. 숨김 디렉터리({@code .git} 등)도 건너뛴다. */
  private static final Set<String> SKIP_DIRS = Set.of("node_modules");

  /**
   * 빌드 결과물 디렉터리(D-157). 소스가 아니라 만든 것(jar·war·압축·번들)이라 기본은 내려가지 않고, 건너뛴 위치를 {@link
   * AnalysisReport#skipped()} 에 남긴다. {@link #withBuildDirs()} 면 들어간다.
   */
  public static final Set<String> BUILD_DIRS = Set.of("build", "target", "out", "dist");

  /**
   * 글 파일 상한(D-157). 이보다 큰 글 파일(덤프 SQL·묶은 JS 등)은 플러그인에 넘기지 않고 건너뛴 목록에 남긴다 — 통째로 읽어 줄로 나누면 크기의 몇 배를
   * 잡아 힙을 넘긴다. jar 는 디스크에서 흘려 읽으므로 크기와 상관없다.
   */
  public static final long MAX_TEXT_BYTES = 48L * 1024 * 1024;

  /** 이보다 큰 파일은 한 번에 하나씩만 읽는다(큰 파일 여럿이 동시에 힙에 올라오지 않게, D-157). */
  static final long BIG_FILE_BYTES = 8L * 1024 * 1024;

  /** 내용을 싣지 않고 디스크 위치만 넘기는 압축 형식(플러그인이 필요한 항목만 흘려 읽는다). */
  private static final java.util.regex.Pattern ARCHIVE =
      java.util.regex.Pattern.compile(
          "(?i).+\\.(jar|war|ear|zip|aar|rar|7z|gz|tgz|tar|whl|egg|nupkg)$");

  /**
   * 남의 코드를 들여온 디렉터리(D-126). 아래의 소스 파일은 코드 분석(구조·보안·품질·에이전트)에서 뺀다 — jar·lock·설정은 남겨 스택·CVE 는 계속 본다.
   */
  private static final Set<String> VENDOR_DIRS = Set.of("vendor", "site-packages", "__pycache__");

  private static final java.util.regex.Pattern SOURCE_EXT =
      java.util.regex.Pattern.compile(
          "(?i).+\\.(py|pyi|js|mjs|cjs|jsx|ts|tsx|java|jsp|kt|groovy)$");

  private final List<LanguageAnalyzer> analyzers;

  private final boolean buildDirs;

  public ProjectAnalyzer(List<LanguageAnalyzer> analyzers) {
    this(analyzers, false);
  }

  private ProjectAnalyzer(List<LanguageAnalyzer> analyzers, boolean buildDirs) {
    this.analyzers = List.copyOf(analyzers);
    this.buildDirs = buildDirs;
  }

  /** 빌드 결과물 디렉터리({@link #BUILD_DIRS})도 들어가는 분석기. */
  public ProjectAnalyzer withBuildDirs() {
    return new ProjectAnalyzer(analyzers, true);
  }

  /** 클래스패스의 플러그인 전부(ServiceLoader). */
  public static ProjectAnalyzer installed() {
    List<LanguageAnalyzer> found = new ArrayList<>();
    ServiceLoader.load(LanguageAnalyzer.class).forEach(found::add);
    return new ProjectAnalyzer(found);
  }

  /** {@code root} 아래 파일을 모두 분석한다. */
  public AnalysisReport analyze(Path root) throws IOException {
    List<String> skipped = new ArrayList<>();
    List<Path> files = listFiles(root, buildDirs, skipped);
    Set<Path> tooBig = new HashSet<>();
    for (Path f : files) {
      if (!archive(f) && size(f) > MAX_TEXT_BYTES) {
        tooBig.add(f);
        skipped.add(relative(root, f) + " (" + (size(f) >> 20) + "MB)");
      }
    }
    List<FileFailure> failures = new ArrayList<>();
    List<LanguageAnalyzer.Result> results = new ArrayList<>();
    int analyzed = 0;
    Gate gate = new Gate();
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (LanguageAnalyzer analyzer : analyzers) {
        List<Path> mine =
            files.stream().filter(analyzer::supports).filter(f -> !tooBig.contains(f)).toList();
        analyzed += mine.size();
        results.add(run(analyzer.pipeline(), root, mine, pool, gate, failures));
      }
    }
    results.add(infra(root, files)); // 언어와 상관없는 인프라 파일(D-122)
    results.add(quality(root, files)); // 코드 품질 사실·중복 코드(D-123)
    results.add(size(root, files)); // 소스량(D-128)
    return merge(results, files.size(), analyzed, failures, skipped);
  }

  /**
   * 동시에 읽는 파일 수를 묶는다(D-157). 가상 스레드라도 파일마다 내용을 통째로 잡으므로 다 같이 돌면 힙이 파일 합계만큼 필요하다. 작은 파일은 코어 수의 두
   * 배까지, {@value #BIG_FILE_BYTES} 바이트 넘는 파일은 하나씩.
   */
  private static final class Gate {
    private final java.util.concurrent.Semaphore all =
        new java.util.concurrent.Semaphore(
            Math.max(2, Runtime.getRuntime().availableProcessors() * 2));
    private final java.util.concurrent.Semaphore big = new java.util.concurrent.Semaphore(1);

    <T> T through(Path file, java.util.concurrent.Callable<T> work) throws Exception {
      boolean large = size(file) > BIG_FILE_BYTES;
      if (large) {
        big.acquire();
      }
      try {
        all.acquire();
        try {
          return work.call();
        } finally {
          all.release();
        }
      } finally {
        if (large) {
          big.release();
        }
      }
    }
  }

  private static long size(Path f) {
    try {
      return Files.size(f);
    } catch (IOException e) {
      return 0;
    }
  }

  private static boolean archive(Path f) {
    return ARCHIVE.matcher(f.getFileName().toString()).matches();
  }

  /**
   * Dockerfile·compose·Kubernetes 매니페스트는 언어 플러그인이 아니라 core 가 한 번만 읽는다(D-122) — 플러그인 여럿이 같은 파일을 두 번
   * 싣지 않게. 1MB 넘는 파일은 건너뛴다.
   */
  private static LanguageAnalyzer.Result infra(Path root, List<Path> files) {
    List<CodeNode> nodes = new ArrayList<>();
    for (Path f : files) {
      String rel = relative(root, f);
      try {
        if (io.github.drsmin.sysmri.core.infra.InfraFiles.neutral(rel)
            && Files.size(f) < 1_000_000) {
          nodes.addAll(
              io.github.drsmin.sysmri.core.infra.InfraFiles.scan(rel, read(root, f).content()));
        }
      } catch (IOException | UncheckedIOException e) {
        // 인프라 사실은 덤 — 못 읽는 파일은 넘어간다
      }
    }
    return new LanguageAnalyzer.Result(nodes, List.of());
  }

  /** 소스 파일 전체를 한 번 모아 코드 품질 사실(크기·복잡도·시험 파일·중복 코드)을 싣는다(D-123). */
  private static LanguageAnalyzer.Result quality(Path root, List<Path> files) {
    List<io.github.drsmin.sysmri.core.quality.QualityScan.Text> texts = new ArrayList<>();
    for (Path f : files) {
      String rel = relative(root, f);
      try {
        if (io.github.drsmin.sysmri.core.quality.QualityScan.wanted(rel)
            && Files.size(f) < 1_000_000) {
          texts.add(
              new io.github.drsmin.sysmri.core.quality.QualityScan.Text(
                  rel, read(root, f).content()));
        }
      } catch (IOException | UncheckedIOException e) {
        // 품질 사실은 덤 — 못 읽는 파일은 넘어간다
      }
    }
    return new LanguageAnalyzer.Result(
        io.github.drsmin.sysmri.core.quality.QualityScan.scan(texts), List.of());
  }

  /** 언어·모듈·쓰임새별 소스량(전체·코드·주석·빈 줄, D-128). 언어 플러그인이 없는 JSP·SQL·XML·COBOL 도 센다. 4MB 넘는 파일은 건너뛴다. */
  private static LanguageAnalyzer.Result size(Path root, List<Path> files) {
    io.github.drsmin.sysmri.core.size.SizeScan.Acc acc =
        new io.github.drsmin.sysmri.core.size.SizeScan.Acc();
    for (Path f : files) {
      String rel = relative(root, f);
      try {
        if (io.github.drsmin.sysmri.core.size.SizeScan.wanted(rel) && Files.size(f) < 4_000_000) {
          acc.add(rel, read(root, f).content());
        }
      } catch (IOException | UncheckedIOException e) {
        // 규모 사실은 덤 — 못 읽는 파일은 넘어간다
      }
    }
    return new LanguageAnalyzer.Result(acc.nodes(), List.of());
  }

  private static <F> LanguageAnalyzer.Result run(
      LanguageAnalyzer.Pipeline<F> pipeline,
      Path root,
      List<Path> files,
      ExecutorService pool,
      Gate gate,
      List<FileFailure> failures) {
    List<Future<F>> futures = new ArrayList<>(files.size());
    for (Path file : files) {
      futures.add(pool.submit(() -> gate.through(file, () -> pipeline.parse(read(root, file)))));
    }
    List<F> parsed = new ArrayList<>(files.size());
    for (int i = 0; i < files.size(); i++) {
      try {
        parsed.add(futures.get(i).get());
      } catch (ExecutionException e) {
        Throwable cause =
            e.getCause() instanceof UncheckedIOException u ? u.getCause() : e.getCause();
        failures.add(new FileFailure(relative(root, files.get(i)), describe(cause)));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("분석이 중단됐다", e);
      }
    }
    return pipeline.link(parsed);
  }

  private static AnalysisReport merge(
      List<LanguageAnalyzer.Result> results,
      int seen,
      int analyzed,
      List<FileFailure> failures,
      List<String> skipped) {
    Map<String, CodeNode> nodes = new LinkedHashMap<>();
    for (LanguageAnalyzer.Result result : results) {
      for (CodeNode node : result.nodes()) {
        nodes.merge(node.id(), node, ProjectAnalyzer::same);
      }
    }
    List<CodeEdge> edges = new ArrayList<>();
    Set<CodeEdge.Key> keys = new HashSet<>();
    int dangling = 0;
    for (LanguageAnalyzer.Result result : results) {
      for (CodeEdge edge : result.edges()) {
        if (!nodes.containsKey(edge.from()) || !nodes.containsKey(edge.to())) {
          dangling++;
        } else if (keys.add(edge.key())) {
          edges.add(edge);
        }
      }
    }
    for (CodeEdge edge : HttpLinks.link(nodes)) {
      if (keys.add(edge.key())) {
        edges.add(edge); // 화면 HTTP 호출 → 다른 언어의 API 진입점(D-111)
      }
    }
    CodeGraph graph = new CodeGraph(List.copyOf(nodes.values()), edges);
    return new AnalysisReport(graph, seen, analyzed, failures, dangling, skipped);
  }

  /** 같은 id 의 두 노드: 테이블이면 {@link #preferDeclared}, 그 밖에는 같아야 한다. */
  private static CodeNode same(CodeNode previous, CodeNode node) {
    if (previous.kind() == NodeKind.TABLE && node.kind() == NodeKind.TABLE) {
      return preferDeclared(previous, node);
    }
    if (!previous.equals(node)) {
      throw new IllegalStateException("두 플러그인이 같은 id 에 다른 노드를 냈다: " + node.id());
    }
    return previous;
  }

  /**
   * 두 언어 플러그인이 같은 테이블을 볼 때(Java DDL 과 Python SQL 등, D-107): DDL 로 선언한 쪽, 아니면 먼저 낸 쪽. 테이블은 언어와 상관없이
   * 하나라서 CRUD 가 언어를 넘어 합쳐진다.
   */
  private static CodeNode preferDeclared(CodeNode a, CodeNode b) {
    boolean bDeclared = "true".equals(b.attributes().get("table.declared"));
    boolean aDeclared = "true".equals(a.attributes().get("table.declared"));
    return bDeclared && !aDeclared ? b : a;
  }

  /**
   * 분석할 파일 목록. 숨김·{@code node_modules} 는 말없이, 빌드 결과물 디렉터리({@link #BUILD_DIRS})는 건너뛴 위치를 {@code
   * skipped} 에 남기고 내려가지 않는다. 읽을 수 없는 디렉터리도 넘어간다.
   */
  private static List<Path> listFiles(Path root, boolean buildDirs, List<String> skipped)
      throws IOException {
    List<Path> out = new ArrayList<>();
    Files.walkFileTree(
        root,
        new java.nio.file.SimpleFileVisitor<>() {
          @Override
          public java.nio.file.FileVisitResult preVisitDirectory(
              Path dir, java.nio.file.attribute.BasicFileAttributes attrs) {
            if (dir.equals(root)) {
              return java.nio.file.FileVisitResult.CONTINUE;
            }
            String name = dir.getFileName().toString();
            if (name.startsWith(".") || SKIP_DIRS.contains(name)) {
              return java.nio.file.FileVisitResult.SKIP_SUBTREE;
            }
            if (!buildDirs && BUILD_DIRS.contains(name)) {
              skipped.add(relative(root, dir) + "/");
              return java.nio.file.FileVisitResult.SKIP_SUBTREE;
            }
            return java.nio.file.FileVisitResult.CONTINUE;
          }

          @Override
          public java.nio.file.FileVisitResult visitFile(
              Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
            if (attrs.isRegularFile() && !skipped(root.relativize(file))) {
              out.add(file);
            }
            return java.nio.file.FileVisitResult.CONTINUE;
          }

          @Override
          public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException e) {
            return java.nio.file.FileVisitResult.CONTINUE;
          }
        });
    out.sort(null);
    return out;
  }

  private static boolean skipped(Path relative) {
    for (int i = 0; i < relative.getNameCount() - 1; i++) {
      String dir = relative.getName(i).toString();
      if (VENDOR_DIRS.contains(dir)
          && SOURCE_EXT.matcher(relative.getFileName().toString()).matches()) {
        return true;
      }
    }
    return false;
  }

  /**
   * 파일 하나를 플러그인에 줄 모양으로. 압축 파일과 앞부분에 NUL 이 있는 바이너리는 내용을 싣지 않고 디스크 위치만 준다(D-157) — 통째로 읽으면 2GB 넘는
   * 파일은 바로, 수백 MB jar 여럿이면 곧 힙을 넘긴다.
   */
  private static SourceFile read(Path root, Path file) {
    String rel = relative(root, file);
    try {
      if (archive(file)) {
        return new SourceFile(rel, "", file.toAbsolutePath());
      }
      if (Files.size(file) > BIG_FILE_BYTES && binary(file)) {
        return new SourceFile(rel, "", file.toAbsolutePath()); // 큰 바이너리는 앞부분만 보고 판정
      }
      byte[] bytes = Files.readAllBytes(file);
      if (SourceText.isBinary(bytes)) {
        return new SourceFile(rel, "", file.toAbsolutePath());
      }
      return new SourceFile(rel, SourceText.decode(bytes));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static boolean binary(Path file) throws IOException {
    try (java.io.InputStream in = Files.newInputStream(file)) {
      return SourceText.isBinary(in.readNBytes(SourceText.BINARY_PROBE));
    }
  }

  private static String relative(Path root, Path file) {
    return root.relativize(file).toString().replace('\\', '/');
  }

  private static String describe(Throwable error) {
    String message = error.getMessage();
    return error.getClass().getSimpleName() + (message == null ? "" : ": " + message);
  }
}
