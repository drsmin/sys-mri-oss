package io.github.drsmin.sysmri.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import io.github.drsmin.sysmri.mcp.tools.SysmriTools;
import io.github.drsmin.sysmri.web.WebAuth;
import io.github.drsmin.sysmri.web.WebServer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 웹 "에이전트 작업" 화면 API(D-152): 지침 파일 미리 보기·내려받기, 작업 카드(프롬프트·지난 스냅샷 대비 해소), 판단 쓰기(같은 출처 머리·판 충돌). 지난
 * 스냅샷 t1 = 벤치 원본, 지금 t2 = 비밀번호 줄을 뺀 사본.
 */
class AgentWorkApiTest {

  private static Path dir;
  private static GraphStore store;
  private static WebServer server;
  private static SnapshotContext ctx;
  private static Path decisions;
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @BeforeAll
  static void start() throws IOException {
    dir = Files.createTempDirectory("sysmri-agent-");
    Path copy = dir.resolve("bench");
    copyTree(Path.of("..", "benchmark").normalize(), copy);
    Path jdbc = copy.resolve("bank-core/src/main/resources/config/jdbc.properties");
    Files.writeString(
        jdbc,
        Files.readString(jdbc, StandardCharsets.UTF_8)
            .replace("jdbc.password=changeit", "jdbc.password=${DB_PASSWORD}"),
        StandardCharsets.UTF_8);
    store = GraphStores.open("sqlite:" + dir.resolve("s.db"));
    SnapshotRef t1 = new SnapshotRef("bench", "t1");
    store.save(
        t1, ProjectAnalyzer.installed().analyze(Path.of("..", "benchmark").normalize()).graph());
    SnapshotRef t2 = new SnapshotRef("bench", "t2");
    store.save(t2, ProjectAnalyzer.installed().analyze(copy).graph());
    ClassLoader cl = AgentWorkApiTest.class.getClassLoader();
    ctx =
        new SnapshotContext(
            store,
            t2,
            store.load(t2).orElseThrow(),
            copy,
            PatternRules.load(cl, List.of()),
            EolTable.load(cl, List.of()));
    decisions = dir.resolve("fix-decisions.txt");
    server =
        WebServer.start(
            SnapshotSystems.single(ctx),
            WebServer.DEFAULT_HOST,
            0,
            null,
            null,
            new WebServer.Extras(Map.of(), WebAuth.OFF).withFixDecisions(decisions));
  }

  @AfterAll
  static void stop() throws IOException {
    server.close();
    store.close();
  }

