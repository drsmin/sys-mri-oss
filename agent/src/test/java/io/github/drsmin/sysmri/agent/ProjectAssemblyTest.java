package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 여러 거래 모으기(D-043)의 규칙: 공통 포트 판정·참조 바꾸기·정보 파일·HTTP 경로·설정 파일(D-041). */
class ProjectAssemblyTest {

  private static final ExternalPorts.Port NOTICE =
      new ExternalPorts.Port(
          "com.bank.common.notice.NoticeSender", List.of("send(String a, String b): void"), false);

  private static ProjectManifest manifest(String tx, String pkg, List<ExternalPorts.Port> ports) {
    return new ProjectManifest(tx, tx + " 거래", "com.bank.X#y", pkg, "3.4.5", "", "", ports);
  }

  private static SharedPorts.Module module(String tx, String pkg, String port, String service) {
    String dir = "src/main/java/" + pkg.replace('.', '/') + "/";
    Map<String, String> files = new LinkedHashMap<>();
    files.put(
        dir + "NoticeSender.java", "package " + pkg + ";\n\n/** " + tx + " 의 알림 포트 */\n" + port);
    files.put(dir + "Svc.java", "package " + pkg + ";\n\n" + service);
    files.put(
        dir + "web/Api.java",
        "package "
            + pkg
            + ".web;\n\nimport "
            + pkg
            + ".NoticeSender;\n\npublic class Api { NoticeSender n; }\n");
    return new SharedPorts.Module(manifest(tx, pkg, List.of(NOTICE)), files);
  }

  @Test
  void 원본이_같고_모양이_같은_포트는_공통_패키지_하나로_옮기고_참조를_고친다(@TempDir Path tmp) throws IOException {
    String port =
        "public interface NoticeSender {\n  void send(String acctNo, String message);\n}\n";
    String svc =
        "public class Svc {\n  private final NoticeSender n;\n  public Svc(NoticeSender n) { this.n = n; }\n}\n";
    SharedPorts.Module a = module("TR0201", "com.bank.modern.tr0201", port, svc);
    SharedPorts.Module b =
        module(
            "TR0301",
            "com.bank.modern.tr0301",
            port.replace("  void", "\n  // 다른 주석\n  void"),
            svc);

    SharedPorts.Result r = SharedPorts.merge(List.of(a, b), "com.bank.modern.port");

    assertThat(r.shared())
        .extracting(SharedPorts.Shared::fqcn)
        .containsExactly("com.bank.modern.port.NoticeSender");
    assertThat(r.moved()).containsExactly("TR0201", "TR0301");
    assertThat(a.files())
        .doesNotContainKey("src/main/java/com/bank/modern/tr0201/NoticeSender.java");
    assertThat(a.files().get("src/main/java/com/bank/modern/tr0201/Svc.java"))
        .contains("import com.bank.modern.port.NoticeSender;");
    assertThat(a.files().get("src/main/java/com/bank/modern/tr0201/web/Api.java"))
        .contains("import com.bank.modern.port.NoticeSender;")
        .doesNotContain("tr0201.NoticeSender");
    // 옮긴 결과가 실제로 컴파일된다
    Map<String, String> all = new LinkedHashMap<>(r.files());
    all.putAll(a.files());
    all.putAll(b.files());
    for (Map.Entry<String, String> e : all.entrySet()) {
      Path f = tmp.resolve("src").resolve(e.getKey());
      Files.createDirectories(f.getParent());
      Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
    }
    JavaBuild.Result built =
        JavaBuild.compile(
            JavaBuild.javaFiles(tmp.resolve("src")), List.of(), tmp.resolve("classes"), 21);
    assertThat(built.ok()).as(built.log()).isTrue();
  }

  @Test
  void 모양이_다르거나_거래_패키지_타입을_쓰는_포트는_거래마다_둔다() {
    String svc = "public class Svc { Svc(NoticeSender n) {} }\n";
    SharedPorts.Result differ =
        SharedPorts.merge(
            List.of(
                module("A", "x.a", "public interface NoticeSender { void send(String m); }", svc),
                module(
                    "B",
                    "x.b",
                    "public interface NoticeSender { void send(String m, int n); }",
                    svc)),
            "x.port");
    assertThat(differ.shared()).isEmpty();
    assertThat(differ.separate()).containsValue("거래마다 생성된 인터페이스 모양이 다르다");

    String usesLocal = "public interface NoticeSender { void send(Svc s); }";
    SharedPorts.Result local =
        SharedPorts.merge(
            List.of(module("A", "x.a", usesLocal, svc), module("B", "x.b", usesLocal, svc)),
            "x.port");
    assertThat(local.shared()).isEmpty();
    assertThat(local.separate().get(NOTICE.type())).contains("Svc");
  }

