package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.revision.RevisionJobs;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.vuln.VulnExceptionStore;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import io.github.drsmin.sysmri.web.RawEndpoint;
import io.github.drsmin.sysmri.web.WebAuth;
import io.github.drsmin.sysmri.web.WebServer;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code sysmri serve --web}(FR-30~37, D-014·D-023): 스냅샷을 읽기 전용으로 열고 시각화 서버를 띄운다. 기본 {@code
 * 127.0.0.1:7300}. Ctrl+C 로 끝낸다. {@code sysmri server}(FR-73, D-089)는 같은 웹 서버의 {@code /mcp} 에 MCP
 * Streamable HTTP 를 함께 붙이고(한 프로세스·한 포트·한 스냅샷 문맥), 더 올린 스냅샷을 LRU 로 담아 둔다.
 */
final class ServeCommand {

  /** 사용법 중 serve·server 부분(SysmriCli USAGE 의 {serve} 자리). */
  static final String HELP =
      """
        serve --web (--db <파일.db> | --store <URL> | --src <경로>) [--root <분석 루트>] [--port 7300] [--host 127.0.0.1]
              [--font <결과서 PDF 글꼴.ttf>] [--prev <지난 스냅샷.db | 지난 원문 폴더 | 요지 파일> [--prev-snapshot <id>]]
            시각화 서버(FR-30~37). 브라우저로 http://127.0.0.1:7300/ — 요약·업무 흐름 맵·영향도·패턴 검토·검색·원문
            --vuln-exceptions 파일은 손으로 고쳐도 다음 요청에 반영된다. --vuln-exceptions-writable 을 주면 취약점 탭에서 예외를
            추가·연장·수정·삭제해 같은 파일에 쓴다(D-078, 기본 읽기 전용) — 줄 순서·주석 보존, 동시 수정 충돌 거절, 옆 <파일>.history 에 이력
        server (--db <파일.db> | --store <URL> | --src <경로>) [serve --web 의 옵션] [--token <값> | SYSMRI_MCP_TOKEN] [--allow-origin <Origin>[,…]] [--max-chars N] [--cache 4]
            한 프로세스 서버(FR-73, D-089): 웹 화면·/api 와 MCP Streamable HTTP(/mcp)를 같은 포트(기본 7300)·같은 스냅샷 문맥으로.
            /mcp 는 mcp --http 와 같은 도구·세션·Origin·토큰 검사(루프백 밖은 토큰 필수, 토큰은 /mcp 에만). 비교에 더 올린 스냅샷
            그래프는 --cache 개까지 메모리에 담아(LRU) 웹 비교 화면과 diff_snapshots 가 나눠 쓴다
        serve·server 브랜치 분석(D-130, 기본 꺼짐): --branch-analysis [--branch-workdir <폴더>] [--branch-keep 3]
            웹 "브랜치 분석" 화면에서 원문 루트(--root·--src) git 저장소의 브랜치·태그·커밋을 골라 백그라운드로 분석해 같은 .db 에
            git-<이름>-<커밋> 스냅샷으로 둔다. 리비전은 작업 폴더에 임시 인덱스로 꺼내 원본 작업 트리·.git 은 건드리지 않는다.
            맡기기는 같은 출처 화면·로그인을 켰으면 editor 만. 끝나면 그 스냅샷을 시스템 고르개(<시스템>@<스냅샷>)로 열거나 스냅샷 비교로 견준다
        serve·server 에이전트 작업 화면(D-152): [--fix-decisions <판단.txt>] — 화면에서 적은 판단(오탐·받아들임…)을 fix-plan --decisions 와
            같은 글 파일에 쓴다. 없으면 --db 옆 fix-decisions.txt
        serve·server 웹 로그인(FR-76, D-090, 기본 꺼짐): --users <계정 파일> [--session-idle 30(분)] [--auth-secure-cookie]
              [--auth-proxy-header X-Remote-User --auth-proxy-from <프록시 IP|CIDR>[,…] [--auth-proxy-role viewer|editor|none]]
            켜면 /api 는 로그인한 사람만(HttpOnly 세션 쿠키·유휴 만료), CVE 예외 고치기는 editor 역할만, 이력의 변경자는 로그인 아이디.
            프록시 머리는 --auth-proxy-from 주소에서 온 요청만 믿는다(은행 SSO). /mcp 는 따로 MCP 토큰
        serve·server·mcp 여러 시스템(D-091): --systems <시스템 목록 파일> [--system <기본 시스템>] — --db 없이도 된다
            파일 한 줄 = "아이디 스냅샷.db [root=원문 루트] [snapshot=id(기본 가장 최근)] [name=보일_이름]"(# format = sysmri-systems/1).
            웹은 요청마다 ?system=<아이디>(화면 상단 고르개), /api 도 같은 인자, MCP 는 도구마다 인자 system 과 list_systems.
            기본 시스템만 띄울 때 열고 나머지는 처음 물을 때 연다. --db 도 주면 그 스냅샷이 기본 시스템
      """;

