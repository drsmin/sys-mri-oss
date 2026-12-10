package io.github.drsmin.sysmri.app.vuln;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-48(D-094): Spring Boot 부모·Gradle Boot 플러그인이 대신 정하는 버전. 버전 없는 스타터만 적힌 앱은 BOM 표 없이 CVE 0건이고, 가상
 * 사내 저장소로 만든 BOM 표({@code bom-bundle})를 {@code --boms} 로 실으면 스타터가 끌어오는
 * tomcat-embed-core·spring-beans 의 공지가 걸린다. test 범위 스타터가 끌어오는 junit, optional·exclusion 은 걸리지 않는다.
 */
class BomCliTest {

  private static final Path SAMPLE = Path.of("..", "benchmark", "bom-sample").normalize();
  private static final Path VULN = SAMPLE.resolve("sysmri-vuln-bom-sample.tsv");

  private static final String POM =
      """
      <project>
        <parent>
          <groupId>org.springframework.boot</groupId>
          <artifactId>spring-boot-starter-parent</artifactId>
          <version>2.2.2.RELEASE</version>
        </parent>
        <artifactId>virtual-app</artifactId>
        <dependencies>
          <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-web</artifactId>
          </dependency>
          <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
          </dependency>
          <!-- <dependency><groupId>junit</groupId><artifactId>junit</artifactId><version>4.12</version></dependency> -->
        </dependencies>
      </project>
      """;

  private static final String GRADLE =
      """
      plugins {
        id 'org.springframework.boot' version '2.2.2.RELEASE'
        id 'io.spring.dependency-management' version '1.0.8.RELEASE'
      }
      dependencies {
        implementation 'org.springframework.boot:spring-boot-starter-tomcat'
        testImplementation 'org.springframework.boot:spring-boot-starter-test'
      }
      """;

  private static Path app(Path dir) throws IOException {
    Path src = dir.resolve("app");
    Files.createDirectories(src.resolve("batch"));
    Files.writeString(src.resolve("pom.xml"), POM);
    Files.writeString(src.resolve("batch/build.gradle"), GRADLE);
    return src;
  }

  @Test
  void BOM_표로_버전_없는_스타터와_끌려온_라이브러리까지_CVE_에_맞춘다(@TempDir Path dir) throws IOException {
    Path src = app(dir);

    CliHarness before = CliHarness.withInput("");
    assertThat(before.run("vulns", "--src", src.toString(), "--vuln", VULN.toString()))
        .as(before.err())
        .isZero();
    assertThat(before.out()).startsWith("알려진 취약점 0건");

    Path table = dir.resolve("out/sysmri-bom.txt");
    CliHarness b = CliHarness.withInput("");
    assertThat(
            b.run(
                "bom-bundle",
                "--src",
                src.toString(),
                "--repo",
                SAMPLE.resolve("m2").toString(),
                "--out",
                table.toString(),
                "--built",
                "2026-11-30"))
        .as(b.err())
        .isZero();
    assertThat(b.out()).contains("BOM 2개").doesNotContain("못 받은 pom");
    String t = Files.readString(table);
    assertThat(t)
        .contains("# format = sysmri-bom/1")
        .contains(
            "manage\tMaven:org.springframework.boot:spring-boot-starter-parent\t2.2.2.RELEASE"
                + "\tMaven:org.springframework:spring-beans\t5.2.2.RELEASE")
        .contains(
            "manage\tMaven:org.springframework.boot:spring-boot-dependencies\t2.2.2.RELEASE"
                + "\tMaven:org.apache.tomcat.embed:tomcat-embed-core\t9.0.29")
        .contains(
            "pull\tMaven:org.springframework.boot:spring-boot-starter-parent\t2.2.2.RELEASE"
                + "\tMaven:org.springframework.boot:spring-boot-starter-web"
                + "\tMaven:org.apache.tomcat.embed:tomcat-embed-core\t9.0.29")
        .doesNotContain("tomcat-annotations-api")
        .doesNotContain("optional-extra")
        .doesNotContain("org.example.virtual:test-only")
        // 범위 없이 적혀도 부모 dependencyManagement 가 test 로 정하면 끌려오지 않는다(Maven 규칙, 실제 앱 시험의 mockito)
        .doesNotContain("managed-test-only");

    CliHarness after = CliHarness.withInput("");
    assertThat(
            after.run(
                "vulns",
                "--src",
                src.toString(),
                "--vuln",
                VULN.toString(),
                "--boms",
                table.toString()))
        .as(after.err())
        .isZero();
    assertThat(after.out())
        .contains(
            "CVE-2020-1938  Maven:org.apache.tomcat.embed:tomcat-embed-core 9.0.29 → 9.0.31 이상")
        .contains("CVE-2022-22965  Maven:org.springframework:spring-beans 5.2.2.RELEASE")
        .contains("pom.xml:")
        .contains("batch/build.gradle:")
        .doesNotContain("CVE-2020-15250");

    CliHarness stack = CliHarness.withInput("");
    assertThat(stack.run("stack", "--src", src.toString(), "--boms", table.toString()))
        .as(stack.err())
        .isZero();
    assertThat(stack.out()).contains("Spring Framework").contains("5.2.2.RELEASE");
  }

