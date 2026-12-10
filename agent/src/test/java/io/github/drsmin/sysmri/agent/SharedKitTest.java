package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** 거래 테스트마다 실린 지원 파일 줄이기(D-064): 같은 판만·처음엔 둘 이상·import 만 넣고 정확히 되돌린다. */
class SharedKitTest {

  private static final String KIT = "com.bank.modern." + SharedKit.PACKAGE;

  private static final String TEST =
      """
      package %s;

      import static org.junit.jupiter.api.Assertions.assertEquals;

      /** {@link TargetTxProbe} 로 돌린다 */
      class %sCharacterizationTest {
        Object run() throws Exception {
          return Canonical.of(new TargetTxProbe(null, null).apply(null), null, DbState.SLACK == null ? null : null);
        }
      }
      """;

  private static SharedPorts.Module module(String tx, boolean oldKit) {
    String pkg = "com.bank.modern." + tx.toLowerCase(Locale.ROOT);
    String testPkg = pkg + "." + SharedKit.PACKAGE;
    String dir = "src/test/java/" + testPkg.replace('.', '/') + "/";
    Map<String, String> files = new TreeMap<>();
    files.put(
        "src/main/java/" + pkg.replace('.', '/') + "/" + tx + "Service.java",
        "package " + pkg + ";\n\npublic class " + tx + "Service {}\n");
    for (String k : CharacterizationTests.SUPPORT) {
      String src = CharacterizationTests.support(k, testPkg);
      files.put(
          dir + k + ".java",
          oldKit && k.equals("DbState") ? src.replace("public final class", "final class") : src);
    }
    String cls = tx.charAt(0) + tx.substring(1).toLowerCase(Locale.ROOT);
    files.put(dir + cls + "CharacterizationTest.java", TEST.formatted(testPkg, cls));
    return new SharedPorts.Module(
        new ProjectManifest(tx, tx, "com.bank.X#y", pkg, "3.4.5", "", "", List.of()), files);
  }

  private static String test(SharedPorts.Module m) {
    return m.files().entrySet().stream()
        .filter(e -> e.getKey().endsWith("CharacterizationTest.java"))
        .findFirst()
        .orElseThrow()
        .getValue();
  }

  @Test
  void 같은_판_지원_파일은_하나로_줄이고_테스트는_import_해_쓴다() {
    SharedPorts.Module a = module("AC0101", false);
    SharedPorts.Module b = module("TR0201", false);
    String before = test(a);

    SharedKit.Result r = SharedKit.share(List.of(a, b), KIT, Map.of());

    assertThat(r.users()).containsExactly("AC0101", "TR0201");
    assertThat(r.files()).hasSize(5).isEqualTo(SharedKit.current(KIT));
    assertThat(a.files().keySet()).noneMatch(k -> k.endsWith("/TargetTxProbe.java"));
    assertThat(test(a))
        .startsWith(
            "package com.bank.modern.ac0101.characterization;\n\nimport "
                + KIT
                + ".Canonical;\nimport "
                + KIT
                + ".DbState;\nimport "
                + KIT
                + ".TargetTxProbe;\n\nimport static");
    assertThat(SharedKit.uses(a.files(), a.manifest(), KIT)).isTrue();

    // 되돌리면 처음 원문 그대로
    SharedKit.inflate(a, KIT, r.files());
    assertThat(test(a)).isEqualTo(before);
    assertThat(a.files()).isEqualTo(module("AC0101", false).files());
  }

  @Test
  void 처음엔_둘_이상이어야_하고_이미_있으면_하나라도_쓴다() {
    SharedPorts.Module a = module("AC0101", false);
    assertThat(SharedKit.share(List.of(a), KIT, Map.of()).users()).isEmpty();
    assertThat(a.files()).isEqualTo(module("AC0101", false).files());

    SharedKit.Result r = SharedKit.share(List.of(a), KIT, SharedKit.current(KIT));
    assertThat(r.users()).containsExactly("AC0101");
  }

  @Test
  void 다른_판_지원_파일은_거래_안에_둔다() {
    SharedPorts.Module a = module("AC0101", false);
    SharedPorts.Module b = module("TR0201", false);
    SharedPorts.Module old = module("BNKACC0102", true);

    SharedKit.Result r = SharedKit.share(List.of(a, b, old), KIT, Map.of());

    assertThat(r.users()).containsExactly("AC0101", "TR0201");
    assertThat(r.separate()).containsOnlyKeys("BNKACC0102");
    assertThat(r.separate().get("BNKACC0102")).contains("DbState");
    assertThat(old.files()).isEqualTo(module("BNKACC0102", true).files());
  }
}
