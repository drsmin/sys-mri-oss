package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 여러 거래를 한 프로젝트로(D-043)·시스템 공통 설정 파일(D-041)·운영 datasource 틀(D-042)을 벤치마크에서 끝까지. 계좌
 * 조회(AC0101)·이체(TR0201) 녹화를 통과시킨 뒤, 이체를 다른 패키지로 복제한 거래(TR0201B — 같은 원본 알림 포트를 쓰는 둘째 거래 흉내)까지 셋을
 * 모은다. 알림 포트는 공통 패키지 인터페이스 하나가 되고, 모은 프로젝트에서 거래 셋의 JUnit 특성 테스트가 모두 통과한다.
 */
class ProjectAssemblyBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String ACCOUNT_LIST = "jsp:/WEB-INF/jsp/account/accountList.jsp";
  private static final String TRANSFER = "ria:/screens/TR/TR0201.xml";

  private static ModernizationAgent agent;

  @BeforeAll
  static void load() throws IOException {
    agent = TransferWriteTxBenchmarkTest.agent(BENCH);
  }

  private static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  private static AgentOptions options(
      String entry, String tx, Path out, Map<String, String> props, AgentSettings settings) {
    return new AgentOptions(
        entry,
        out,
        cp("sysmri.legacy.cp"),
        cp("sysmri.target.cp"),
        null,
        null,
        3,
        tx,
        null,
        props,
        List.of(),
        List.of(),
        Map.of(),
        List.of(),
        settings);
  }

  @Test
  void 통과한_거래_셋을_모으면_같은_알림_포트는_하나가_되고_거래별_특성_테스트가_모두_통과한다(@TempDir Path tmp) throws Exception {
    AgentReport ac =
        agent.run(
            options(ACCOUNT_LIST, null, tmp.resolve("ac0101"), Map.of(), null),
            new DirectoryGenerator(Path.of("src/test/resources/replay/ac0101")));
    AgentReport tr =
        agent.run(
            options(
                TRANSFER,
                "TR0201",
                tmp.resolve("tr0201"),
                Map.of("notice.sender", "smsNoticeSender"),
                null),
            new DirectoryGenerator(Path.of("src/test/resources/replay/tr0201")));
    assertThat(ac.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(tr.status()).isEqualTo(AgentReport.Status.PASSED);
    Path trGen = tmp.resolve("tr0201/attempt-" + tr.attempts().size() + "/generated");
    assertThat(trGen.resolve(ProjectManifest.FILE_NAME))
        .content(StandardCharsets.UTF_8)
        .contains(
            "tx=TR0201",
            "ports=com.bank.common.notice.NoticeSender",
            "test=com.bank.modern.tr0201.");
    // 운영 datasource 틀(D-042): prod 프로필 전용, 값은 환경 변수
    assertThat(trGen.resolve(ProjectBuild.PROD_CONFIG))
        .content(StandardCharsets.UTF_8)
        .contains("spring.datasource.url=${SYSMRI_DB_URL}", "spring.sql.init.mode=never")
        // 원본 bank-core dbcp maxActive=${jdbc.maxActive}(=20)·validationQuery 를 옮긴다(D-065)
        .contains(
            "spring.datasource.hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:20}",
            "spring.datasource.hikari.connection-test-query=SELECT 1 FROM DUAL");
    assertThat(trGen.resolve("pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains("<id>oracle</id>", "ojdbc11");
    Path twin = clone(trGen, tmp.resolve("tr0201b"));

    Path app = tmp.resolve("app");
    ProjectAssembly.Result r =
        ProjectAssembly.assemble(
            List.of(tmp.resolve("ac0101"), tmp.resolve("tr0201"), twin), app, "bank-modern", null);
    // 거래마다 옮긴 풀 설정이 같으니 그대로 하나(D-065)
    assertThat(app.resolve(ProjectBuild.PROD_CONFIG))
        .content(StandardCharsets.UTF_8)
        .isEqualTo(Files.readString(trGen.resolve(ProjectBuild.PROD_CONFIG)));

    assertAssembled(r, app);

    // 모은 프로젝트를 한 번에 컴파일하고 거래 셋의 특성 테스트를 각각 돌린다(mvn test 와 같은 일, Maven 없이)
    Path classes = tmp.resolve("classes");
    JavaBuild.Result built =
        JavaBuild.compile(
            JavaBuild.javaFiles(app.resolve("src/main/java")), cp("sysmri.target.cp"), classes, 21);
    assertThat(built.ok()).as(built.log()).isTrue();
    assertBusinessErrors(classes);
    assertLegacyCompat(app, classes, tmp.resolve("ac0101/legacy/classes"));
    // mvn test 처럼 거래 셋의 테스트를 한 JVM 에서 — 같은 메모리 DB 이름을 쓰면 여기서 걸린다
    List<String> tests =
        List.of(
            "com.bank.modern.ac0101.characterization.Ac0101CharacterizationTest",
            "com.bank.modern.tr0201.characterization.Tr0201CharacterizationTest",
            "com.bank.modern.tr0201b.characterization.Tr0201CharacterizationTest");
    int total = 0;
    for (String test : tests) {
      total += cases(app, test);
    }
    CharacterizationTests.Result t =
        CharacterizationTests.run(
            new CharacterizationTests.Written(app, String.join(",", tests), List.of(), total),
            classes,
            cp("sysmri.target.cp"),
            cp("sysmri.junit.cp"),
            tmp.resolve("junit"));
    assertThat(t.passed()).as(Files.readString(t.log(), StandardCharsets.UTF_8)).isTrue();
    assertThat(t.succeeded()).isEqualTo(total).isGreaterThan(40);
  }

  /**
   * 실행 클래스 안 업무 오류 응답(D-046): 오류 코드가 있는 이체 예외는 422 + errCode·errMsg, 코드 없는 예외는 그대로 던진다(500). 운영 기동
   * 확인에서 실명 불일치가 코드 없이 500 으로 나가던 것.
   */
  private static void assertBusinessErrors(Path classes) throws Exception {
    List<java.net.URL> urls = new ArrayList<>();
    urls.add(classes.toUri().toURL());
    for (Path p : cp("sysmri.target.cp")) {
      urls.add(p.toUri().toURL());
    }
    try (java.net.URLClassLoader cl =
        new java.net.URLClassLoader(
            urls.toArray(java.net.URL[]::new), ClassLoader.getPlatformClassLoader())) {
      Class<?> advice = cl.loadClass("com.bank.modern.BankModernApplication$TxErrors");
      Object handler = advice.getDeclaredConstructor().newInstance();
      java.lang.reflect.Method business = advice.getMethod("business", RuntimeException.class);
      // 이체와 복제가 똑같이 가진 업무 예외는 공통 타입 하나로 합쳐졌다(D-061)
      Class<?> ex = cl.loadClass("com.bank.modern.common.TransferException");
      Object biz = null;
      for (java.lang.reflect.Constructor<?> c : ex.getConstructors()) {
        if (c.getParameterCount() == 2) {
          biz = c.newInstance("E2001", "잔액이 부족합니다");
        }
      }
      assertThat(biz).as("TransferException(code, message)").isNotNull();
      Object rsp = business.invoke(handler, biz);
      Object status = rsp.getClass().getMethod("getStatusCode").invoke(rsp);
      assertThat(status.getClass().getMethod("value").invoke(status)).isEqualTo(422);
      assertThat(rsp.getClass().getMethod("getBody").invoke(rsp))
          .isEqualTo(Map.of("errCode", "E2001", "errMsg", "잔액이 부족합니다"));
      assertThatThrownBy(() -> business.invoke(handler, new IllegalStateException("x")))
          .hasRootCauseInstanceOf(IllegalStateException.class);
    }
  }

  /**
   * 옛 채널 호환 입구(D-048): 새 계좌 조회 결과(record 리스트)를 원본 응답 모양대로 바꾸면 원본 VO 쌍둥이 리스트가 되고, 그 직렬화 바이트를 원본
   * {@code AccountVO}(원본 그대로 컴파일한 클래스 — 옛 채널의 공유 jar)로 읽을 수 있다. 끝까지(옛 채널 화면·/tx.do·DB) 는
   * docs/verification/compat-tx/.
   */
  private static void assertLegacyCompat(Path app, Path classes, Path legacyClasses)
      throws Exception {
    assertThat(app.resolve(LegacyCompat.gatewayPath("com.bank.modern")))
        .content(StandardCharsets.UTF_8)
        .contains("package com.bank.modern.compat;", "@PostMapping(\"/tx.do\")");
    assertThat(app.resolve(LegacyCompat.DIR + "AC0101.json"))
        .content(StandardCharsets.UTF_8)
        .contains("\"type\":\"com.bank.account.vo.AccountVO\"", "\"method\":\"getAccountList\"");
    assertThat(app.resolve(LegacyCompat.DIR + "TR0201.json"))
        .content(StandardCharsets.UTF_8)
        .contains("\"trnSeq\":{\"kind\":\"value\",\"type\":\"java.lang.Long\"}");
    assertThat(app.resolve("src/main/java/com/bank/account/vo/AccountVO.java"))
        .content(StandardCharsets.UTF_8)
        .contains("serialVersionUID = 1L", "private long balance;");
    assertThat(app.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains("옛 채널 호환 입구", "받는 거래코드: AC0101, TR0201, TR0201B");
    List<java.net.URL> urls = new ArrayList<>();
    urls.add(classes.toUri().toURL());
    urls.add(app.resolve("src/main/resources").toUri().toURL());
    for (Path p : cp("sysmri.target.cp")) {
      urls.add(p.toUri().toURL());
    }
    byte[] bytes;
    try (java.net.URLClassLoader cl =
        new java.net.URLClassLoader(
            urls.toArray(java.net.URL[]::new), ClassLoader.getPlatformClassLoader())) {
      Class<?> gw = cl.loadClass("com.bank.modern.compat.LegacyTxGateway");
      Object gateway =
          gw.getConstructor(
                  cl.loadClass("org.springframework.context.ApplicationContext"), String.class)
              .newInstance(null, "");
      @SuppressWarnings("unchecked")
      java.util.Set<String> codes = (java.util.Set<String>) gw.getMethod("codes").invoke(gateway);
      assertThat(codes).containsExactly("AC0101", "TR0201", "TR0201B");
      Class<?> summary = cl.loadClass("com.bank.modern.ac0101.AccountSummary");
      Object row =
          summary.getDeclaredConstructors()[0].newInstance(
              "11000000000001", "C000000001", "김가상", "급여통장", 320000L, "01", "20200101");
      Object routes = field(gateway, "routes");
      Object shape =
          ((Map<?, ?>) routes)
              .get("AC0101")
              .getClass()
              .getMethod("get", String.class)
              .invoke(((Map<?, ?>) routes).get("AC0101"), "data");
      Object helper = field(gateway, "wire");
      java.lang.reflect.Method wire =
          helper
              .getClass()
              .getMethod(
                  "wire",
                  Object.class,
                  cl.loadClass("com.fasterxml.jackson.databind.JsonNode"),
                  int.class);
      Object out = wire.invoke(helper, List.of(row), shape, 0);
      assertThat(out).isInstanceOf(ArrayList.class);
      assertThat(((List<?>) out).get(0).getClass().getName())
          .isEqualTo("com.bank.account.vo.AccountVO");
      java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
      try (java.io.ObjectOutputStream o = new java.io.ObjectOutputStream(b)) {
        o.writeObject(new java.util.HashMap<>(Map.of("errCode", "0000", "data", out)));
      }
      bytes = b.toByteArray();
    }
    assertReadByLegacy(bytes, legacyClasses);
  }

  /** 옛 채널 쪽: 원본 AccountVO 로 읽는다(직렬 버전·필드가 다르면 InvalidClassException). */
  private static void assertReadByLegacy(byte[] bytes, Path legacyClasses) throws Exception {
    try (java.net.URLClassLoader legacy =
            new java.net.URLClassLoader(
                new java.net.URL[] {legacyClasses.toUri().toURL()},
                ClassLoader.getPlatformClassLoader());
        java.io.ObjectInputStream in =
            new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes)) {
              @Override
              protected Class<?> resolveClass(java.io.ObjectStreamClass d)
                  throws IOException, ClassNotFoundException {
                return Class.forName(d.getName(), false, legacy);
              }
            }) {
      Map<?, ?> rsp = (Map<?, ?>) in.readObject();
      Object vo = ((List<?>) rsp.get("data")).get(0);
      assertThat(vo.getClass().getClassLoader()).isSameAs(legacy);
      assertThat(vo.getClass().getMethod("getBalance").invoke(vo)).isEqualTo(320000L);
      assertThat(vo.getClass().getMethod("getAcctNm").invoke(vo)).isEqualTo("급여통장");
    }
  }

  private static Object field(Object target, String name) throws ReflectiveOperationException {
    java.lang.reflect.Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(target);
  }

  /** 모은 프로젝트의 모양: 공통 포트·실행 클래스 하나·pom·README·기대값의 포트 패키지. */
  private static void assertAssembled(ProjectAssembly.Result r, Path app) {
    assertThat(r.basePackage()).isEqualTo("com.bank.modern");
    assertThat(r.modules()).containsExactly("AC0101", "TR0201", "TR0201B");
    assertThat(r.shared())
        .containsExactly("com.bank.common.notice.NoticeSender → com.bank.modern.port.NoticeSender");
    assertThat(app.resolve("src/main/java/com/bank/modern/port/NoticeSender.java"))
        .content(StandardCharsets.UTF_8)
        .contains("package com.bank.modern.port;", "public interface NoticeSender");
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201/NoticeSender.java"))
        .doesNotExist();
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201/TransferService.java"))
        .content(StandardCharsets.UTF_8)
        .contains("import com.bank.modern.port.NoticeSender;");
    // 거래마다 있던 실행 클래스는 빼고 공통 상위 패키지에 하나(빈 이름 FQCN)
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201/Tr0201Application.java"))
        .doesNotExist();
    assertThat(app.resolve("src/main/java/com/bank/modern/BankModernApplication.java"))
        .content(StandardCharsets.UTF_8)
        .contains("FullyQualifiedAnnotationBeanNameGenerator");
    assertThat(app.resolve("pom.xml"))
        .content(StandardCharsets.UTF_8)
        .contains("<artifactId>bank-modern</artifactId>", "<groupId>com.bank.modern</groupId>");
    assertThat(app.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains("`com.bank.modern.port.NoticeSender`", "TR0201, TR0201B 공통", "## 운영 설정");
    assertThat(app.resolve("src/test/resources/sysmri/tr0201/characterization.json"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "\"portsPackage\": \"com.bank.modern.port\",\n  \"commonPackage\": \"com.bank.modern.common\"");
    // 이체와 복제가 똑같이 가진 DAO·VO·예외는 공통 타입 하나로(D-061), 서비스·컨트롤러는 거래마다
    assertThat(r.common())
        .containsExactly(
            "com.bank.modern.common.TransferException ← TR0201, TR0201B",
            "com.bank.modern.common.TransferRepository ← TR0201, TR0201B",
            "com.bank.modern.common.TransferRequest ← TR0201, TR0201B",
            "com.bank.modern.common.TransferResult ← TR0201, TR0201B");
    assertThat(r.commonSeparate()).isEmpty();
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201b/TransferRepository.java"))
        .doesNotExist();
    assertThat(app.resolve("src/main/java/com/bank/modern/common/TransferRepository.java"))
        .content(StandardCharsets.UTF_8)
        .startsWith(SharedTypes.HEADER)
        .contains("package com.bank.modern.common;", "@Repository");
    assertThat(app.resolve("src/main/java/com/bank/modern/tr0201b/TransferService.java"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "import com.bank.modern.common.TransferRepository;",
            "import com.bank.modern.port.NoticeSender;");
    assertThat(app.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "## 공통 타입 `com.bank.modern.common`",
            "`com.bank.modern.common.TransferRepository` — 거래 TR0201, TR0201B");
    assertThat(app.resolve(ProjectState.FILE))
        .content(StandardCharsets.UTF_8)
        .contains("common.com.bank.modern.common.TransferRepository=TR0201,TR0201B");
    // 거래 테스트마다 실리던 지원 파일 다섯은 공통 테스트 패키지 하나로(D-064), 테스트 클래스는 제자리에서 import
    assertThat(r.kit()).containsExactly("AC0101", "TR0201", "TR0201B");
    assertThat(r.kitSeparate()).isEmpty();
    for (String k : CharacterizationTests.SUPPORT) {
      assertThat(app.resolve("src/test/java/com/bank/modern/characterization/" + k + ".java"))
          .content(StandardCharsets.UTF_8)
          .isEqualTo(CharacterizationTests.support(k, "com.bank.modern.characterization"));
      assertThat(
              app.resolve("src/test/java/com/bank/modern/ac0101/characterization/" + k + ".java"))
          .doesNotExist();
    }
    assertThat(
            app.resolve(
                "src/test/java/com/bank/modern/tr0201b/characterization/Tr0201CharacterizationTest.java"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "import com.bank.modern.characterization.Canonical;",
            "import com.bank.modern.characterization.TargetTxProbe;");
    assertThat(app.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains("## 테스트 지원 파일 `com.bank.modern.characterization`");
  }

  @Test
  void 같은_HTTP_경로를_잡은_거래나_이미_찬_폴더에는_모으지_않는다(@TempDir Path tmp) throws IOException {
    AgentReport tr =
        agent.run(
            options(
                TRANSFER,
                "TR0201",
                tmp.resolve("tr0201"),
                Map.of("notice.sender", "smsNoticeSender"),
                null),
            new DirectoryGenerator(Path.of("src/test/resources/replay/tr0201")));
    Path gen = tmp.resolve("tr0201/attempt-" + tr.attempts().size() + "/generated");
    Path twin = clone(gen, tmp.resolve("tr0201b"));
    Path full = tmp.resolve("full");
    Files.createDirectories(full);
    Files.writeString(full.resolve("keep.txt"), "사람이 둔 파일");
    assertThatThrownBy(() -> ProjectAssembly.assemble(List.of(gen, twin), full, "x", null))
        .hasMessageContaining("비어 있지 않다");
    assertThat(full.resolve("keep.txt")).hasContent("사람이 둔 파일");
    // 경로를 바꾸지 않은 복제 = 같은 POST /api/transfers
    Path same = tmp.resolve("same");
    copyRenamed(gen, same, false);
    assertThatThrownBy(
            () -> ProjectAssembly.assemble(List.of(gen, same), tmp.resolve("o"), "x", null))
        .hasMessageContaining("POST /api/transfers");
    assertThatThrownBy(() -> ProjectAssembly.assemble(List.of(gen), tmp.resolve("o2"), "x", null))
        .hasMessageContaining("둘 이상");
  }

  @Test
  void 스키마_옆_설정_파일이_원본_자리표시자와_포트_판정을_거래마다_다시_적지_않게_한다(@TempDir Path tmp) throws IOException {
    Path copy = tmp.resolve("bench");
    copyTree(BENCH, copy);
    Files.writeString(
        copy.resolve("bank-core/db/" + AgentSettings.FILE_NAME),
        """
        # 시스템 공통(D-041)
        legacy.notice.sender = smsNoticeSender
        # 다른 거래의 포트 — 이체 백엔드엔 없어도 거절하지 않는다
        port.SomeOtherGateway = port
        """,
        StandardCharsets.UTF_8);
    AgentReport r =
        TransferWriteTxBenchmarkTest.agent(copy)
            .run(
                options(TRANSFER, "TR0201", tmp.resolve("out"), Map.of(), null),
                new DirectoryGenerator(Path.of("src/test/resources/replay/tr0201")));
    assertThat(r.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(tmp.resolve("out/report.md"))
        .content(StandardCharsets.UTF_8)
        .contains("## 에이전트 설정", AgentSettings.FILE_NAME, "SomeOtherGateway=true", "notice.sender");
  }

  static int cases(Path app, String testClass) throws IOException {
    String pkg = testClass.substring(0, testClass.lastIndexOf('.'));
    String key = pkg.split("\\.")[3];
    String spec =
        Files.readString(
            app.resolve("src/test/resources/sysmri/" + key + "/characterization.json"),
            StandardCharsets.UTF_8);
    return (int) spec.lines().filter(l -> l.startsWith("    {\"id\"")).count();
  }

  /** 이체 생성 폴더를 다른 거래(TR0201B·패키지 tr0201b·경로 /api/transfers-b)로 복제한다. */
  static Path clone(Path gen, Path to) throws IOException {
    copyRenamed(gen, to, true);
    return to;
  }

  private static void copyRenamed(Path gen, Path to, boolean newRoute) throws IOException {
    try (Stream<Path> s = Files.walk(gen)) {
      for (Path p : s.filter(Files::isRegularFile).toList()) {
        String rel =
            gen.relativize(p)
                .toString()
                .replace('\\', '/')
                .replace("tr0201", "tr0201b")
                .replace("compat/TR0201.json", "compat/TR0201B.json");
        String text =
            Files.readString(p, StandardCharsets.UTF_8)
                .replace("com.bank.modern.tr0201", "com.bank.modern.tr0201b")
                .replace("/sysmri/tr0201/", "/sysmri/tr0201b/")
                .replace("modern/tr0201/", "modern/tr0201b/")
                .replace("tx=TR0201", "tx=TR0201B")
                .replace("\"tx\":\"TR0201\"", "\"tx\":\"TR0201B\"");
        if (newRoute) {
          text = text.replace("\"/api/transfers\"", "\"/api/transfers-b\"");
        }
        Path t = to.resolve(rel);
        Files.createDirectories(t.getParent());
        Files.writeString(t, text, StandardCharsets.UTF_8);
      }
    }
  }

  private static void copyTree(Path from, Path to) throws IOException {
    List<Path> all = new ArrayList<>();
    try (Stream<Path> s = Files.walk(from)) {
      all.addAll(s.toList());
    }
    for (Path p : all) {
      Path t = to.resolve(from.relativize(p).toString());
      if (Files.isDirectory(p)) {
        Files.createDirectories(t);
      } else {
        Files.copy(p, t);
      }
    }
  }
}
