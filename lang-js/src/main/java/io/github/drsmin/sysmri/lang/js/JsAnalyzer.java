package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * JavaScript·TypeScript 언어 플러그인(D-111). React·Next.js 앱을 손으로 쓴 토크나이저로 읽어(외부 Node 설치 없음) 모듈
 * import·컴포넌트· 훅·호출, 화면·API·서버 액션 진입점, 백엔드 HTTP 호출, SQL·Prisma, npm 의존성을 낸다.
 *
 * <p>{@code .ts·.tsx} 는 늘 읽지만 {@code .js·.jsx·.mjs·.cjs} 는 package.json 이 있는 폴더 아래 것만 그래프에 넣는다 —
 * Java 레거시 웹앱의 jQuery 화면 스크립트(lang-java 가 스택 근거만 본다)를 컴포넌트로 부풀리지 않게.
 */
public final class JsAnalyzer implements LanguageAnalyzer {

  /** 프로젝트 코드가 아닌 폴더(산출물·시험·스토리북·정적 파일). */
  private static final Set<String> SKIP =
      Set.of(
          "dist",
          "coverage",
          "__tests__",
          "__mocks__",
          "test",
          "tests",
          "e2e",
          "cypress",
          "playwright",
          "storybook-static",
          "vendor",
          "bower_components",
          "public",
          "static",
          "migrations");

  private static final List<String> SOURCE_EXTS =
      List.of(".js", ".jsx", ".ts", ".tsx", ".mjs", ".cjs", ".mts", ".cts");

  /** 이보다 큰 소스는 묶음 산출물로 보고 건너뛴다. */
  private static final int MAX_SOURCE = 1_500_000;

  @Override
  public String id() {
    return JsLinker.LANGUAGE;
  }

  @Override
  public boolean supports(Path file) {
    int n = file.getNameCount();
    for (int i = 0; i < n - 1; i++) {
      if (SKIP.contains(file.getName(i).toString())) {
        return false;
      }
    }
    String name = file.getFileName().toString();
    String lower = name.toLowerCase(Locale.ROOT);
    if (JsStack.isStackFile(lower)
        || lower.equals("schema.prisma")
        || config(lower)
        || nextConfig(lower)) {
      return true;
    }
    return !generatedOrTest(lower) && SOURCE_EXTS.stream().anyMatch(lower::endsWith);
  }

  /** 타입 선언·압축본·테스트·스토리·묶음 파일. */
  private static boolean generatedOrTest(String lower) {
    return lower.endsWith(".d.ts")
        || lower.endsWith(".min.js")
        || lower.contains(".test.")
        || lower.contains(".spec.")
        || lower.contains(".stories.")
        || lower.contains(".bundle.");
  }

  private static boolean config(String lower) {
    return lower.equals("tsconfig.json") || lower.equals("jsconfig.json");
  }

  private static boolean nextConfig(String lower) {
    return lower.startsWith("next.config.");
  }

