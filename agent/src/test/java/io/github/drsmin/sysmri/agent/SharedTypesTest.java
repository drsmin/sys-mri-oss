package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 거래끼리 똑같이 생성된 DAO·VO 합치기(D-061)의 규칙: 같은 모양·닫힌 의존·접근 범위·상태 빈·옛 틀·이미 있는 공통 타입. */
class SharedTypesTest {

  private static final String COMMON = "com.bank.modern.common";

  private static final String RECORD = "public record Account(String acctNo, long balance) {}\n";
  private static final String STATUS =
      """
      public enum Status {
        ACTIVE("01");
        private final String code;
        Status(String code) { this.code = code; }
        public String code() { return code; }
      }
      """;
  private static final String REPO =
      """
      import org.springframework.stereotype.Repository;
      /** %s 의 계좌 저장소 */
      @Repository
      public class AccountRepository {
        private final Object jdbc;
        public AccountRepository(Object jdbc) { this.jdbc = jdbc; }
        public Account find(String no) { return new Account(no, Status.ACTIVE.code().length()); }
      }
      """;
  private static final String SERVICE =
      """
      import org.springframework.stereotype.Service;
      @Service
      public class %sService {
        private final AccountRepository repo;
        public %sService(AccountRepository repo) { this.repo = repo; }
        public Account run(String no) { return repo.find(no); }
      }
      """;

  private static SharedPorts.Module module(String tx, Map<String, String> types) {
    String pkg = "com.bank.modern." + tx.toLowerCase(java.util.Locale.ROOT);
    String dir = "src/main/java/" + pkg.replace('.', '/') + "/";
    Map<String, String> files = new LinkedHashMap<>();
    types.forEach(
        (name, body) -> files.put(dir + name + ".java", "package " + pkg + ";\n\n" + body));
    files.put(dir + tx + "Service.java", "package " + pkg + ";\n\n" + SERVICE.formatted(tx, tx));
    files.put(
        "src/test/java/" + pkg.replace('.', '/') + "/characterization/TargetTxProbe.java",
        "package "
            + pkg
            + ".characterization;\nclass TargetTxProbe { String k = \"common.package\"; }\n");
    files.put(
        "src/test/resources/sysmri/"
            + tx.toLowerCase(java.util.Locale.ROOT)
            + "/characterization.json",
        "{\n  \"tx\": \""
            + tx
            + "\",\n  \"package\": \""
            + pkg
            + "\",\n  \"method\": \"run\",\n  \"cases\": []\n}\n");
    return new SharedPorts.Module(
        new ProjectManifest(tx, tx, "com.bank.X#y", pkg, "3.4.5", "", "", List.of()), files);
  }

  private static Map<String, String> types(String repoComment) {
    Map<String, String> t = new LinkedHashMap<>();
    t.put("Account", RECORD);
    t.put("Status", STATUS);
    t.put("AccountRepository", REPO.formatted(repoComment));
    return t;
  }

  @Test
  void 같은_모양의_DAO와_VO는_공통_패키지_하나로_옮기고_서비스는_거래마다_둔다(@TempDir Path tmp) throws IOException {
    SharedPorts.Module a = module("AC0101", types("AC0101"));
    SharedPorts.Module b = module("AC0103", types("AC0103 — 주석만 다르다"));

    SharedTypes.Result r = SharedTypes.merge(List.of(a, b), COMMON);

    assertThat(r.common())
        .extracting(SharedTypes.Common::fqcn)
        .containsExactly(COMMON + ".Account", COMMON + ".AccountRepository", COMMON + ".Status");
    assertThat(r.common()).allSatisfy(c -> assertThat(c.txs()).containsExactly("AC0101", "AC0103"));
    assertThat(r.moved()).containsExactly("AC0101", "AC0103");
    assertThat(r.separate()).isEmpty();
    assertThat(r.files().get("src/main/java/com/bank/modern/common/AccountRepository.java"))
        .startsWith(SharedTypes.HEADER)
        .contains("package com.bank.modern.common;", "@Repository");
    assertThat(a.files()).doesNotContainKey("src/main/java/com/bank/modern/ac0101/Account.java");
    assertThat(a.files().get("src/main/java/com/bank/modern/ac0101/AC0101Service.java"))
        .contains(
            "import com.bank.modern.common.AccountRepository;",
            "import com.bank.modern.common.Account;");
    ProjectAssembly.commonPackageInSpec(a, COMMON);
    assertThat(a.files().get("src/test/resources/sysmri/ac0101/characterization.json"))
        .contains(
            "\"package\": \"com.bank.modern.ac0101\",\n  \"commonPackage\": \"com.bank.modern.common\",\n");
    // 옮긴 결과가 그대로 컴파일된다(스테레오타입 애너테이션은 흉내)
    Map<String, String> all = new LinkedHashMap<>(r.files());
    all.putAll(a.files());
    all.putAll(b.files());
    all.put(
        "src/main/java/org/springframework/stereotype/Repository.java",
        "package org.springframework.stereotype; public @interface Repository {}");
    all.put(
        "src/main/java/org/springframework/stereotype/Service.java",
        "package org.springframework.stereotype; public @interface Service {}");
    for (Map.Entry<String, String> e : all.entrySet()) {
      if (e.getKey().startsWith("src/main/java/")) {
        Path f = tmp.resolve(e.getKey());
        Files.createDirectories(f.getParent());
        Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
      }
    }
    JavaBuild.Result built =
        JavaBuild.compile(
            JavaBuild.javaFiles(tmp.resolve("src/main/java")),
            List.of(),
            tmp.resolve("classes"),
            21);
    assertThat(built.ok()).as(built.log()).isTrue();
  }