  @Test
  void 공통_상위_패키지와_겹치는_패키지를_가린다() {
    assertThat(
            ProjectAssembly.commonPrefix(
                List.of("com.bank.modern.ac0101", "com.bank.modern.tr0201")))
        .isEqualTo("com.bank.modern");
    SharedPorts.Module a =
        new SharedPorts.Module(manifest("A", "com.bank.modern.a", List.of()), Map.of());
    SharedPorts.Module nested =
        new SharedPorts.Module(manifest("B", "com.bank.modern.a.b", List.of()), Map.of());
    SharedPorts.Module other =
        new SharedPorts.Module(manifest("C", "org.other.c", List.of()), Map.of());
    assertThatThrownBy(() -> ProjectAssembly.check(List.of(a, nested), null))
        .hasMessageContaining("겹친다");
    assertThatThrownBy(() -> ProjectAssembly.check(List.of(a, other), null))
        .hasMessageContaining("공통 상위가 없다");
    SharedPorts.Module sibling =
        new SharedPorts.Module(manifest("E", "com.other.e", List.of()), Map.of());
    assertThat(ProjectAssembly.check(List.of(a, sibling), null)).isEqualTo("com");
    assertThatThrownBy(() -> ProjectAssembly.check(List.of(a, sibling), "com.bank"))
        .hasMessageContaining("상위가 아니다");
    SharedPorts.Module oldBoot =
        new SharedPorts.Module(
            new ProjectManifest("D", "", "", "com.bank.modern.d", "3.3.0", "", "", List.of()),
            Map.of());
    assertThatThrownBy(() -> ProjectAssembly.check(List.of(a, oldBoot), null))
        .hasMessageContaining("3.3.0");
    assertThat(ProjectAssembly.className("bank-modern")).isEqualTo("BankModern");
    assertThat(ProjectAssembly.className("9x")).isEqualTo("Modern9x");
  }

  @Test
  void 정보_파일은_한글과_포트_메서드를_그대로_되읽는다() {
    ProjectManifest m =
        new ProjectManifest(
            "BNKACC0102",
            "계좌 개설 = 신규",
            "com.bank.A#open",
            "com.bank.modern.bnkacc0102",
            "3.4.5",
            "x.T",
            "src/main/java/A.java",
            List.of(
                new ExternalPorts.Port(
                    "com.bank.R",
                    List.of("verify(String a, int b): String", "ping(): void"),
                    true)));
    assertThat(ProjectManifest.parse(m.text())).isEqualTo(m);
    assertThat(m.text()).contains("name=계좌 개설 = 신규");
  }

  @Test
  void 컨트롤러의_HTTP_경로를_클래스_접두어와_함께_읽는다() {
    String src =
        """
        package x;
        /** 이 class 설명 */
        @RestController
        @RequestMapping("/api/v1")
        public class C {
          @GetMapping("/accounts") Object a() { return null; }
          @PostMapping(value = "/accounts/") Object b() { return null; }
          @DeleteMapping Object c() { return null; }
        }
        """;
    assertThat(HttpRoutes.of(src))
        .containsExactly("GET /api/v1/accounts", "POST /api/v1/accounts", "DELETE /api/v1");
    assertThat(HttpRoutes.of("class NotController { @GetMapping(\"/x\") void a() {} }")).isEmpty();
  }

  @Test
  void 설정_파일은_port와_legacy_키만_받고_스키마_옆에서_찾는다(@TempDir Path tmp) throws IOException {
    Path f = tmp.resolve(AgentSettings.FILE_NAME);
    Files.writeString(
        f,
        "port.FeePolicy = logic\nport.com.x.Gw=port\nlegacy.notice.sender=sms\n",
        StandardCharsets.UTF_8);
    AgentSettings s = AgentSettings.load(f);
    assertThat(s.ports()).containsEntry("FeePolicy", false).containsEntry("com.x.Gw", true);
    assertThat(s.legacyWith(Map.of("notice.sender", "push", "a", "b")))
        .containsEntry("notice.sender", "push")
        .containsEntry("a", "b");
    assertThat(AgentSettings.resolve(null, tmp.resolve("schema.sql")).file()).isEqualTo(f);
    assertThat(AgentSettings.resolve(null, tmp.resolve("none/schema.sql")))
        .isEqualTo(AgentSettings.NONE);

    Files.writeString(f, "ports.FeePolicy=logic\n", StandardCharsets.UTF_8);
    assertThatThrownBy(() -> AgentSettings.load(f)).hasMessageContaining("모르는 키");
    Files.writeString(f, "port.FeePolicy=yes\n", StandardCharsets.UTF_8);
    assertThatThrownBy(() -> AgentSettings.load(f)).hasMessageContaining("port 또는 logic");
  }

