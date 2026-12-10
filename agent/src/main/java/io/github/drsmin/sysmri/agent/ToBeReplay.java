package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.net.URI;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 방식 2(D-096): 실행 중인 TO-BE 서버의 컨트롤러에 AS-IS 기록 케이스를 dummy 거래로 날려(블랙박스 리플레이) 응답을 AS-IS 와 비교한다. 요청
 * 만들기·응답 되돌리기·가림은 JUnit 과 같은 매핑({@link ToBeMapping})이다.
 *
 * <p>검증 DB 를 주면({@code --db-url}, TO-BE 서버가 쓰는 H2 — 파일 DB 는 {@code AUTO_SERVER=TRUE}) 케이스마다 비우고
 * AS-IS 스키마·시드를 넣은 뒤 거래 뒤 테이블 차이도 본다. 안 주면 응답만 본다 — 운영과 같은 DB 를 쓰는 서버에는 쓰기 거래를 날리지 않는다. 외부 연동 호출은
 * 서버 밖에서는 못 보므로 비교하지 않는다.
 */
public final class ToBeReplay {

  /**
   * @param base TO-BE 서버 주소(예 {@code http://localhost:8080})
   * @param dbUrl 검증 DB 주소(H2). null 이면 응답만
   * @param dbClasspath H2 드라이버 jar(검증 DB 를 줄 때)
   */
  public record Options(URI base, String dbUrl, List<Path> dbClasspath, Duration timeout) {

    public Options {
      dbClasspath = dbClasspath == null ? List.of() : List.copyOf(dbClasspath);
      timeout = timeout == null ? Duration.ofSeconds(30) : timeout;
    }
  }

  private ToBeReplay() {}

  /** 리플레이 결과(결과 줄 파일·보고서도 {@code out} 에 쓴다). */
  public static ToBeResults run(List<ToBeTests.Source> sources, Options o, Path out)
      throws IOException {
    Files.createDirectories(out);
    List<ToBeResults.Row> rows = new ArrayList<>();
    HttpClient http = HttpClient.newBuilder().connectTimeout(o.timeout()).build();
    try (URLClassLoader db =
        o.dbUrl() == null
            ? null
            : new URLClassLoader(
                o.dbClasspath().stream().map(ToBeReplay::url).toArray(java.net.URL[]::new),
                ToBeReplay.class.getClassLoader())) {
      for (ToBeTests.Source src : sources) {
        ToBeMapping m = src.mapping();
        if (!m.hasHttp()) {
          throw new IllegalArgumentException(
              "거래 " + src.record().label() + " 매핑에 tobe.http(컨트롤러)가 없다 — 리플레이는 HTTP 로 날린다");
        }
        for (AsIsRecord.Case c : src.record().cases()) {
          rows.add(replay(http, o, db, src.record(), m, c));
        }
      }
    }
    ToBeResults results = new ToBeResults(rows);
    StringBuilder sb = new StringBuilder();
    rows.forEach(r -> sb.append(ToBeResults.line(r)).append('\n'));
    Files.writeString(out.resolve("results.jsonl"), sb.toString(), StandardCharsets.UTF_8);
    Files.writeString(
        out.resolve("report.md"),
        results.markdown(
            "리플레이 " + o.base(), sources.stream().map(ToBeTests.Source::record).toList()),
        StandardCharsets.UTF_8);
    return results;
  }

  @SuppressWarnings("unchecked")
  private static ToBeResults.Row replay(
      HttpClient http,
      Options o,
      ClassLoader dbLoader,
      AsIsRecord r,
      ToBeMapping m,
      AsIsRecord.Case c)
      throws IOException {
    DbState db = null;
    Map<String, List<Map<String, Object>>> start = null;
    if (dbLoader != null) {
      reset(dbLoader, o.dbUrl(), r.setup());
      if (!m.tables().isEmpty()) {
        db = new DbState(dbLoader, o.dbUrl(), m.tables());
        start = db.rows();
      }
    }
    ToBeMapping.Request q = m.request(m.input(c.input()));
    HttpRequest.Builder b =
        HttpRequest.newBuilder(o.base().resolve(q.path()))
            .timeout(o.timeout())
            .header("Accept", "application/json");
    if (q.form()) {
      b.header("Content-Type", "application/x-www-form-urlencoded")
          .method(
              q.method(),
              HttpRequest.BodyPublishers.ofString((String) q.body(), StandardCharsets.UTF_8));
    } else if (q.body() != null) {
      b.header("Content-Type", "application/json")
          .method(
              q.method(),
              HttpRequest.BodyPublishers.ofString(
                  AgentJson.write(q.body()), StandardCharsets.UTF_8));
    } else {
      b.method(q.method(), HttpRequest.BodyPublishers.noBody());
    }
    Instant from = Instant.now();
    Map<String, Object> raw;
    try {
      HttpResponse<String> res =
          http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      raw = m.response(res.statusCode(), body(res.body()));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("리플레이가 중단됐다", e);
    }
    Instant to = Instant.now().plus(DbState.SLACK);
    Map<String, Object> got =
        new TreeMap<>((Map<String, Object>) Canonical.of(raw, from.minus(DbState.SLACK), to));
    if (db != null) {
      Map<String, Object> changes = db.changes(start, db.rows(), from);
      if (!changes.isEmpty()) {
        got.put("db", changes);
      }
    }
    Object want =
        blind((Map<String, Object>) m.mask(Canonical.of(m.asis(c.expected()))), db != null);
    Object actual = blind((Map<String, Object>) m.mask(got), db != null);
    return new ToBeResults.Row(
        r.key(), c.id(), "replay", want.equals(actual), c.input(), want, actual);
  }

  /** 서버 밖에서 못 보는 것: 외부 연동 호출, 검증 DB 를 안 줬으면 테이블 차이. */
  private static Map<String, Object> blind(Map<String, Object> v, boolean withDb) {
    Map<String, Object> out = new TreeMap<>(v);
    out.remove("ext");
    if (!withDb) {
      out.remove("db");
    }
    return out;
  }

  private static Object body(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    try {
      return JsonText.parse(text);
    } catch (RuntimeException e) {
      return text;
    }
  }

  /** 검증 DB 를 비우고 AS-IS 스키마·시드를 넣는다(H2 — {@code DROP ALL OBJECTS}). */
  private static void reset(ClassLoader loader, String url, List<String> setup) {
    try {
      Driver d =
          (Driver)
              Class.forName("org.h2.Driver", true, loader).getDeclaredConstructor().newInstance();
      java.util.Properties p = new java.util.Properties();
      p.setProperty("user", "sa");
      p.setProperty("password", "");
      try (Connection con = d.connect(url, p);
          Statement st = con.createStatement()) {
        st.execute("DROP ALL OBJECTS");
        for (String sql : setup) {
          st.execute(sql);
        }
      }
    } catch (Exception e) {
      throw new IllegalStateException("검증 DB 를 준비하지 못했다(" + url + "): " + e.getMessage(), e);
    }
  }

  private static java.net.URL url(Path p) {
    try {
      return p.toUri().toURL();
    } catch (java.net.MalformedURLException e) {
      throw new IllegalArgumentException(e);
    }
  }

  /** 매핑으로 만든 요청을 사람이 읽는 한 줄로(보고서·명세용). */
  static String show(ToBeMapping.Request q) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("method", q.method());
    m.put("path", q.path());
    if (q.body() != null) {
      m.put("body", q.body());
    }
    return AgentJson.write(m);
  }
}
