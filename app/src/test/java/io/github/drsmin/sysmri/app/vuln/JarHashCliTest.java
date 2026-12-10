package io.github.drsmin.sysmri.app.vuln;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.core.vuln.JarHashes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-38(D-069): pom.properties 없이 이름만 바꿔 넣은 jar 를 SHA-1 로 알아본다 — 폐쇄망에서 해시 목록을 뽑고({@code
 * jar-hashes}), 사내 Maven 저장소 또는 인터넷 PC 의 Maven Central 검색으로 대응표를 만들어({@code jarhash-bundle}) {@code
 * --jar-hashes} 로 다시 맞추면 추정이 정확한 좌표·버전이 되어 취약점이 걸린다.
 */
class JarHashCliTest {

  private static final Path SAMPLE =
      Path.of("..", "benchmark").normalize().resolve("vuln-sample/sysmri-vuln-sample.tsv");

  private static byte[] jar() throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    try (ZipOutputStream z = new ZipOutputStream(b)) {
      z.putNextEntry(new ZipEntry("com/fasterxml/jackson/databind/ObjectMapper.class"));
      z.write("가상 클래스".getBytes(StandardCharsets.UTF_8));
      z.closeEntry();
    }
    return b.toByteArray();
  }

  @Test
  void 해시_목록_저장소_대응표_다시_맞춤까지(@TempDir Path dir) throws IOException {
    byte[] bytes = jar();
    String sha = JarHashes.sha1(bytes);
    Path src = dir.resolve("app");
    Files.createDirectories(src.resolve("WEB-INF/lib"));
    Files.write(src.resolve("WEB-INF/lib/jackson-databind.jar"), bytes);

    // 1) 폐쇄망: 이름만 보이는 jar 는 버전을 몰라 못 맞추고, 해시 목록을 뽑는다
    CliHarness before = CliHarness.withInput("");
    assertThat(before.run("vulns", "--src", src.toString(), "--vuln", SAMPLE.toString()))
        .as(before.err())
        .isZero();
    assertThat(before.out()).startsWith("알려진 취약점 0건").contains("groupId 추정으로 남은 jar 1곳");
    Path list = dir.resolve("out/hashes.txt");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("jar-hashes", "--src", src.toString(), "--out", list.toString()))
        .as(h.err())
        .isZero();
    assertThat(Files.readString(list))
        .contains(sha + "\tjackson-databind.jar\tMaven::jackson-databind -");

    // 2) 사내 저장소(가상)를 걸어 대응표 — 목록에 있는 해시만 담는다
    Path repo = dir.resolve("m2");
    Path inRepo =
        repo.resolve(
            "com/fasterxml/jackson/core/jackson-databind/2.6.7/jackson-databind-2.6.7.jar");
    Files.createDirectories(inRepo.getParent());
    Files.write(inRepo, bytes);
    Path other = repo.resolve("org/ex/other/1.0/other-1.0.jar");
    Files.createDirectories(other.getParent());
    Files.write(other, new byte[] {9});
    Path table = dir.resolve("sysmri-jarhash.tsv");
    CliHarness b = CliHarness.withInput("");
    assertThat(
            b.run(
                "jarhash-bundle",
                "--repo",
                repo.toString(),
                "--hashes",
                list.toString(),
                "--out",
                table.toString(),
                "--built",
                "2026-11-28"))
        .as(b.err())
        .isZero();
    assertThat(b.out()).contains("해시 1개").contains("못 찾음 0");
    assertThat(Files.readString(table))
        .contains("# format = sysmri-jarhash/1")
        .contains(sha + "\tMaven:com.fasterxml.jackson.core:jackson-databind\t2.6.7\trepo");

    // 3) 대응표로 다시 맞추면 정확한 좌표·버전으로 CVE 가 걸린다
    CliHarness after = CliHarness.withInput("");
    assertThat(
            after.run(
                "vulns",
                "--src",
                src.toString(),
                "--vuln",
                SAMPLE.toString(),
                "--jar-hashes",
                table.toString()))
        .as(after.err())
        .isZero();
    assertThat(after.out())
        .contains(
            "CRITICAL  CVE-2017-7525  Maven:com.fasterxml.jackson.core:jackson-databind 2.6.7 → 2.6.7.1 이상")
        .contains("jar 해시 대응표로 좌표 확인 1곳 · groupId 추정으로 남은 jar 0곳")
        .doesNotContain("artifactId 로 추정");
    CliHarness stack = CliHarness.withInput("");
    assertThat(stack.run("stack", "--src", src.toString(), "--jar-hashes", table.toString()))
        .isZero();
    assertThat(stack.out())
        .contains("[jar-sha1]")
        .contains("SHA-1 일치 com.fasterxml.jackson.core:jackson-databind:2.6.7");
  }

  @Test
  void 인터넷_PC_에서는_Maven_Central_검색으로_만든다(@TempDir Path dir) throws IOException {
    String sha = JarHashes.sha1(jar());
    Path list = dir.resolve("hashes.txt");
    Files.writeString(
        list, "# 목록\n" + sha + "\tjackson-databind.jar\n" + "b".repeat(40) + "\tx.jar\n");
    AtomicReference<String> query = new AtomicReference<>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/select",
        ex -> {
          String q = ex.getRequestURI().getQuery();
          String body =
              q.contains(sha)
                  ? "{\"response\":{\"docs\":[{\"g\":\"com.fasterxml.jackson.core\",\"a\":\"jackson-databind\",\"v\":\"2.6.7\"}]}}"
                  : "{\"response\":{\"docs\":[]}}";
          if (q.contains(sha)) {
            query.set(q);
          }
          byte[] out = body.getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, out.length);
          try (OutputStream o = ex.getResponseBody()) {
            o.write(out);
          }
        });
    server.start();
    try {
      Path table = dir.resolve("c.tsv.gz");
      CliHarness h = CliHarness.withInput("");
      assertThat(
              h.run(
                  "jarhash-bundle",
                  "--central",
                  "--central-url",
                  "http://127.0.0.1:" + server.getAddress().getPort() + "/select",
                  "--hashes",
                  list.toString(),
                  "--out",
                  table.toString()))
          .as(h.err())
          .isZero();
      assertThat(h.out()).contains("Maven Central 검색 2개 질의").contains("못 찾음 1");
      assertThat(query.get()).contains("wt=json").contains("q=1:\"" + sha + "\"");
      JarHashes t = JarHashes.load(List.of(table));
      assertThat(t.lookup(sha))
          .extracting(JarHashes.Entry::gav, JarHashes.Entry::source)
          .containsExactly(
              org.assertj.core.groups.Tuple.tuple(
                  "com.fasterxml.jackson.core:jackson-databind:2.6.7", "central"));
    } finally {
      server.stop(0);
    }
    CliHarness none = CliHarness.withInput("");
    assertThat(none.run("jarhash-bundle", "--central", "--out", dir.resolve("x.tsv").toString()))
        .isEqualTo(2);
    assertThat(none.err()).contains("--hashes");
  }
}