  @Test
  void 통과_전_시도나_정보_파일이_없는_폴더는_모으지_않는다(@TempDir Path tmp) throws IOException {
    Files.createDirectories(tmp.resolve("out/attempt-1/generated"));
    assertThatThrownBy(() -> ProjectAssembly.generated(tmp.resolve("out")))
        .hasMessageContaining(ProjectManifest.FILE_NAME);
    Path ok = tmp.resolve("out/attempt-2/generated");
    Files.createDirectories(ok);
    Files.writeString(
        ok.resolve(ProjectManifest.FILE_NAME), manifest("A", "x.a", List.of()).text());
    assertThat(ProjectAssembly.generated(tmp.resolve("out"))).isEqualTo(ok);
    assertThat(Optional.of(ok)).isPresent();
  }

  @Test
  void 거래_하나뿐인_프로젝트의_호환_입구는_모을_때_빼고_고쳤으면_거절한다() {
    String pkg = "com.bank.modern.ac0101";
    String path = LegacyCompat.classPath(pkg, LegacyCompat.GATEWAY);
    assertThat(ProjectAssembly.singleCompat(path, LegacyCompat.gateway(pkg), pkg)).isTrue();
    assertThat(
            ProjectAssembly.singleCompat(
                "src/main/java/com/bank/modern/ac0101/AccountService.java", "x", pkg))
        .isFalse();
    assertThatThrownBy(
            () -> ProjectAssembly.singleCompat(path, LegacyCompat.gateway(pkg) + "// 고침\n", pkg))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("입구가 둘");
  }

  @Test
  void 거래마다_옮긴_풀_설정이_다르면_기본값과_검토를_남긴다(@TempDir Path tmp) throws IOException {
    List<Path> from = new java.util.ArrayList<>();
    List<SharedPorts.Module> modules = new java.util.ArrayList<>();
    for (String tx : List.of("AC0101", "TR0201", "TR0301")) {
      Path g = tmp.resolve(tx);
      Files.createDirectories(g.resolve("src/main/resources"));
      Files.writeString(g.resolve(ProjectManifest.FILE_NAME), "tx=" + tx + "\n");
      LegacyPool.Mapping m =
          new LegacyPool.Mapping(
              "x.xml 빈 dataSource",
              Map.of(
                  "maximum-pool-size",
                  new LegacyPool.Line(
                      "maximum-pool-size", tx.equals("TR0301") ? "5" : "20", "maxActive")),
              List.of(),
              List.of());
      Files.writeString(g.resolve(ProjectBuild.PROD_CONFIG), ProjectBuild.prodConfig(m));
      from.add(g);
      modules.add(new SharedPorts.Module(manifest(tx, "com.bank.modern.x", List.of()), Map.of()));
    }

    assertThat(ProjectAssembly.prodConfig(from.subList(0, 2), modules.subList(0, 2)))
        .contains("hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:20}");
    assertThat(ProjectAssembly.prodConfig(from, modules))
        .contains(
            "hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:10}",
            "# 검토",
            "거래마다 원본 풀 설정이 다르다(AC0101·TR0201, TR0301)");
  }

  @Test
  void 거래마다_같은_JNDI_자원_틀이면_모은_프로젝트에도_둔다(@TempDir Path tmp) throws IOException {
    LegacyJndi.Plan plan =
        new LegacyJndi.Plan(
            new LegacyJndi.Choice(
                "java:comp/env/jdbc/bankDS", "x.xml jee:jndi-lookup dataSource", "jdbc/bankDS"),
            LegacyPool.Mapping.none(""));
    List<Path> from = new java.util.ArrayList<>();
    for (String tx : List.of("AC0101", "TR0201")) {
      Path g = tmp.resolve(tx);
      Files.createDirectories(g.resolve("src/main/webapp/META-INF"));
      Files.writeString(g.resolve(ProjectManifest.FILE_NAME), "tx=" + tx + "\n");
      Files.writeString(g.resolve(LegacyJndi.CONTEXT_XML), LegacyJndi.contextXml(plan));
      from.add(g);
    }
    String prod = ProjectBuild.prodConfig(plan);

    assertThat(ProjectAssembly.contextXml(from, prod)).contains("name=\"jdbc/bankDS\"");
    // 운영 설정이 JNDI 를 안 켰으면(거래마다 달라 기본값) 자원 틀도 두지 않는다
    assertThat(ProjectAssembly.contextXml(from, ProjectBuild.prodConfig())).isNull();
    Files.delete(from.get(1).resolve(LegacyJndi.CONTEXT_XML));
    assertThat(ProjectAssembly.contextXml(from, prod)).isNull();
  }
}
