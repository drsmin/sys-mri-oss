package io.github.drsmin.sysmri.core.vuln;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JarHashesTest {

  private static final String SHA = "a".repeat(40);

  @Test
  void SHA1_은_Maven_저장소의_sha1_파일과_같은_값이다() {
    assertThat(JarHashes.sha1("abc".getBytes(StandardCharsets.UTF_8)))
        .isEqualTo("a9993e364706816aba3e25717850c26c9cd0d89d");
  }

  @Test
  void 저장소_배치에서_좌표를_읽고_소스_jar_와_다른_배치는_뺀다() {
    assertThat(
            JarHashes.fromRepositoryPath(
                "com/fasterxml/jackson/core/jackson-databind/2.6.7/jackson-databind-2.6.7.jar",
                SHA))
        .hasValueSatisfying(
            e ->
                assertThat(e.gav()).isEqualTo("com.fasterxml.jackson.core:jackson-databind:2.6.7"));
    assertThat(
            JarHashes.fromRepositoryPath(
                "net/sf/json-lib/json-lib/2.4/json-lib-2.4-jdk15.jar", SHA))
        .hasValueSatisfying(e -> assertThat(e.coord()).isEqualTo("Maven:net.sf.json-lib:json-lib"));
    assertThat(JarHashes.fromRepositoryPath("org/x/a/1.0/a-1.0-sources.jar", SHA)).isEmpty();
    assertThat(JarHashes.fromRepositoryPath("org/x/a/1.0/other-1.0.jar", SHA)).isEmpty();
    assertThat(JarHashes.fromRepositoryPath("a-1.0.jar", SHA)).isEmpty();
  }

  @Test
  void 저장소를_걸어_만들고_해시_목록이_있으면_그것만_남긴다(@TempDir Path repo) throws IOException {
    Path a = repo.resolve("org/ex/a/1.0/a-1.0.jar");
    Path b = repo.resolve("org/ex/b/2.0/b-2.0.jar");
    Files.createDirectories(a.getParent());
    Files.createDirectories(b.getParent());
    Files.write(a, new byte[] {1, 2, 3});
    Files.write(b, new byte[] {4, 5, 6});
    String sa = JarHashes.sha1(new byte[] {1, 2, 3});
    JarHashes all = JarHashes.fromRepository(List.of(repo), Set.of(), "2026-11-28");
    assertThat(all.hashes()).isEqualTo(2);
    JarHashes only = JarHashes.fromRepository(List.of(repo), Set.of(sa), "2026-11-28");
    assertThat(only.entries()).extracting(JarHashes.Entry::gav).containsExactly("org.ex:a:1.0");
    // 텍스트로 쓰고 다시 읽으면 같다
    JarHashes again = JarHashes.parse(only.write(), "t");
    assertThat(again.lookup(sa.toUpperCase()))
        .extracting(JarHashes.Entry::gav)
        .containsExactly("org.ex:a:1.0");
    assertThat(again.meta()).containsEntry("built", "2026-11-28");
  }

  @Test
  void Maven_Central_검색_응답에서_좌표를_읽는다() {
    String json =
        """
        {"responseHeader":{"status":0},"response":{"numFound":2,"start":0,"docs":[
          {"id":"org.ex:a:1.0","g":"org.ex","a":"a","v":"1.0","p":"jar","timestamp":1}, {"id":"old:a:1.0","g":"old","a":"a","v":"1.0"}]}}
        """;
    List<JarHashes.Entry> got = JarHashes.fromCentralJson(SHA, json);
    JarHashes t = JarHashes.of(got, Map.of());
    assertThat(t.lookup(SHA))
        .extracting(JarHashes.Entry::coord)
        .containsExactly("Maven:old:a", "Maven:org.ex:a");
    assertThat(JarHashes.fromCentralJson(SHA, "{\"response\":{\"docs\":[]}}")).isEmpty();
  }

  @Test
  void 형식이_다른_줄은_줄_번호와_함께_거절한다() {
    assertThatThrownBy(
            () -> JarHashes.parse("# format = sysmri-jarhash/1\nabc\tMaven:a:b\t1\n", "t.tsv"))
        .hasMessageContaining("t.tsv:2");
    assertThatThrownBy(() -> JarHashes.parse("# format = other/9\n", "t.tsv"))
        .hasMessageContaining("모르는 형식");
  }
}