  private static void copyTree(Path from, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(from)) {
      for (Path p : (Iterable<Path>) s::iterator) {
        Path t = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(t);
        } else {
          Files.copy(p, t);
        }
      }
    }
  }

  private static HttpResponse<String> send(HttpRequest r) {
    try {
      return HTTP.send(r, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> get(String q) {
    HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(server.url() + q)).build());
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return (Map<String, Object>) Json.parse(r.body());
  }

  private static HttpResponse<String> post(String body, boolean header) {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create(server.url() + "api/fix-plan/decisions"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (header) {
      b.header("X-Sysmri-Write", "1");
    }
    return send(b.build());
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> list(Object o) {
    return (List<Map<String, Object>>) o;
  }

  @Test
  void 지침_파일을_미리_보고_내려받고_MCP_와_같은_글이다() {
    Map<String, Object> g = get("api/agent-guide?file=agents");
    assertThat(g.get("file")).isEqualTo("AGENTS.md");
    assertThat(g.get("measured")).isEqualTo(true);
    assertThat(g.get("markdown").toString()).contains("## 6. 건드리지 않을 곳", "`TR0201`");
    assertThat(g.get("sections").toString()).contains("7. 작업 규칙");
    Object viaMcp =
        SysmriTools.all(ctx).stream()
            .filter(t -> t.name().equals("agent_guide"))
            .findFirst()
            .orElseThrow()
            .handler()
            .call(new ToolArgs(Map.of("file", "agents")))
            .get("markdown");
    assertThat(viaMcp).isEqualTo(g.get("markdown"));
    HttpResponse<String> d =
        send(
            HttpRequest.newBuilder(
                    URI.create(server.url() + "api/agent-guide/download?file=claude"))
                .build());
    assertThat(d.headers().firstValue("Content-Disposition").orElse("")).contains("CLAUDE.md");
    assertThat(d.body()).contains("@AGENTS.md");
    Map<String, Object> en = get("api/agent-guide?file=claude&lang=en");
    assertThat(en.get("markdown").toString())
        .contains("## In Claude Code")
        .doesNotContainPattern("[가-힣]");
  }

  @Test
  void 작업_카드는_프롬프트와_지난_스냅샷_대비_해소를_싣고_판단을_적는다() {
    Map<String, Object> p = get("api/fix-plan?prev=t1");
    assertThat(p.get("previousSnapshot")).isEqualTo("t1");
    assertThat(list(p.get("resolved")))
        .anySatisfy(r -> assertThat(r.get("location").toString()).contains("jdbc.properties"));
    Map<String, Object> first = list(p.get("tasks")).get(0);
    assertThat(first.get("prompt").toString()).contains(first.get("id").toString(), "오탐|받아들임");
    @SuppressWarnings("unchecked")
    Map<String, Object> dec = (Map<String, Object>) p.get("decisions");
    assertThat(dec.get("writable")).isEqualTo(true);
    String id = first.get("id").toString();

    assertThat(
            post("{\"id\":\"" + id + "\",\"kind\":\"오탐\",\"reason\":\"상수\"}", false).statusCode())
        .isEqualTo(403);
    HttpResponse<String> ok =
        post(
            "{\"id\":\""
                + id
                + "\",\"kind\":\"오탐\",\"reason\":\"상수\",\"version\":\""
                + dec.get("version")
                + "\"}",
            true);
    assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
    HttpResponse<String> stale =
        post(
            "{\"id\":\"" + id + "\",\"kind\":\"받아들임\",\"version\":\"" + dec.get("version") + "\"}",
            true);
    assertThat(stale.statusCode()).isEqualTo(409);

    Map<String, Object> after = get("api/fix-plan?prev=none");
    assertThat(list(after.get("tasks")))
        .filteredOn(t -> t.get("id").equals(id))
        .singleElement()
        .satisfies(
            t -> {
              assertThat(t.get("status")).isEqualTo("decided");
              assertThat(t.get("decision")).isEqualTo("오탐 — 상수");
            });
    Map<String, Object> en =
        get(
            "api/fix-plan?prev=none&lang=en&level="
                + java.net.URLEncoder.encode("높음", StandardCharsets.UTF_8));
    assertThat(list(en.get("tasks"))).allSatisfy(t -> assertThat(t.get("level")).isEqualTo("높음"));
  }

  @Test
  void 프롬프트_묶음을_미리_보고_하나나_zip_으로_내려받고_MCP_와_같은_글이다() throws IOException {
    Map<String, Object> p = get("api/agent-prompts?unit=transaction");
    assertThat(p.get("format")).isEqualTo("sysmri-agent-prompts/1");
    List<Map<String, Object>> rows = list(p.get("prompts"));
    assertThat(rows)
        .isNotEmpty()
        .allSatisfy(r -> assertThat(r.get("kind")).isEqualTo("transaction"));
    Map<String, Object> tr0201 =
        rows.stream().filter(r -> r.get("id").equals("TR0201")).findFirst().orElseThrow();
    assertThat(tr0201.get("markdown").toString())
        .contains("# 거래 TR0201 계좌 이체", "## 먼저: 지금 동작 고정", "## 완료 기준");
    assertThat(p.get("readme").toString()).contains("## 거래별").doesNotContain("## 소견별");

    Object viaMcp =
        SysmriTools.all(ctx).stream()
            .filter(t -> t.name().equals("agent_prompts"))
            .findFirst()
            .orElseThrow()
            .handler()
            .call(new ToolArgs(Map.of("id", "TR0201")))
            .get("prompts");
    assertThat(list(viaMcp))
        .singleElement()
        .satisfies(r -> assertThat(r.get("markdown")).isNotNull());

    HttpResponse<String> one =
        send(
            HttpRequest.newBuilder(
                    URI.create(server.url() + "api/agent-prompts/download?id=TR0201"))
                .build());
    assertThat(one.headers().firstValue("Content-Disposition").orElse("")).contains("tr0201.md");
    assertThat(one.body()).isEqualTo(tr0201.get("markdown"));

    HttpResponse<byte[]> zip;
    try {
      zip =
          HTTP.send(
              HttpRequest.newBuilder(URI.create(server.url() + "api/agent-prompts/download"))
                  .build(),
              HttpResponse.BodyHandlers.ofByteArray());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
    assertThat(zip.headers().firstValue("Content-Type").orElse("")).contains("zip");
    List<String> names = new java.util.ArrayList<>();
    try (java.util.zip.ZipInputStream z =
        new java.util.zip.ZipInputStream(
            new java.io.ByteArrayInputStream(zip.body()), StandardCharsets.UTF_8)) {
      for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
        names.add(e.getName());
      }
    }
    assertThat(names)
        .contains("README.md", "prompts.json")
        .anyMatch(n -> n.startsWith("transactions/"))
        .anyMatch(n -> n.startsWith("findings/"));

    Map<String, Object> en = get("api/agent-prompts?unit=finding&limit=3&lang=en");
    assertThat(list(en.get("prompts"))).hasSize(3);
    assertThat(list(en.get("prompts")).get(0).get("markdown").toString())
        .contains("## Goal", "## Done when")
        .doesNotContain("## 목표");
  }

  @Test
  void 현대화_브리프를_미리_보고_하나나_zip_으로_내려받고_MCP_와_같은_글이다() throws IOException {
    Map<String, Object> b = get("api/modern-brief");
    assertThat(b.get("format")).isEqualTo("sysmri-modern-brief/1");
    List<Map<String, Object>> rows = list(b.get("briefs"));
    assertThat(rows).isNotEmpty();
    assertThat(((Number) rows.get(0).get("rank")).intValue()).isEqualTo(1);
    Map<String, Object> tr0201 =
        rows.stream().filter(r -> r.get("id").equals("TR0201")).findFirst().orElseThrow();
    assertThat(tr0201.get("write")).isEqualTo(true);
    assertThat(tr0201.get("markdown").toString())
        .contains("# 현대화 브리프 — TR0201 계좌 이체", "## 전후 예시", "## 옮기는 순서", "## 완료 기준");
    assertThat(b.get("readme").toString()).contains("## 첫 거래 추천");

    Object viaMcp =
        SysmriTools.all(ctx).stream()
            .filter(t -> t.name().equals("modern_brief"))
            .findFirst()
            .orElseThrow()
            .handler()
            .call(new ToolArgs(Map.of("id", "TR0201")))
            .get("briefs");
    assertThat(list(viaMcp))
        .singleElement()
        .satisfies(r -> assertThat(r.get("markdown")).isEqualTo(tr0201.get("markdown")));

    HttpResponse<String> one =
        send(
            HttpRequest.newBuilder(URI.create(server.url() + "api/modern-brief/download?id=TR0201"))
                .build());
    assertThat(one.headers().firstValue("Content-Disposition").orElse("")).contains("tr0201.md");
    assertThat(one.body()).isEqualTo(tr0201.get("markdown"));

    HttpResponse<byte[]> zip;
    try {
      zip =
          HTTP.send(
              HttpRequest.newBuilder(URI.create(server.url() + "api/modern-brief/download"))
                  .build(),
              HttpResponse.BodyHandlers.ofByteArray());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
    List<String> names = new java.util.ArrayList<>();
    try (java.util.zip.ZipInputStream z =
        new java.util.zip.ZipInputStream(
            new java.io.ByteArrayInputStream(zip.body()), StandardCharsets.UTF_8)) {
      for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
        names.add(e.getName());
      }
    }
    assertThat(names).contains("README.md", "briefs.json").anyMatch(n -> n.startsWith("briefs/"));

    Map<String, Object> en = get("api/modern-brief?id=TR0201&lang=en");
    assertThat(list(en.get("briefs")).get(0).get("markdown").toString())
        .contains("## Before/after examples", "## Step order", "## Done when")
        .doesNotContain("## 전후 예시", "옮기는 순서");
  }
}