  @Override
  public Pipeline<Parsed> pipeline() {
    return new Pipeline<>() {
      @Override
      public Parsed parse(SourceFile file) {
        String lower =
            file.path().substring(file.path().lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (lower.equals("schema.prisma")) {
          return new Parsed(null, List.of(), null, null, JsConfig.prisma(file), false, null);
        }
        if (config(lower)) {
          return new Parsed(null, List.of(), null, JsConfig.ts(file), List.of(), false, null);
        }
        if (JsStack.isStackFile(lower)) {
          return new Parsed(
              null, JsStack.scan(file), JsStack.pkg(file), null, List.of(), false, null);
        }
        boolean next = nextConfig(lower);
        JsFile js = next || file.content().length() > MAX_SOURCE ? null : JsFileParser.parse(file);
        return new Parsed(
            js,
            List.of(),
            next ? new JsStack.Pkg(JsConfig.dir(file.path()), "", Set.of("next")) : null,
            null,
            List.of(),
            next,
            next
                ? null
                : JsSched.with(JsPrivacy.with(JsSast.scan(file), file), file)); // + D-120·D-121
      }

      @Override
      public Result link(List<Parsed> files) {
        return JsAnalyzer.link(files);
      }
    };
  }

  /**
   * 파일 하나의 해석 결과.
   *
   * @param file 소스 구조(아니면 null)
   * @param stack 스택 근거
   * @param pkg package.json 요지(또는 next.config 가 있는 폴더)
   * @param ts tsconfig 별칭
   * @param models Prisma 모델
   * @param nextConfig next.config 인가
   * @param sast 코드 보안 점검 노드(D-119, 점검하지 않는 파일이면 null)
   */
  record Parsed(
      JsFile file,
      List<JsStack.Fact> stack,
      JsStack.Pkg pkg,
      JsConfig.Ts ts,
      List<JsConfig.Model> models,
      boolean nextConfig,
      List<CodeNode> sast) {}

  static Result link(List<Parsed> files) {
    List<JsStack.Pkg> pkgs = new ArrayList<>();
    List<JsConfig.Ts> ts = new ArrayList<>();
    List<JsConfig.Model> models = new ArrayList<>();
    Set<String> nextRoots = new LinkedHashSet<>();
    for (Parsed p : files) {
      if (p.pkg() != null) {
        if (!p.nextConfig()) {
          pkgs.add(p.pkg());
        }
        if (p.pkg().deps().contains("next")) {
          nextRoots.add(p.pkg().dir());
        }
      }
      if (p.ts() != null) {
        ts.add(p.ts());
      }
      models.addAll(p.models());
    }
    List<JsFile> sources = new ArrayList<>();
    for (Parsed p : files) {
      if (p.file() != null && included(p.file(), pkgs)) {
        sources.add(p.file());
      }
    }
    Result graph = JsLinker.link(sources, ts, pkgs, models, nextRoots);
    List<CodeNode> nodes = new ArrayList<>(graph.nodes());
    nodes.addAll(stackNodes(files, sources));
    int scanned = 0;
    for (Parsed p : files) {
      if (p.sast() != null) {
        scanned++;
        nodes.addAll(p.sast()); // 코드 보안 점검(D-119)
      }
    }
    if (scanned > 0) {
      nodes.add(io.github.drsmin.sysmri.core.security.SastScan.marker(JsLinker.LANGUAGE, scanned));
    }
    return new Result(nodes, graph.edges());
  }

  /** TS 는 늘, JS 는 package.json 폴더 아래만. */
  private static boolean included(JsFile f, List<JsStack.Pkg> pkgs) {
    String lower = f.path().toLowerCase(Locale.ROOT);
    if (lower.endsWith(".ts")
        || lower.endsWith(".tsx")
        || lower.endsWith(".mts")
        || lower.endsWith(".cts")) {
      return true;
    }
    for (JsStack.Pkg p : pkgs) {
      if (p.dir().isEmpty() || f.path().startsWith(p.dir() + "/")) {
        return true;
      }
    }
    return false;
  }

  /** 스택 근거 → 노드. 코드 수준({@code React 코드 수준}·{@code Next.js 라우터}) 도 낸다. */
  static List<CodeNode> stackNodes(List<Parsed> files, List<JsFile> sources) {
    Map<String, CodeNode> out = new LinkedHashMap<>();
    for (Parsed p : files) {
      p.stack().forEach(f -> out.putIfAbsent(f.nodeId(), f.toNode()));
    }
    JsStack.Fact react = reactLevel(sources);
    if (react != null) {
      out.putIfAbsent(react.nodeId(), react.toNode());
    }
    return List.copyOf(out.values());
  }

  /**
   * 가장 오래된 방식 근거 하나: createClass(15) → componentWill*(16) → ReactDOM.render(17) → createRoot(18) →
   * 19 훅.
   */
  static JsStack.Fact reactLevel(List<JsFile> sources) {
    String[][] order = {
      {"createClass", "15"},
      {"componentWillMount", "16"},
      {"componentWillReceiveProps", "16"},
      {"componentWillUpdate", "16"},
      {"ReactDOM.render", "17"},
      {"createRoot", "18"},
      {"hydrateRoot", "18"},
      {"useActionState", "19"},
      {"useOptimistic", "19"},
      {"useFormStatus", "19"}
    };
    for (String[] o : order) {
      for (JsFile f : sources) {
        Integer line = f.level().get(o[0]);
        if (line != null) {
          return new JsStack.Fact(
              "LANGUAGE", "React 코드 수준", o[1], f.path() + ":" + line, o[0], "code", "");
        }
      }
    }
    return null;
  }
}
