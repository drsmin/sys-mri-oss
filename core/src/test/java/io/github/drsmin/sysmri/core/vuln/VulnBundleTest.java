package io.github.drsmin.sysmri.core.vuln;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VulnBundleTest {

  private static final String OSV =
      """
      [{"id":"GHSA-1","modified":"2026-11-02T10:00:00Z","aliases":["CVE-2026-0001"],"summary":"one",
        "affected":[{"package":{"ecosystem":"Maven","name":"org.ex:lib"},
          "ranges":[{"type":"ECOSYSTEM","events":[{"introduced":"0"},{"fixed":"1.2.3"},
                                                   {"introduced":"2.0"},{"fixed":"2.0.5"}]}]}],
        "database_specific":{"severity":"HIGH"}},
       {"id":"GHSA-2","modified":"2026-11-05T00:00:00Z","summary":"two",
        "affected":[{"package":{"ecosystem":"Maven","name":"org.ex:lib"},
          "ranges":[{"type":"ECOSYSTEM","events":[{"introduced":"3.0"},{"last_affected":"3.1"}]}]},
          {"package":{"ecosystem":"npm","name":"widget"},"versions":["0.9.0","0.9.1"]}],
        "severity":[{"type":"CVSS_V3","score":"CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:C/C:L/I:L/A:N"}]},
       {"id":"GHSA-3","modified":"2026-11-27T00:00:00Z","withdrawn":"2026-11-27T00:00:00Z",
        "affected":[{"package":{"ecosystem":"Maven","name":"org.ex:lib"},
          "ranges":[{"type":"ECOSYSTEM","events":[{"introduced":"0"}]}]}]},
       {"id":"GO-1","modified":"2026-11-28T00:00:00Z",
        "affected":[{"package":{"ecosystem":"Go","name":"x"},
          "ranges":[{"type":"ECOSYSTEM","events":[{"introduced":"0"}]}]}]}]
      """;

  private static VulnBundle bundle() {
    return new OsvImport(OsvImport.DEFAULT_ECOSYSTEMS, Set.of())
        .record(OSV, "test")
        .bundle("2026-11-28");
  }

  @Test
  void OSV_범위_철회_생태계_심각도() {
    VulnBundle b = bundle();
    assertThat(b.advisories())
        .extracting(Advisory::id)
        .containsExactly("GHSA-1", "GHSA-2", "GHSA-2");
    assertThat(b.asOf()).isEqualTo("2026-11-05"); // 철회·다른 생태계 공지의 수정일은 세지 않는다
    assertThat(b.meta().get("source")).isEqualTo("OSV Maven(2) npm(1)");
    Advisory one = b.advisories().get(0);
    assertThat(one.severity()).isEqualTo("HIGH");
    assertThat(one.primaryId()).isEqualTo("CVE-2026-0001");
    assertThat(b.advisories().get(1).severity()).isEqualTo("MEDIUM"); // CVSS 6.1
  }

  @Test
  void PyPI_는_PEP503_이름으로_맞추고_post_판은_정식_뒤() {
    String osv =
        """
        [{"id":"PYSEC-2","modified":"2026-11-28T00:00:00Z",
         "affected":[{"package":{"ecosystem":"PyPI","name":"PyYAML"},
           "ranges":[{"type":"ECOSYSTEM","events":[{"introduced":"0"},{"fixed":"5.4"}]}]}]}]
        """;
    VulnBundle b =
        new OsvImport(OsvImport.DEFAULT_ECOSYSTEMS, Set.of()).record(osv, "t").bundle("2026-12-04");
    assertThat(b.match("PyPI:pyyaml", "5.3.1"))
        .singleElement()
        .extracting(VulnMatch::fixed)
        .isEqualTo("5.4");
    assertThat(b.match("PyPI:py_yaml", "5.3.1")).isEmpty(); // 다른 이름
    assertThat(VulnBundle.packageKey("PyPI", "python_dateutil")).isEqualTo("pypi:python-dateutil");
    assertThat(VulnVersion.compare("5.4.post1", "5.4")).isPositive();
    assertThat(b.match("PyPI:pyyaml", "5.4.post1")).isEmpty();
  }

  @Test
  void 좌표와_버전으로_맞추고_고친_버전을_준다() {
    VulnBundle b = bundle();
    assertThat(b.match("Maven:org.ex:lib", "1.2.2"))
        .singleElement()
        .satisfies(
            m -> {
              assertThat(m.fixed()).isEqualTo("1.2.3");
              assertThat(m.exact()).isTrue();
            });
    assertThat(b.match("Maven:org.ex:lib", "1.2.3")).isEmpty();
    assertThat(b.match("Maven:org.ex:lib", "2.0.4"))
        .extracting(VulnMatch::fixed)
        .containsExactly("2.0.5");
    assertThat(b.match("Maven:org.ex:lib", "3.1")).extracting(VulnMatch::fixed).containsExactly("");
    assertThat(b.match("Maven:org.ex:lib", "3.1.1")).isEmpty();
    assertThat(b.match("Maven:org.other:lib", "1.0")).isEmpty();
    assertThat(b.match("Maven:org.ex:lib", "-")).isEmpty();
    // group 모르는 근거(jar 이름·ant)는 artifactId 로 추정
    assertThat(b.match("Maven::lib", "1.0"))
        .singleElement()
        .satisfies(m -> assertThat(m.exact()).isFalse());
    assertThat(b.match("npm:widget", "0.9.1")).hasSize(1);
    assertThat(b.match("npm:widget", "0.9.2")).isEmpty();
  }

  @Test
  void 통짜_spring_jar_는_품은_모듈_공지도_맞춘다() {
    String osv =
        """
        [{"id":"GHSA-c","modified":"2026-11-01T00:00:00Z","summary":"core",
          "affected":[{"package":{"ecosystem":"Maven","name":"org.springframework:spring-core"},
            "ranges":[{"type":"ECOSYSTEM","events":[{"introduced":"0"},{"fixed":"4.3.1"}]}]},
           {"package":{"ecosystem":"Maven","name":"org.springframework:spring-beans"},
            "ranges":[{"type":"ECOSYSTEM","events":[{"introduced":"0"},{"fixed":"4.3.1"}]}]}]},
         {"id":"GHSA-m","modified":"2026-11-01T00:00:00Z","summary":"mvc",
          "affected":[{"package":{"ecosystem":"Maven","name":"org.springframework:spring-webmvc"},
            "ranges":[{"type":"ECOSYSTEM","events":[{"introduced":"0"},{"fixed":"5.0"}]}]}]}]
        """;
    VulnBundle b =
        new OsvImport(OsvImport.DEFAULT_ECOSYSTEMS, Set.of()).record(osv, "t").bundle("x");
    // 2.5 통짜 jar: core·beans 공지를 한 번만(같은 id), webmvc 는 따로 jar 라 빼고
    assertThat(b.match("Maven:org.springframework:spring", "2.5.6"))
        .extracting(m -> m.advisory().id())
        .containsExactly("GHSA-c");
    assertThat(b.match("Maven::spring", "2.0.8"))
        .extracting(m -> m.advisory().id())
        .containsExactlyInAnyOrder("GHSA-c", "GHSA-m");
    assertThat(b.match("Maven:org.springframework:spring", "3.0.0")).isEmpty(); // 3.0 부터 통짜 없음
    // 시스템 것만 담을 때도 품은 모듈 공지를 담는다
    VulnBundle only =
        new OsvImport(OsvImport.DEFAULT_ECOSYSTEMS, Set.of("maven:org.springframework:spring"))
            .record(osv, "t")
            .bundle("x");
    assertThat(only.advisories())
        .extracting(Advisory::pkg)
        .contains("org.springframework:spring-core");
  }

  @Test
  void 텍스트와_gzip_왕복(@TempDir Path dir) throws IOException {
    VulnBundle b = bundle();
    for (String name : List.of("b.tsv", "b.tsv.gz")) {
      Path f = dir.resolve(name);
      b.writeTo(f);
      VulnBundle back = VulnBundle.load(f);
      assertThat(back.advisories()).isEqualTo(b.advisories());
      assertThat(back.asOf()).isEqualTo("2026-11-05");
      assertThat(back.write()).isEqualTo(b.write());
    }
  }

  @Test
  void 시스템_패키지만_담기() {
    VulnBundle b =
        new OsvImport(OsvImport.DEFAULT_ECOSYSTEMS, Set.of("maven::lib"))
            .record(OSV, "test")
            .bundle("2026-11-28");
    assertThat(b.advisories()).extracting(Advisory::pkg).containsOnly("org.ex:lib");
  }

  @Test
  void 형식이_다르면_거절() {
    assertThatThrownBy(
            () -> VulnBundle.parse("# format = other/9\nMaven\ta:b\tX\t\tLOW\t0..1\t\ts\n", "t"))
        .hasMessageContaining("sysmri-vuln/1");
    assertThatThrownBy(() -> VulnBundle.parse("Maven\ta:b\n", "t")).hasMessageContaining("칸이 모자란다");
  }
}
