package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectBuildTest {

  private static TransactionSlice slice() {
    return new TransactionSlice(
        "jsp:/x.jsp",
        "계좌 <조회>",
        "P01",
        new Boundary(Boundary.Kind.TX, "AC0101", null),
        List.of(),
        "com.bank.account.service.impl.AccountServiceImpl",
        "getAccountList",
        "AccountServiceImpl.java",
        List.of(),
        List.of(),
        Path.of("."),
        Path.of("schema.sql"),
        List.of(),
        List.of());
  }

  @Test
  void 검증에_쓴_클래스패스에서_스프링_부트_버전을_읽는다() {
    assertThat(
            ProjectBuild.bootVersion(
                List.of(
                    Path.of("/m2/spring-boot-starter-web-3.4.5.jar"),
                    Path.of("/m2/spring-boot-autoconfigure-3.4.5.jar"),
                    Path.of("/m2/spring-boot-3.4.5.jar"))))
        .isEqualTo("3.4.5");
    assertThat(ProjectBuild.bootVersion(List.of(Path.of("/m2/h2.jar"))))
        .isEqualTo(ProjectBuild.DEFAULT_BOOT);
  }

  @Test
  void 생성기가_쓴_빌드_파일은_바꾸고_실행_클래스가_있으면_더하지_않는다(@TempDir Path p) throws IOException {
    Files.writeString(p.resolve("build.gradle.kts"), "plugins {}");
    Path app = p.resolve("src/main/java/com/bank/modern/ac0101/App.java");
    Files.createDirectories(app.getParent());
    Files.writeString(
        app, "package com.bank.modern.ac0101;\n@SpringBootApplication\nclass App {}\n");
    ExternalPorts.Port port =
        new ExternalPorts.Port(
            "com.bank.common.realname.RealNameVerifier",
            List.of("verify(String custNo): String"),
            true);

    ProjectBuild.Written w =
        ProjectBuild.write(
            p,
            slice(),
            "com.bank.modern.ac0101",
            List.of(port),
            List.of(Path.of("spring-boot-3.4.5.jar")),
            Optional.of("x.Ac0101CharacterizationTest"));

    assertThat(w.replaced()).containsExactly("build.gradle.kts");
    assertThat(p.resolve("build.gradle.kts")).doesNotExist();
    assertThat(w.files())
        .containsExactly(
            "pom.xml",
            "src/main/java/com/bank/modern/ac0101/ServletInitializer.java",
            ProjectBuild.PROD_CONFIG,
            "README.md",
            ProjectManifest.FILE_NAME);
    // 외부 WAS 진입(D-056): 생성기가 쓴 실행 클래스를 가리킨다
    assertThat(p.resolve("src/main/java/com/bank/modern/ac0101/ServletInitializer.java"))
        .content(StandardCharsets.UTF_8)
        .contains("extends SpringBootServletInitializer", "b.sources(App.class)");
    assertThat(p.resolve(ProjectBuild.PROD_CONFIG))
        .content(StandardCharsets.UTF_8)
        .contains("${SYSMRI_DB_PASSWORD}", "#spring.datasource.jndi-name=")
        .doesNotContain("password=bank");
    assertThat(ProjectManifest.read(p).orElseThrow().ports()).containsExactly(port);
    assertThat(p.resolve("pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "<groupId>com.bank.modern</groupId>",
            "<artifactId>ac0101</artifactId>",
            "<version>3.4.5</version>",
            // XML 주석·본문에 든 꺾쇠는 이스케이프한다
            "계좌 &lt;조회&gt;");
    assertThat(p.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "x.Ac0101CharacterizationTest",
            "`RealNameVerifier`",
            "`verify(String custNo): String`");
  }

  @Test
  void 생성_코드에_운영_설정이_이미_있으면_틀을_쓰지_않는다(@TempDir Path p) throws IOException {
    Path res = p.resolve("src/main/resources");
    Files.createDirectories(res);
    Files.writeString(res.resolve("application-prod.yml"), "spring: {}\n");
    ProjectBuild.Written w =
        ProjectBuild.write(
            p, slice(), "com.bank.modern.ac0101", List.of(), List.of(), Optional.empty());
    assertThat(w.files()).doesNotContain(ProjectBuild.PROD_CONFIG);
    assertThat(p.resolve("pom.xml")).content(StandardCharsets.UTF_8).contains("<id>oracle</id>");
    assertThat(ProjectManifest.read(p).orElseThrow().application())
        .isEqualTo("src/main/java/com/bank/modern/ac0101/Ac0101Application.java");
  }
}
