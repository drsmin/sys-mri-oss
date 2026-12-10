package io.github.drsmin.sysmri.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.core.vuln.VulnExceptionStore;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.web.Passwords;
import io.github.drsmin.sysmri.web.UserFile;
import io.github.drsmin.sysmri.web.WebAuth;
import io.github.drsmin.sysmri.web.WebServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-46(FR-76, D-090): 웹 로그인. 켜지 않으면 지금과 같고, 켜면 /api 는 로그인한 사람만 — 세션 쿠키는 HttpOnly·SameSite=Strict,
 * 유휴 만료·연달아 틀리면 잠금. CVE 예외 고치기는 editor 만이고 이력의 변경자는 로그인 아이디다. 신뢰 프록시 주소에서 온 사용자 머리만 믿는다.
 */
class WebLoginTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Path SAMPLE = BENCH.resolve("vuln-sample/sysmri-vuln-sample.tsv");
  private static final Path EXC = BENCH.resolve("vuln-sample/sysmri-vuln-exceptions-sample.tsv");
  private static final LocalDate DATE = LocalDate.parse("2026-11-28");
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String PW = "가상-비밀번호-1234";

  @TempDir Path dir;

  private interface Body {
    void run(WebServer server) throws Exception;
  }

  private Path users() throws Exception {
    Path f = dir.resolve("users.txt");
    String h = Passwords.hash(PW.toCharArray(), 10_000);
    UserFile.upsert(f, new UserFile.User("kim.editor", WebAuth.Role.EDITOR, h));
    UserFile.upsert(f, new UserFile.User("lee.viewer", WebAuth.Role.VIEWER, h));
    UserFile.upsert(f, new UserFile.User("park.sso", WebAuth.Role.EDITOR, null));
    return f;
  }

  private void serve(WebAuth auth, Path exc, Body body) throws Exception {
    Path db = Files.createTempFile("sysmri-login-", ".db");
    try (GraphStore store = GraphStores.open("sqlite:" + db)) {
      SnapshotRef ref = new SnapshotRef("bench", "t1");
      store.save(ref, CliHarness.benchmarkGraph());
      ClassLoader cl = WebLoginTest.class.getClassLoader();
      VulnExceptionStore ex =
          exc == null
              ? null
              : new VulnExceptionStore(List.of(exc), DATE, true, Clock.systemDefaultZone());
      EolTable eol = EolTable.load(cl, List.of()).withVulns(VulnBundle.load(SAMPLE));
      if (ex != null) {
        eol = eol.withExceptions(ex.exceptions());
      }
      SnapshotContext ctx =
          new SnapshotContext(
              store,
              ref,
              store.load(ref).orElseThrow(),
              BENCH,
              PatternRules.load(cl, List.of()),
              eol);
      try (WebServer s =
          WebServer.start(
              ctx, WebServer.DEFAULT_HOST, 0, null, ex, new WebServer.Extras(Map.of(), auth))) {
        body.run(s);
      }
    } finally {
      Files.deleteIfExists(db);
    }
  }

  private static HttpResponse<String> get(WebServer s, String path, String... headers)
      throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(s.url() + path)).GET();
    if (headers.length > 0) {
      b.headers(headers);
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private static HttpResponse<String> post(
      WebServer s, String path, Object body, String cookie, boolean writeHeader) throws Exception {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create(s.url() + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8));
    if (writeHeader) {
      b.header("X-Sysmri-Write", "1");
    }
    if (cookie != null) {
      b.header("Cookie", cookie);
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  /** 로그인하고 Cookie 머리 값을 돌려준다. */
  private static String login(WebServer s, String id) throws Exception {
    HttpResponse<String> r = post(s, "api/login", Map.of("id", id, "password", PW), null, true);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    String set = r.headers().firstValue("Set-Cookie").orElseThrow();
    assertThat(set).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/");
    return set.substring(0, set.indexOf(';'));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(HttpResponse<String> r) {
    return (Map<String, Object>) Json.parse(r.body());
  }

  private WebAuth password(Duration idle) throws Exception {
    return new WebAuth(users(), idle, false, null);
  }

  @Test
  void AC46_켜지_않으면_지금과_같다() throws Exception {
    serve(
        WebAuth.OFF,
        null,
        s -> {
          assertThat(get(s, "api/status").statusCode()).isEqualTo(200);
          assertThat(json(get(s, "api/me"))).containsEntry("auth", "off");
          assertThat(
                  post(s, "api/login", Map.of("id", "x", "password", "y"), null, true).statusCode())
              .isEqualTo(404);
        });
  }

  @Test
  @SuppressWarnings("unchecked")
  void AC46_로그인해야_api_를_쓰고_로그아웃하면_끝난다() throws Exception {
    serve(
        password(WebAuth.DEFAULT_IDLE),
        null,
        s -> {
          HttpResponse<String> anon = get(s, "api/status");
          assertThat(anon.statusCode()).isEqualTo(401);
          assertThat(anon.body()).contains("\"login\":true");
          assertThat(get(s, "").statusCode()).as("화면 파일은 로그인 전에도").isEqualTo(200);
          Map<String, Object> me = json(get(s, "api/me"));
          assertThat(me).containsEntry("auth", "on").doesNotContainKey("user");
          assertThat((List<Object>) me.get("methods")).containsExactly("password");

          assertThat(
                  post(s, "api/login", Map.of("id", "kim.editor", "password", "틀림"), null, true)
                      .statusCode())
              .isEqualTo(401);
          assertThat(post(s, "api/login", Map.of("id", "kim.editor", "password", PW), null, false))
              .extracting(HttpResponse::statusCode)
              .as("X-Sysmri-Write 없는 로그인(다른 사이트 폼)은 거절")
              .isEqualTo(403);
          assertThat(
                  post(s, "api/login", Map.of("id", "park.sso", "password", PW), null, true)
                      .statusCode())
              .as("SSO 전용 계정은 비밀번호로 못 들어온다")
              .isEqualTo(401);

          String c = login(s, "kim.editor");
          assertThat(get(s, "api/status", "Cookie", c).statusCode()).isEqualTo(200);
          assertThat(json(get(s, "api/me", "Cookie", c)))
              .containsEntry("user", "kim.editor")
              .containsEntry("role", "editor")
              .containsEntry("via", "password");
          assertThat(get(s, "api/status", "Cookie", "sysmri_session=forged-value").statusCode())
              .isEqualTo(401);

          HttpResponse<String> out = post(s, "api/logout", Map.of(), c, true);
          assertThat(out.statusCode()).isEqualTo(200);
          assertThat(out.headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0");
          assertThat(get(s, "api/status", "Cookie", c).statusCode()).isEqualTo(401);
        });
  }

  @Test
  void AC46_유휴_만료와_연달아_틀리면_잠금() throws Exception {
    serve(
        password(Duration.ofMillis(800)),
        null,
        s -> {
          String c = login(s, "lee.viewer");
          assertThat(get(s, "api/status", "Cookie", c).statusCode()).isEqualTo(200);
          Thread.sleep(1500);
          assertThat(get(s, "api/status", "Cookie", c).statusCode()).as("유휴 만료").isEqualTo(401);

          for (int i = 0; i < 5; i++) {
            assertThat(
                    post(
                            s,
                            "api/login",
                            Map.of("id", "kim.editor", "password", "x" + i),
                            null,
                            true)
                        .statusCode())
                .isEqualTo(401);
          }
          HttpResponse<String> locked =
              post(s, "api/login", Map.of("id", "kim.editor", "password", PW), null, true);
          assertThat(locked.statusCode()).as("맞는 비밀번호도 잠긴 동안은 거절").isEqualTo(429);
          assertThat(locked.body()).contains("잠갔다");
          login(s, "lee.viewer");
        });
  }

  @Test
  @SuppressWarnings("unchecked")
  void AC46_예외_고치기는_editor_만_이력은_로그인_아이디() throws Exception {
    Path f = dir.resolve("bank.tsv");
    Files.copy(EXC, f);
    serve(
        password(WebAuth.DEFAULT_IDLE),
        f,
        s -> {
          String viewer = login(s, "lee.viewer");
          Map<String, Object> lv = json(get(s, "api/vuln-exceptions", "Cookie", viewer));
          assertThat(lv).containsEntry("writable", false).containsEntry("user", "lee.viewer");
          assertThat((String) lv.get("hint")).contains("editor");
          String version =
              (String) ((List<Map<String, Object>>) lv.get("files")).get(0).get("version");
          HttpResponse<String> no =
              post(s, "api/vuln-exceptions", change(f, version), viewer, true);
          assertThat(no.statusCode()).isEqualTo(403);
          assertThat(no.body()).contains("editor");

          String editor = login(s, "kim.editor");
          assertThat(json(get(s, "api/vuln-exceptions", "Cookie", editor)))
              .containsEntry("writable", true);
          HttpResponse<String> ok =
              post(s, "api/vuln-exceptions", change(f, version), editor, true);
          assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
          List<Map<String, Object>> hs =
              (List<Map<String, Object>>)
                  json(get(s, "api/vuln-exceptions", "Cookie", editor)).get("history");
          assertThat(hs.get(0).get("by")).as("화면이 보낸 이름 대신 로그인 아이디").isEqualTo("kim.editor");
        });
    assertThat(Files.readString(VulnExceptionStore.historyOf(f))).contains("kim.editor");
  }

  private static Map<String, Object> change(Path f, String version) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("action", "extend");
    m.put("file", f.toString());
    m.put("line", 5);
    m.put("version", version);
    m.put("id", "CVE-2020-11022");
    m.put("target", "npm:jquery");
    m.put("expires", "2027-02-28");
    m.put("approver", "정보보호팀 가상승인자");
    m.put("reason", "재검토 완료(가상 검토서 SEC-2026-044)");
    m.put("by", "아무나 적은 이름");
    return m;
  }

  @Test
  void AC46_신뢰_프록시_주소의_사용자_머리만_믿는다() throws Exception {
    Path u = users();
    WebAuth.Proxy trusted =
        new WebAuth.Proxy("X-Remote-User", List.of("127.0.0.0/8"), WebAuth.Role.VIEWER);
    serve(
        new WebAuth(u, WebAuth.DEFAULT_IDLE, false, trusted),
        null,
        s -> {
          assertThat(json(get(s, "api/me", "X-Remote-User", "park.sso")))
              .containsEntry("user", "park.sso")
              .containsEntry("role", "editor")
              .containsEntry("via", "proxy");
          assertThat(json(get(s, "api/me", "X-Remote-User", "choi.new")))
              .as("계정 파일에 없으면 기본 역할")
              .containsEntry("role", "viewer");
          assertThat(get(s, "api/status", "X-Remote-User", "choi.new").statusCode()).isEqualTo(200);
          assertThat(get(s, "api/status", "X-Remote-User", "a b").statusCode()).isEqualTo(403);
        });
    WebAuth.Proxy strict = new WebAuth.Proxy("X-Remote-User", List.of("127.0.0.1"), null);
    serve(
        new WebAuth(u, WebAuth.DEFAULT_IDLE, false, strict),
        null,
        s -> {
          assertThat(get(s, "api/status", "X-Remote-User", "park.sso").statusCode()).isEqualTo(200);
          HttpResponse<String> unknown = get(s, "api/status", "X-Remote-User", "choi.new");
          assertThat(unknown.statusCode()).as("기본 역할 none 이면 계정 파일에 있는 사람만").isEqualTo(403);
        });
    WebAuth.Proxy elsewhere =
        new WebAuth.Proxy("X-Remote-User", List.of("10.20.30.40"), WebAuth.Role.EDITOR);
    serve(
        new WebAuth(null, WebAuth.DEFAULT_IDLE, false, elsewhere),
        null,
        s -> {
          assertThat(get(s, "api/status", "X-Remote-User", "park.sso").statusCode())
              .as("믿는 프록시가 아닌 곳에서 온 머리는 버린다")
              .isEqualTo(401);
          assertThat(
                  post(s, "api/login", Map.of("id", "kim.editor", "password", PW), null, true)
                      .statusCode())
              .as("비밀번호 로그인 없음")
              .isEqualTo(400);
        });
  }
}
