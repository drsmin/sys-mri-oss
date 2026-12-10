package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.List;
import org.junit.jupiter.api.Test;

/** D-094: BOM 이 버전을 정하는 의존성을 빠뜨리지 않고 읽는다 — 주석 처리한 의존성 · 범위 · Gradle 버전 없는 좌표·Boot 플러그인·변수 버전. */
class BuildStackBomTest {

  private static List<StackFact> scan(String path, String content) {
    return StackScanner.scan(new SourceFile(path, content));
  }

  @Test
  void pom_주석_속_의존성은_세지_않고_범위를_남긴다() {
    String pom =
        """
        <project>
          <dependencies>
            <dependency>
              <groupId>org.springframework.boot</groupId>
              <artifactId>spring-boot-starter-web</artifactId>
            </dependency>
            <!-- <dependency><groupId>javax.servlet</groupId><artifactId>jstl</artifactId></dependency> -->
            <dependency>
              <groupId>org.springframework.boot</groupId>
              <artifactId>spring-boot-starter-test</artifactId>
              <scope>test</scope>
            </dependency>
          </dependencies>
        </project>
        """;
    List<StackFact> f = scan("pom.xml", pom);
    assertThat(f).extracting(StackFact::coord).noneMatch(c -> c.contains("jstl"));
    assertThat(f)
        .extracting(StackFact::coord, StackFact::version, StackFact::scope, StackFact::line)
        .containsExactly(
            tuple("Maven:org.springframework.boot:spring-boot-starter-web", "-", "", 5),
            tuple("Maven:org.springframework.boot:spring-boot-starter-test", "-", "test", 10));
    assertThat(f.get(1).toNode().attributes()).containsEntry("stack.scope", "test");
  }

  @Test
  void Gradle_버전_없는_좌표_Boot_플러그인_변수_버전을_읽는다() {
    String gradle =
        """
        plugins {
          id 'org.springframework.boot' version '2.2.2.RELEASE'
        }
        ext {
          cloudVersion = 'Hoxton.SR1'
        }
        dependencies {
          implementation 'org.springframework.boot:spring-boot-starter-web'
          testImplementation("org.springframework.boot:spring-boot-starter-test")
          implementation platform("org.springframework.cloud:spring-cloud-dependencies:${cloudVersion}")
          compileOnly 'org.projectlombok:lombok:1.18.10'
        }
        """;
    assertThat(scan("build.gradle", gradle))
        .extracting(StackFact::coord, StackFact::version, StackFact::scope, StackFact::line)
        .containsExactlyInAnyOrder(
            tuple(
                "Maven:org.springframework.boot:spring-boot-gradle-plugin", "2.2.2.RELEASE", "", 2),
            tuple("Maven:org.springframework.boot:spring-boot-starter-web", "-", "", 8),
            tuple("Maven:org.springframework.boot:spring-boot-starter-test", "-", "test", 9),
            tuple("Maven:org.springframework.cloud:spring-cloud-dependencies", "Hoxton.SR1", "", 5),
            tuple("Maven:org.projectlombok:lombok", "1.18.10", "provided", 11));
  }

  @Test
  void Gradle_버전_카탈로그_좌표와_버전_ref_를_읽는다() {
    // D-134: gradle/libs.versions.toml. version.ref 면 [versions] 줄이 근거, 버전 없는 좌표는 BOM 이 채운다.
    String toml =
        """
        [versions]
        spring-boot = "3.4.5"
        jsqlparser = "5.1"

        [libraries]
        spring-boot-bom = { module = "org.springframework.boot:spring-boot-dependencies", version.ref = "spring-boot" }
        starter-web = { module = "org.springframework.boot:spring-boot-starter-web" }
        jsqlparser = { group = "com.github.jsqlparser", name = "jsqlparser", version.ref = "jsqlparser" }
        h2 = "com.h2database:h2:2.3.232"
        guava = { module = "com.google.guava:guava", version = "33.0.0-jre" }

        [plugins]
        spotless = { id = "com.diffplug.spotless", version = "7.0.2" }
        """;
    assertThat(JavaSourceKind.of("libs.versions.toml")).isEqualTo(JavaSourceKind.STACK);
    assertThat(scan("gradle/libs.versions.toml", toml))
        .filteredOn(f -> !f.coord().isEmpty())
        .extracting(StackFact::coord, StackFact::version, StackFact::line)
        .containsExactlyInAnyOrder(
            tuple("Maven:org.springframework.boot:spring-boot-dependencies", "3.4.5", 2),
            tuple("Maven:org.springframework.boot:spring-boot-starter-web", "-", 7),
            tuple("Maven:com.github.jsqlparser:jsqlparser", "5.1", 3),
            tuple("Maven:com.h2database:h2", "2.3.232", 9),
            tuple("Maven:com.google.guava:guava", "33.0.0-jre", 10));
  }
}