  @Test
  void 모양이_다른_VO를_쓰는_DAO는_같아도_합치지_않는다() {
    Map<String, String> other = types("x");
    other.put("Account", "public record Account(String acctNo, long balance, String status) {}\n");
    SharedTypes.Result r =
        SharedTypes.merge(List.of(module("A1", types("x")), module("A2", other)), COMMON);
    assertThat(r.common()).extracting(SharedTypes.Common::fqcn).containsExactly(COMMON + ".Status");
    assertThat(r.separate().get("Account")).contains("모양이 다르다", "A2");
    assertThat(r.separate().get("AccountRepository")).contains("합치지 않는 Account");
  }

  @Test
  void 패키지_전용_멤버_상태_빈_서비스를_쓰는_타입_옛_특성_테스트_틀은_옮기지_않는다() {
    Map<String, String> t = new LinkedHashMap<>();
    t.put("Hidden", "public record Hidden(String a) { static final int MAX = 3; }\n");
    t.put(
        "Cache",
        "@org.springframework.stereotype.Repository\npublic class Cache { private Object last; public Object last() { return last; } }\n");
    t.put("Helper", "@org.springframework.stereotype.Service\npublic class Helper {}\n");
    t.put("UsesService", "public record UsesService(Helper s) {}\n");
    SharedTypes.Result r = SharedTypes.merge(List.of(module("X1", t), module("X2", t)), COMMON);
    assertThat(r.common()).isEmpty();
    assertThat(r.separate().get("Hidden")).contains("패키지 전용");
    assertThat(r.separate().get("Cache")).contains("상태");
    assertThat(r.separate()).doesNotContainKey("Helper");
    assertThat(r.separate().get("UsesService")).contains("합치지 않는 Helper");

    SharedPorts.Module old = module("Y2", types("x"));
    old.files()
        .replaceAll((k, v) -> k.endsWith("TargetTxProbe.java") ? "class TargetTxProbe {}" : v);
    SharedTypes.Result r2 = SharedTypes.merge(List.of(module("Y1", types("x")), old), COMMON);
    assertThat(r2.common()).isEmpty();
    assertThat(r2.separate().get("Account")).contains("옛 틀");
  }

  @Test
  void 이미_있는_공통_타입은_더한_거래가_같은_모양이면_하나라도_그것을_쓰고_거래_밖_파일이_쓰는_타입은_둔다() {
    SharedPorts.Module a = module("AC0101", types("a"));
    SharedPorts.Module b = module("AC0103", types("b"));
    SharedTypes.Result first = SharedTypes.merge(List.of(a, b), COMMON);
    Map<String, SharedTypes.Existing> existing = new LinkedHashMap<>();
    for (SharedTypes.Common c : first.common()) {
      existing.put(
          c.fqcn(),
          new SharedTypes.Existing(
              c.txs(), first.files().get("src/main/java/" + c.fqcn().replace('.', '/') + ".java")));
    }
    SharedPorts.Module c = module("AC0104", types("c"));
    SharedTypes.Result next = SharedTypes.merge(List.of(a, b, c), COMMON, existing, List.of());
    assertThat(next.files()).isEmpty();
    assertThat(next.moved()).containsExactly("AC0104");
    assertThat(next.common())
        .allSatisfy(x -> assertThat(x.txs()).containsExactly("AC0101", "AC0103", "AC0104"));

    SharedPorts.Module d = module("AC0105", types("d"));
    SharedTypes.Result pinned =
        SharedTypes.merge(
            List.of(a, b, d),
            COMMON,
            existing,
            List.of("class Adapter { com.bank.modern.ac0105.Status s; }"));
    // Status 를 못 옮기면 그것을 쓰는 저장소도 둔다 — 저장소가 공통 Status 를 쓰면 거래 Status 와 다른 타입이 된다
    assertThat(pinned.moved()).containsExactly("AC0105");
    assertThat(pinned.separate().get("Status")).contains("거래 밖 파일");
    assertThat(pinned.separate().get("AccountRepository")).contains("AC0105", "Status");
    assertThat(d.files()).containsKey("src/main/java/com/bank/modern/ac0105/Status.java");
    assertThat(d.files()).doesNotContainKey("src/main/java/com/bank/modern/ac0105/Account.java");
  }

