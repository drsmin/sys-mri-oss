package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.web.WebAuth;
import io.github.drsmin.sysmri.web.WebServer;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code sysmri ui}(D-139): 명령어를 외우지 않고 쓰는 실행 화면. 웹 서버를 시스템 없이 띄워 브라우저 {@code #/run} 에서 소스 폴더를 고르고
 * 옵션을 체크해 분석·결과서 저장까지 맡긴다. 결과는 작업 폴더에 시스템마다 남고(스냅샷 .db·결과서·소견 파일), 다시 띄우면 그대로 열린다. 이 컴퓨터의 폴더를 보이고
 * 프로그램을 돌리는 화면이라 루프백 주소에만 묶는다.
 */
final class UiCommand {

  static final String HELP =
      """
        ui [--workspace <작업 폴더>] [--port 7300] [--open] [--sample <예제 소스 폴더>] [--font …]
            명령어 없이 쓰는 실행 화면(D-139). 브라우저 http://127.0.0.1:7300/#/run 에서 소스 폴더 고르기(최근 경로 기억)·
            옵션 체크(형상 이력·익명화·기준 파일·CVE 번들·업무명 표·실측 파일·결과서 형식·소견 세트·LLM SQL 개선 제안)·진행 표시·
            결과 파일 내려받기·폴더 열기. 분석이 끝나면 그 시스템이 웹 화면에 바로 올라온다. 결과는 작업 폴더(기본 ~/sysmri-work)의
            <시스템>/ 아래 스냅샷 <시스템>.db·results/<스냅샷>/ — 같은 시스템을 다시 분석하면 "지난 분석 대비"가 붙는다.
            --open 이면 뜨자마자 브라우저를 연다. 이미 그 포트에 ui 가 떠 있으면 브라우저만 열고 끝난다. 127.0.0.1 에만 묶는다
      """;

  private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "::1");

  private final PrintStream err;
  private final PreviousAnalysis.Analyzer analyzer;

  UiCommand(PrintStream err, PreviousAnalysis.Analyzer analyzer) {
    this.err = err;
    this.analyzer = analyzer;
  }

  int run(Args a) throws IOException {
    String host = a.get("host", WebServer.DEFAULT_HOST);
    if (!LOOPBACK.contains(host)) {
      throw new CliException("ui 는 이 컴퓨터에서만 쓴다(--host 127.0.0.1). 여럿이 보는 서버는 sysmri server 로 띄운다");
    }
    int port = a.intValue("port", WebServer.DEFAULT_PORT);
    String url = "http://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + port + "/#/run";
    if (port != 0 && busy(host, port)) {
      if (alreadyUi(host, port)) {
        err.println("sysmri ui 가 이미 떠 있다 — 브라우저로 연다: " + url);
        browse(url);
        return 0;
      }
      throw new CliException("포트 " + port + " 를 다른 프로그램이 쓰고 있다 — --port 로 바꾼다(예: start.cmd 7310)");
    }
    UiWorkspace ws = new UiWorkspace(workspace(a));
    SnapshotSystems systems = SnapshotSystems.dynamic();
    List<String> places = new ArrayList<>();
    if (a.get("sample") != null && Files.isDirectory(Path.of(a.get("sample")))) {
      places.add(Path.of(a.get("sample")).toAbsolutePath().normalize().toString());
    }
    places.add(ws.root().toString());
    UiRuns runs =
        new UiRuns(
            ws,
            new UiProcessRunner(),
            run -> publish(systems, run),
            Clock.systemDefaultZone(),
            List.copyOf(places));
    runs.publishSaved(err::println);
    try (WebServer w =
        WebServer.start(
            systems,
            host,
            port,
            a.get("font"),
            null,
            new WebServer.Extras(Map.of(), WebAuth.OFF, null, runs)
                .withFixDecisions(ws.root().resolve("fix-decisions.txt")))) {
      String opened = w.url() + "#/run";
      err.println(
          "sysmri ui: "
              + opened
              + " — 작업 폴더 "
              + ws.root()
              + (systems.isEmpty() ? "" : " · 분석해 둔 시스템 " + systems.ids())
              + ". 이 창을 닫거나 Ctrl+C 로 끝낸다");
      if (a.flag("open")) {
        browse(opened);
      }
      w.awaitStop();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      runs.close();
      systems.close();
    }
    return 0;
  }

  private static Path workspace(Args a) {
    return a.get("workspace") != null
        ? Path.of(a.get("workspace"))
        : Path.of(System.getProperty("user.home"), "sysmri-work");
  }

  /** run.json 하나를 웹 시스템으로(처음 물을 때 연다). */
  private void publish(SnapshotSystems systems, Map<String, Object> run) {
    String id = String.valueOf(run.get("id"));
    List<String> argv =
        new ArrayList<>(
            List.of(
                "serve",
                "--db",
                String.valueOf(run.get("db")),
                "--system",
                id,
                "--snapshot",
                String.valueOf(run.get("snapshot"))));
    if (run.get("context") instanceof List<?> ctx) {
      ctx.forEach(o -> argv.add(String.valueOf(o)));
    }
    Args parsed = SysmriCli.parse(argv.toArray(String[]::new));
    Object name = run.get("name");
    systems.put(
        id,
        name == null || id.equals(name) ? null : String.valueOf(name),
        () -> SnapshotSession.openSaved(parsed, analyzer, err));
  }

  private static boolean busy(String host, int port) {
    try (ServerSocket s = new ServerSocket()) {
      s.bind(new java.net.InetSocketAddress(InetAddress.getByName(host), port), 1);
      return false;
    } catch (IOException e) {
      return true;
    }
  }

  private static boolean alreadyUi(String host, int port) {
    try {
      HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
      String h = host.contains(":") ? "[" + host + "]" : host;
      HttpResponse<String> r =
          c.send(
              HttpRequest.newBuilder(URI.create("http://" + h + ":" + port + "/api/launch/state"))
                  .timeout(Duration.ofSeconds(3))
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      return r.statusCode() == 200 && r.body().contains("\"enabled\":true");
    } catch (IOException e) {
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  /** 기본 브라우저로 연다. 못 열면 주소만 알린다. */
  private void browse(String url) {
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    List<String> cmd =
        os.contains("win")
            ? List.of("rundll32", "url.dll,FileProtocolHandler", url)
            : os.contains("mac") ? List.of("open", url) : List.of("xdg-open", url);
    try {
      new ProcessBuilder(cmd).redirectErrorStream(true).start();
    } catch (IOException e) {
      err.println("브라우저를 열지 못했다 — 주소를 직접 연다: " + url);
    }
  }
}