  @Test
  void 시스템_패키지만_거른_번들은_BOM_표가_없으면_경고하고_있으면_끌려온_라이브러리도_담는다(@TempDir Path dir) throws IOException {
    Path src = app(dir);
    Path table = dir.resolve("out/sysmri-bom.txt");
    CliHarness b = CliHarness.withInput("");
    assertThat(
            b.run(
                "bom-bundle",
                "--src",
                src.toString(),
                "--repo",
                SAMPLE.resolve("m2").toString(),
                "--out",
                table.toString()))
        .as(b.err())
        .isZero();

    // D-105: BOM 표 없이 거르면 끌려온 tomcat 공지가 빠지니 경고, --boms 를 주면 담긴다
    Path osv = dir.resolve("osv/GHSA-c9hw-wf7x-jp9j.json");
    Files.createDirectories(osv.getParent());
    Files.writeString(
        osv,
        """
        {"id": "GHSA-c9hw-wf7x-jp9j", "modified": "2026-01-01T00:00:00Z", "aliases": ["CVE-2020-1938"],
         "summary": "Ghostcat", "database_specific": {"severity": "CRITICAL"},
         "affected": [{"package": {"ecosystem": "Maven", "name": "org.apache.tomcat.embed:tomcat-embed-core"},
           "ranges": [{"type": "ECOSYSTEM", "events": [{"introduced": "9.0.0"}, {"fixed": "9.0.31"}]}]}]}
        """);
    Path bare = dir.resolve("out/bare.tsv");
    CliHarness noBom = CliHarness.withInput("");
    assertThat(
            noBom.run(
                "vuln-bundle",
                "--osv",
                osv.getParent().toString(),
                "--src",
                src.toString(),
                "--out",
                bare.toString()))
        .as(noBom.err())
        .isZero();
    assertThat(noBom.err()).contains("경고: 버전 모르는 Maven 의존성").contains("--boms");
    Path full = dir.resolve("out/full.tsv");
    CliHarness withBom = CliHarness.withInput("");
    assertThat(
            withBom.run(
                "vuln-bundle",
                "--osv",
                osv.getParent().toString(),
                "--src",
                src.toString(),
                "--boms",
                table.toString(),
                "--out",
                full.toString()))
        .as(withBom.err())
        .isZero();
    assertThat(withBom.err()).doesNotContain("경고");
    assertThat(Files.readString(full)).contains("tomcat-embed-core");
    assertThat(Files.readString(bare)).doesNotContain("tomcat-embed-core");
  }
}
