package io.github.drsmin.sysmri.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 코드 보안 점검 판정(D-119): 그래프의 점검 노드 + 매퍼 ${} → 중요도·담은 곳·화면, 기준 파일로 끄기·바꾸기. */
class SastTest {

  private static final SastSpec SPEC =
      new SastSpec.Builder("java", SastText.Style.C)
          .source("request\\.getParameter\\(")
          .assign("(?<![\\w.$])([A-Za-z_$][\\w$]*)\\s*\\+?=(?!=)\\s*(\\S)")
          .keyFormats()
          .code(
              SastRule.SQL_INJECTION,
              "dynamic",
              "\\.executeQuery\\s*\\(",
              SastSpec.Mode.SQL,
              Certainty.STATEMENT)
          .text(
              SastRule.CRYPTO_WEAK,
              "hash",
              "getInstance\\(\"MD5\"\\)",
              SastSpec.Mode.SHAPE,
              Certainty.STATEMENT)
          .text(
              SastRule.SECRET,
              "name",
              "\\b(\\w*(?:password|apiKey)\\w*)\\s*=\\s*(\"[^\"]*\")",
              SastSpec.Mode.SECRET,
              Certainty.INFERRED)
          .build();

  private static final String SRC =
      """
      class TransferService {
        void transfer(Statement st) throws Exception {
          String id = request.getParameter("id");
          st.executeQuery("SELECT * FROM ACCT WHERE ID='" + id + "'");
          MessageDigest.getInstance("MD5");
          String apiKey = "abcd1234efgh";
        }
      }
      """;

  private static CodeGraph graph() {
    List<CodeNode> nodes = new ArrayList<>();
    nodes.addAll(SastScan.nodes("java", "src/a/TransferService.java", SastScan.scan(SPEC, SRC)));
    nodes.add(SastScan.marker("java", 3));
    nodes.add(
        fn(
            "m:transfer",
            "TransferService.transfer",
            NodeKind.FUNCTION,
            "src/a/TransferService.java:2",
            Map.of()));
    nodes.add(fn("e:tx", "이체", NodeKind.ENTRYPOINT, "web/tx.jsp:1", Map.of()));
    nodes.add(
        fn(
            "q:list",
            "acct.list",
            NodeKind.QUERY,
            "mapper/acct.xml:7",
            Map.of("sql.subst", "sort", "text.sql", "SELECT * FROM ACCT ORDER BY ${sort}")));
    nodes.add(
        fn(
            "file:src/a/TransferService.java",
            "TransferService.java",
            NodeKind.CONTAINER,
            "src/a/TransferService.java",
            Map.of("secret.found", "6:ab***")));
    List<CodeEdge> edges =
        List.of(
            new CodeEdge("e:tx", "m:transfer", EdgeKind.CALLS),
            new CodeEdge("m:transfer", "q:list", EdgeKind.EXECUTES));
    return new CodeGraph(nodes, edges);
  }

  private static CodeNode fn(
      String id, String name, NodeKind k, String loc, Map<String, String> a) {
    return new CodeNode(id, k, "java", name, loc, a);
  }

  @Test
  void findingsCarryLevelsOwnerAndEntries() {
    Sast s = Sast.of(graph(), MriCriteria.defaults().sast());
    assertThat(s.scanned()).containsEntry("java", 3);
    assertThat(s.findings())
        .extracting(
            f -> f.rule().id() + "/" + f.variant() + "/" + f.level() + "/" + f.certainty().label())
        .containsExactly(
            "sql.injection/mapper/높음/확정(문장)",
            "sql.injection/input/높음/추정",
            "crypto.weak/hash/중간/확정(문장)");
    SastFinding sql = s.findings().get(1);
    assertThat(sql.location()).isEqualTo("src/a/TransferService.java:4");
    assertThat(sql.owner()).isEqualTo("TransferService.transfer");
    assertThat(sql.entries()).containsExactly("이체");
    assertThat(sql.note()).isEqualTo("입력 변수 id(3줄)");
    assertThat(s.findings().get(0).evidence()).isEqualTo("${sort}");
    // 6줄 비밀값은 에이전트 장(secret.found)에 이미 있어 뺐다
    assertThat(s.findings()).noneMatch(f -> f.rule() == SastRule.SECRET);
  }

  @Test
  void criteriaChangeLevelsAndTurnRulesOff() {
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\nsast.crypto.weak.level.hash = 참고\nsast.sql.injection.off = true\n",
            "t");
    Sast s = Sast.of(graph(), k.sast());
    assertThat(s.findings())
        .extracting(f -> f.rule().id() + "/" + f.level())
        .containsExactly("crypto.weak/참고");
    assertThatThrownBy(
            () -> MriCriteria.parse("format = sysmri-mri-criteria/1\nsast.nope.level = 높음\n", "t"))
        .hasMessageContaining("sast.nope.level");
  }

  @Test
  void answerFiltersAndNeverLeaksSecretValues() {
    List<SastScan.Hit> hits =
        SastScan.scan(
            SPEC,
            "class A { String password = \"Sup3rSecret!\"; String k = \"AKIAABCDEFGHIJKLMNOP\"; }");
    assertThat(hits).extracting(SastScan.Hit::evidence).containsExactly("AK***(20자)");
    Map<String, Object> m =
        SastMaps.answer(
            Sast.of(graph(), MriCriteria.defaults().sast()), "", "높음", "inferred", "transfer", 10);
    assertThat(m.get("matched")).isEqualTo(1);
    assertThat(m.get("limits").toString()).contains("파일 하나 안에서만");
  }

  @Test
  void fetchModesStorageKeysAndNodeTestScriptsAreNotSecrets() {
    assertThat(SastSecrets.plausible("credentials", "same-origin")).isFalse();
    assertThat(SastSecrets.plausible("SESSION_CREDENTIAL_KEY", "sessionRestoreCredential"))
        .isFalse();
    assertThat(SastSecrets.plausible("apiKey", "sk1Ab9xQ7wE3rT5y")).isTrue();
    assertThat(SastScan.skipped("scripts/test-bridge.mjs")).isTrue();
    assertThat(SastScan.skipped("src/api.spec.ts")).isTrue();
    assertThat(SastScan.skipped("src/contest.ts")).isFalse();
  }

  @Test
  void graphsBeforeScanningSayWhatWasChecked() {
    CodeGraph old =
        new CodeGraph(
            List.of(
                fn(
                    "q:list",
                    "acct.list",
                    NodeKind.QUERY,
                    "mapper/acct.xml:7",
                    Map.of(
                        "sql.subst", "sort", "text.sql", "SELECT * FROM ACCT ORDER BY ${sort}"))),
            List.of());
    Sast s = Sast.of(old, MriCriteria.defaults().sast());
    assertThat(s.scannedAny()).isFalse();
    assertThat(s.findings()).hasSize(1);
    assertThat(SastMaps.answer(s, "", "", "", "", 5).get("limits").toString())
        .contains("D-119) 전에");
  }
}
