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
import java.util.stream.Stream;

/**
 * 소스 루트 하나를 분석해 {@link CodeGraph} 를 만든다(NFR-10, D-016).
 *
 * <p>파일마다 가상 스레드 하나로 읽고 해석한다(파일 간 공유 상태 없음). 모든 파일이 끝나면 플러그인별 {@code link} 로 파일 간 참조를 풀고, 끝으로 플러그인
 * 결과를 합친다. 어느 플러그인도 만들지 않은 노드를 가리키는 엣지는 버리고 개수만 보고한다.
 */
public final class ProjectAnalyzer {

  /** 내려가지 않는 디렉터리. 숨김 디렉터리({@code .git} 등)도 건너뛴다. */
  private static final Set<String> SKIP_DIRS = Set.of("build", "target", "node_modules", "out");

  /**
   * 남의 코드를 들여온 디렉터리(D-126). 아래의 소스 파일은 코드 분석(구조·보안·품질·에이전트)에서 뺀다 — jar·lock·설정은 남겨 스택·CVE 는 계속 본다.
   */
  private static final Set<String> VENDOR_DIRS = Set.of("vendor", "site-packages", "__pycache__");

  private static final java.util.regex.Pattern SOURCE_EXT =
      java.util.regex.Pattern.compile(
          "(?i).+\\.(py|pyi|js|mjs|cjs|jsx|ts|tsx|java|jsp|kt|groovy)$");

  private final List<LanguageAnalyzer> analyzers;

  public ProjectAnalyzer(List<LanguageAnalyzer> analyzers) {
    this.analyzers = List.copyOf(analyzers);
  }

  /** 클래스패스의 플러그인 전부(ServiceLoader). */
  public static ProjectAnalyzer installed() {
    List<LanguageAnalyzer> found = new ArrayList<>();
    ServiceLoader.load(LanguageAnalyzer.class).forEach(found::add);
    return new ProjectAnalyzer(found);
  }

  /** {@code root} 아래 파일을 모두 분석한다. */
  public AnalysisReport analyze(Path root) throws IOException {
    List<Path> files = listFiles(root);
    List<FileFailure> failures = new ArrayList<>();
    List<LanguageAnalyzer.Result> results = new ArrayList<>();
    int analyzed = 0;
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (LanguageAnalyzer analyzer : analyzers) {
        List<Path> mine = files.stream().filter(analyzer::supports).toList();
        analyzed += mine.size();
        results.add(run(analyzer.pipeline(), root, mine, pool, failures));
      }
    }
    results.add(infra(root, files)); // 언어와 상관없는 인프라 파일(D-122)
    results.add(quality(root, files)); // 코드 품질 사실·중복 코드(D-123)
    results.add(size(root, files)); // 소스량(D-128)
    return merge(results, files.size(), analyzed, failures);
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
      List<FileFailure> failures) {
    List<Future<F>> futures = new ArrayList<>(files.size());
    for (Path file : files) {
      futures.add(pool.submit(() -> pipeline.parse(read(root, file))));
    }
    List<F> parsed = new ArrayList<>(files.size());
    for (int i = 0; i < files.size(); i++) {
      try {
        parsed.add(futures.get(i).get());
      } catch (ExecutionException e) {
        failures.add(new FileFailure(relative(root, files.get(i)), describe(e.getCause())));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("분석이 중단됐다", e);
      }
    }
    return pipeline.link(parsed);
  }

  private static AnalysisReport merge(
      List<LanguageAnalyzer.Result> results, int seen, int analyzed, List<FileFailure> failures) {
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
    return new AnalysisReport(graph, seen, analyzed, failures, dangling);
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

  private static List<Path> listFiles(Path root) throws IOException {
    try (Stream<Path> walk = Files.walk(root)) {
      return walk.filter(Files::isRegularFile)
          .filter(p -> !skipped(root.relativize(p)))
          .sorted()
          .toList();
    }
  }

  private static boolean skipped(Path relative) {
    for (int i = 0; i < relative.getNameCount() - 1; i++) {
      String dir = relative.getName(i).toString();
      if (dir.startsWith(".") || SKIP_DIRS.contains(dir)) {
        return true;
      }
      if (VENDOR_DIRS.contains(dir)
          && SOURCE_EXT.matcher(relative.getFileName().toString()).matches()) {
        return true;
      }
    }
    return false;
  }

  private static SourceFile read(Path root, Path file) {
    try {
      return new SourceFile(relative(root, file), SourceText.decode(Files.readAllBytes(file)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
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