  @Test
  void 생성_때_import_해_쓴_공통_타입은_떼어_이미_있는_것의_사용자로_붙이고_고친_것은_거절한다() {
    SharedPorts.Module a = module("AC0101", types("a"));
    SharedPorts.Module b = module("AC0103", types("b"));
    SharedTypes.Result first = SharedTypes.merge(List.of(a, b), COMMON);
    Map<String, SharedTypes.Existing> existing = new LinkedHashMap<>();
    for (SharedTypes.Common c : first.common()) {
      existing.put(
          c.fqcn(),
          new SharedTypes.Existing(
              c.txs(), first.files().get("src/main/java/" + c.fqcn().replace('.', '/') + ".java")));
    }
    // --common 으로 생성한 거래(D-062): 서비스만 두고 공통 타입을 import, 에이전트가 넣은 원문을 들고 온다
    SharedPorts.Module c = carrying("AC0104", first.files());
    SharedTypes.Result next =
        SharedTypes.merge(List.of(a, b, c), COMMON, new LinkedHashMap<>(existing), List.of());
    assertThat(next.files()).isEmpty();
    assertThat(next.common())
        .allSatisfy(x -> assertThat(x.txs()).containsExactly("AC0101", "AC0103", "AC0104"));
    assertThat(c.files().keySet())
        .noneMatch(k -> k.startsWith("src/main/java/com/bank/modern/common/"));
    assertThat(next.separate()).isEmpty();

    // 처음 모을 때 들고 온 공통 타입은 새로 쓸 파일이 된다
    SharedTypes.Result fresh =
        SharedTypes.merge(
            List.of(carrying("AC0104", first.files()), carrying("AC0105", first.files())), COMMON);
    assertThat(fresh.files()).containsOnlyKeys(first.files().keySet());
    assertThat(fresh.common())
        .allSatisfy(x -> assertThat(x.txs()).containsExactly("AC0104", "AC0105"));

    Map<String, String> edited = new LinkedHashMap<>(first.files());
    edited.replaceAll(
        (k, v) -> k.endsWith("/Account.java") ? v.replace("long balance", "long bal") : v);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                SharedTypes.merge(
                    List.of(a, b, carrying("AC0106", edited)),
                    COMMON,
                    new LinkedHashMap<>(existing),
                    List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("AC0106", "com.bank.modern.common.Account", "다르다");
    // 공통 패키지가 아닌 거래 밖 파일(원본 VO 쌍둥이, D-052)은 그대로 둔다
    SharedPorts.Module twin = module("AC0107", Map.of());
    String vo = "src/main/java/com/bank/account/vo/X.java";
    twin.files().put(vo, "package com.bank.account.vo;\npublic class X {}\n");
    SharedTypes.merge(List.of(a, twin), COMMON, Map.of(), List.of());
    assertThat(twin.files()).containsKey(vo);
  }

  /** 서비스만 생성하고 공통 타입을 import 해 쓴 거래 — 에이전트가 넣은 공통 원문을 들고 있다. */
  private static SharedPorts.Module carrying(String tx, Map<String, String> commonFiles) {
    SharedPorts.Module m = module(tx, Map.of());
    String svc =
        "src/main/java/com/bank/modern/"
            + tx.toLowerCase(java.util.Locale.ROOT)
            + "/"
            + tx
            + "Service.java";
    m.files()
        .put(
            svc,
            m.files()
                .get(svc)
                .replaceFirst(
                    ";\n",
                    ";\n\nimport com.bank.modern.common.Account;\nimport com.bank.modern.common.AccountRepository;\n"));
    m.files().putAll(commonFiles);
    return m;
  }
}