  /**
   * 에이전트 작업 화면의 판단 파일(D-152): {@code --fix-decisions}, 없으면 {@code --db} 옆 {@code
   * fix-decisions.txt}.
   */
  static Path fixDecisions(Args a) {
    if (a.get("fix-decisions") != null) {
      return Path.of(a.get("fix-decisions")).toAbsolutePath().normalize();
    }
    return a.get("db") == null
        ? null
        : Path.of(a.get("db")).toAbsolutePath().normalize().resolveSibling("fix-decisions.txt");
  }

  /** 한 프로세스 서버가 담아 둘 스냅샷 그래프 기본 수. */
  static final int DEFAULT_CACHE = 4;

  /** 스냅샷 문맥 → {@code /mcp} 처리기(루프백 밖 토큰 없음 등은 IllegalArgumentException). */
  @FunctionalInterface
  interface McpMount {
    RawEndpoint endpoint(SnapshotSystems systems);
  }

  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;
  private final PreviousAnalysis.Analyzer analyzer;
  private final McpMount mcp;

  ServeCommand(
      PrintStream err, PatternCommands.GraphLoader loader, PreviousAnalysis.Analyzer analyzer) {
    this(err, loader, analyzer, null);
  }

  /**
   * @param mcp null 이 아니면 한 프로세스 서버({@code server})
   */
  ServeCommand(
      PrintStream err,
      PatternCommands.GraphLoader loader,
      PreviousAnalysis.Analyzer analyzer,
      McpMount mcp) {
    this.err = err;
    this.loader = loader;
    this.analyzer = analyzer;
    this.mcp = mcp;
  }

  int run(Args a, SnapshotRef ref) throws IOException {
    if (mcp == null && !a.flag("web")) {
      throw new CliException(
          "serve 는 지금 --web(시각화) 하나다: sysmri serve --web --db <파일.db> (웹과 MCP 를 한 프로세스로는 sysmri server)");
    }
    int cache = mcp == null ? 0 : a.intValue("cache", DEFAULT_CACHE);
    if (cache < 0) {
      throw new CliException("--cache 는 0 이상이다: " + cache);
    }
    String host = a.get("host", WebServer.DEFAULT_HOST);
    int port = a.intValue("port", WebServer.DEFAULT_PORT);
    boolean writable = a.flag("vuln-exceptions-writable");
    List<Path> exFiles = StackCommands.exceptionFiles(a);
    VulnExceptionStore store = exceptionStore(a, writable, exFiles);
    WebAuth auth = WebAuthOptions.parse(a);
    RevisionJobs revisions = revisions(a);
    // Ctrl+C 로 끝내도 꺼낸 폴더를 지운다
    Thread cleanup = revisions == null ? null : new Thread(revisions::close, "sysmri-branches");
    if (cleanup != null) {
      Runtime.getRuntime().addShutdownHook(cleanup);
    }
    try {
      SnapshotSession.withSystems(
          a,
          ref,
          loader,
          systems -> {
            SnapshotContext ctx = systems.defaultContext();
            PreviousAnalysis.attach(a, analyzer, ctx, ctx.ref(), err);
            systems.onOpen(c -> c.useSnapshotCache(cache));
            try (WebServer w =
                WebServer.start(
                    systems,
                    host,
                    port,
                    a.get("font"),
                    store,
                    new WebServer.Extras(mounts(systems), auth, revisions)
                        .withFixDecisions(fixDecisions(a)))) {
              err.println(banner(a, w, systems, cache));
              notices(host, writable, exFiles, auth);
              if (revisions != null) {
                err.println(revisionNotice(revisions, systems, auth.enabled(), host));
              }
              w.awaitStop();
            }
          });
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      closeRevisions(revisions, cleanup);
    }
    return 0;
  }

  /** {@code --branch-analysis} 면 브랜치 분석 작업 관리자(D-130), 아니면 null. */
  private RevisionJobs revisions(Args a) throws IOException {
    if (!a.flag("branch-analysis")) {
      if (a.get("branch-workdir") != null || a.get("branch-keep") != null) {
        throw new CliException("--branch-workdir·--branch-keep 은 --branch-analysis 와 함께 준다");
      }
      return null;
    }
    int keep = a.intValue("branch-keep", DEFAULT_BRANCH_KEEP);
    if (keep < 0) {
      throw new CliException("--branch-keep 은 0 이상이다: " + keep);
    }
    Path work =
        a.get("branch-workdir") != null
            ? Path.of(a.get("branch-workdir"))
            : Path.of(System.getProperty("java.io.tmpdir"));
    return new RevisionJobs(analyzer::analyze, work, keep, Clock.systemUTC());
  }

  private static void closeRevisions(RevisionJobs revisions, Thread cleanup) {
    if (revisions == null) {
      return;
    }
    revisions.close();
    try {
      Runtime.getRuntime().removeShutdownHook(cleanup);
    } catch (IllegalStateException e) {
      // 이미 끝나는 중이면 훅이 돈다
    }
  }

  /** 꺼낸 리비전 중 원문 보기용으로 남길 기본 수. */
  static final int DEFAULT_BRANCH_KEEP = 3;

  private static String revisionNotice(
      RevisionJobs r, SnapshotSystems systems, boolean auth, String host) {
    boolean local = WebServer.DEFAULT_HOST.equals(host) || "localhost".equals(host);
    SnapshotContext ctx = systems.defaultContext();
    return "브랜치 분석 켜짐(D-130): 웹 \"브랜치 분석\" 화면에서 "
        + (ctx.sourceRoot() == null
            ? "(원문 루트가 없어 쓸 수 없다 — --root 를 준다) "
            : ctx.sourceRoot() + " 저장소의 ")
        + "브랜치·태그·커밋을 골라 분석해 같은 저장소에 git-… 스냅샷으로 둔다. 꺼낸 폴더 "
        + r.workDir()
        + (auth
            ? ". 편집(editor) 역할만 맡긴다"
            : local ? "" : ". 인증이 없어 이 망의 누구나 분석을 맡길 수 있다(--users 로 로그인을 켠다)");
  }

  private static VulnExceptionStore exceptionStore(Args a, boolean writable, List<Path> exFiles)
      throws IOException {
    if (writable && exFiles.isEmpty()) {
      throw new CliException(
          "--vuln-exceptions-writable 은 --vuln-exceptions <파일> 과 함께 준다 — 새로 시작하면 첫 줄이 \"# format = "
              + VulnExceptions.FORMAT
              + "\" 인 파일을 만든다");
    }
    return exFiles.isEmpty()
        ? null
        : new VulnExceptionStore(
                exFiles, StackCommands.today(a), writable, Clock.systemDefaultZone())
            .soonDays(StackCommands.expiringDays(a));
  }

  private Map<String, RawEndpoint> mounts(SnapshotSystems systems) {
    Map<String, RawEndpoint> mounts = new LinkedHashMap<>();
    if (mcp != null) {
      try {
        mounts.put(MCP_PATH, mcp.endpoint(systems));
      } catch (IllegalArgumentException e) {
        throw new CliException(e.getMessage());
      }
    }
    return mounts;
  }

  private String banner(Args a, WebServer w, SnapshotSystems systems, int cache) {
    SnapshotContext ctx = systems.defaultContext();
    String head =
        mcp == null
            ? "sysmri serve: " + w.url()
            : "sysmri server: 웹 "
                + w.url()
                + " · MCP "
                + w.url().replaceAll("/$", "")
                + MCP_PATH
                + (token(a) == null ? " (토큰 없음, 이 컴퓨터에서만)" : " (Bearer 토큰 필요)")
                + " · 스냅샷 캐시 "
                + cache;
    return head
        + (systems.multiple()
            ? " · 시스템 "
                + systems.ids().size()
                + "개 "
                + systems.ids()
                + " (요청마다 ?system= 으로 고르고 없으면 "
                + systems.defaultId()
                + ", 나머지는 처음 물을 때 연다)"
            : "")
        + " — 스냅샷 "
        + ctx.ref()
        + " (노드 "
        + ctx.graph().nodes().size()
        + "·엣지 "
        + ctx.graph().edges().size()
        + (ctx.sourceRoot() == null ? ", 원문 루트 없음 — --root 를 주면 원문 보기가 켜진다" : "")
        + "). Ctrl+C 로 끝낸다";
  }

  private void notices(String host, boolean writable, List<Path> exFiles, WebAuth auth) {
    boolean local = WebServer.DEFAULT_HOST.equals(host) || "localhost".equals(host);
    if (auth.enabled()) {
      err.println(WebAuthOptions.notice(auth, local));
    }
    if (!local && !auth.enabled()) {
      err.println(
          "주의: "
              + host
              + " 에 묶었다 — "
              + (mcp == null ? "인증이 없으니" : "웹 화면·/api 는 인증이 없으니(토큰은 /mcp 만)")
              + " 믿을 수 있는 망에서만 쓴다(로그인은 --users <계정 파일>)");
    }
    if (writable) {
      err.println(
          "예외 목록 쓰기 켜짐(D-078): "
              + exFiles.get(0)
              + (exFiles.size() > 1 ? " 외 " + (exFiles.size() - 1) + "개" : "")
              + " — 이력은 "
              + VulnExceptionStore.historyOf(exFiles.get(0))
              + writeNote(auth.enabled(), local));
    }
  }

  private static String writeNote(boolean auth, boolean local) {
    if (auth) {
      return ". 편집(editor) 역할만 고친다";
    }
    return local ? "" : ". 인증이 없어 이 망의 누구나 고칠 수 있다(--users 로 로그인을 켠다)";
  }

  /** MCP 엔드포인트 경로(단독 {@code mcp --http} 와 같다). */
  static final String MCP_PATH = "/mcp";

  /** {@code --token} 또는 {@code SYSMRI_MCP_TOKEN}. 없으면 null. */
  static String token(Args a) {
    String t = a.get("token") != null ? a.get("token") : System.getenv("SYSMRI_MCP_TOKEN");
    return t == null || t.isBlank() ? null : t.trim();
  }
}
