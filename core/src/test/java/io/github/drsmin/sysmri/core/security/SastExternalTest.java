package io.github.drsmin.sysmri.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 외부 도구 결과 합치기(D-144): SARIF·SonarQube JSON·CSV 읽기 → 그래프에 얹기 → sys-mri 소견과 겹침 묶기. */
class SastExternalTest {

  private static final String PATH = "app/src/main/java/com/bank/TransferService.java";

  /** sys-mri 가 4줄 SQL 인젝션을 이미 잡은 그래프 + 메서드 하나 + 다른 패키지의 같은 이름 파일. */
  private static CodeGraph graph() {
    List<CodeNode> nodes = new ArrayList<>();
    nodes.add(
        new CodeNode(
            "sast:java:" + PATH + ":4:sql.injection",
            NodeKind.CONTAINER,
            "java",
            "SQL 인젝션",
            PATH + ":4",
            Map.of(
                SastScan.RULE, "sql.injection",
                SastScan.VARIANT, "input",
                SastScan.CERTAINTY, "statement",
                SastScan.EVIDENCE, "st.executeQuery(\"...\" + id)")));
    nodes.add(SastScan.marker("java", 2));
    nodes.add(
        new CodeNode(
            "m:transfer",
            NodeKind.FUNCTION,
            "java",
            "TransferService.transfer",
            PATH + ":2",
            Map.of()));
    nodes.add(
        new CodeNode(
            "m:other",
            NodeKind.FUNCTION,
            "java",
            "Util.run",
            "lib/src/main/java/com/other/Util.java:3",
            Map.of()));
    nodes.add(
        new CodeNode(
            "m:other2",
            NodeKind.FUNCTION,
            "java",
            "Util.run",
            "web/src/main/java/com/other/Util.java:3",
            Map.of()));
    return new CodeGraph(nodes, List.of());
  }

  /** SpotBugs + FindSecBugs 가 내는 모양(규칙에 CWE relationships, 경로는 패키지 기준). */
  private static final String SPOTBUGS =
      """
      {"version":"2.1.0","runs":[{"tool":{"driver":{"name":"SpotBugs","version":"4.10.5",
        "rules":[
          {"id":"SQL_INJECTION_JDBC","shortDescription":{"text":"Potential JDBC Injection."},
           "relationships":[{"target":{"id":"89","toolComponent":{"name":"CWE"}}}]},
          {"id":"PREDICTABLE_RANDOM","shortDescription":{"text":"Predictable random"},
           "relationships":[{"target":{"id":"330","toolComponent":{"name":"CWE"}}}]},
          {"id":"SERVLET_PARAMETER","shortDescription":{"text":"Untrusted servlet parameter"},
           "properties":{"tags":["SECURITY"]}}]}},
        "results":[
          {"ruleId":"SQL_INJECTION_JDBC","ruleIndex":0,"level":"warning","message":{"text":"Potential JDBC Injection"},
           "locations":[{"physicalLocation":{"artifactLocation":{"uri":"com/bank/TransferService.java"},"region":{"startLine":5}}}]},
          {"ruleId":"PREDICTABLE_RANDOM","level":"warning","message":{"text":"Predictable random"},
           "locations":[{"physicalLocation":{"artifactLocation":{"uri":"com/bank/TransferService.java"},"region":{"startLine":9}}}]},
          {"ruleId":"SERVLET_PARAMETER","level":"note","message":{"text":"Untrusted"},
           "locations":[{"physicalLocation":{"artifactLocation":{"uri":"com/other/Util.java"},"region":{"startLine":3}}}]},
          {"ruleId":"SQL_INJECTION_JDBC","level":"warning","message":{"text":"suppressed"},"suppressions":[{"kind":"external"}],
           "locations":[{"physicalLocation":{"artifactLocation":{"uri":"com/bank/TransferService.java"},"region":{"startLine":20}}}]}
        ]}]}
      """;

  /** Semgrep 모양(CWE 는 tags, LOW CONFIDENCE, 절대 경로 file: URI, 보안 아닌 규칙 하나). */
  private static final String SEMGREP =
      """
      {"version":"2.1.0","runs":[{"tool":{"driver":{"name":"Semgrep OSS","semanticVersion":"1.189.0",
        "rules":[
          {"id":"java.lang.security.audit.sqli.jdbc-sqli","defaultConfiguration":{"level":"warning"},
           "properties":{"tags":["CWE-89: Improper Neutralization","LOW CONFIDENCE","security"]}},
          {"id":"java.lang.security.audit.xss.jsp.no-scriptlets","defaultConfiguration":{"level":"warning"},
           "properties":{"tags":["CWE-116: Improper Encoding","LOW CONFIDENCE","security"]}},
          {"id":"java.lang.correctness.eqeq","defaultConfiguration":{"level":"warning"},
           "properties":{"tags":["correctness"]}}]}},
        "results":[
          {"ruleId":"java.lang.security.audit.sqli.jdbc-sqli","message":{"text":"jdbc sqli"},
           "locations":[{"physicalLocation":{"artifactLocation":{"uri":"file:///home/ci/work/app/src/main/java/com/bank/TransferService.java"},"region":{"startLine":4}}}]},
          {"ruleId":"java.lang.security.audit.xss.jsp.no-scriptlets","message":{"text":"no scriptlets"},
           "locations":[{"physicalLocation":{"artifactLocation":{"uri":"web/a.jsp"},"region":{"startLine":1}}}]},
          {"ruleId":"java.lang.correctness.eqeq","message":{"text":"eqeq"},
           "locations":[{"physicalLocation":{"artifactLocation":{"uri":"web/a.jsp"},"region":{"startLine":2}}}]}
        ]}]}
      """;

  private static final String SONAR =
      """
      {"total":4,"issues":[
        {"key":"1","rule":"javasecurity:S3649","severity":"BLOCKER","component":"bank:app/src/main/java/com/bank/TransferService.java","line":4,"message":"Change this code to not construct SQL queries directly from user-controlled data.","type":"VULNERABILITY"},
        {"key":"2","rule":"java:S1192","severity":"MINOR","component":"bank:app/src/main/java/com/bank/TransferService.java","line":7,"message":"Define a constant","type":"CODE_SMELL"},
        {"key":"3","rule":"java:S2068","severity":"BLOCKER","component":"bank:app/src/main/java/com/bank/TransferService.java","line":12,"message":"password","type":"VULNERABILITY","resolution":"FALSE-POSITIVE","status":"RESOLVED"}],
       "hotspots":[
        {"key":"h1","component":"bank:app/src/main/java/com/bank/TransferService.java","securityCategory":"weak-cryptography","vulnerabilityProbability":"MEDIUM","line":15,"message":"Make sure this weak hash algorithm is not used in a sensitive context here.","ruleKey":"java:S4790"}]}
      """;

  private static final String CSV =
      "tool,file,line,rule,cwe,level,message\n"
          + "Sparrow,app/src/main/java/com/bank/TransferService.java,4,SQL_INJ_01,CWE-89,높음,\"SQL 삽입, 입력값 검증 없음\"\n"
          + "Sparrow,app/src/main/java/com/bank/TransferService.java,30,SPR-0042,,중간,세션 고정\n";

  private static List<SastImport.Batch> read(String name, String text) {
    return SastImport.read(name, text);
  }

  @Test
  void spotBugsSarifMergesWithSysMriFindingAndKeepsToolOnlyOnes() {
    CodeGraph g = SastOverlay.apply(graph(), read("spotbugs.sarif", SPOTBUGS));
    Sast s = Sast.of(g, MriCriteria.defaults().sast());

    SastFinding sql =
        s.findings().stream().filter(f -> f.rule() == SastRule.SQL_INJECTION).findFirst().get();
    // 4줄(sys-mri)과 5줄(SpotBugs)은 줄 차이 2 안이라 한 소견 — sys-mri 쪽 위치·확인 수준이 남는다
    assertThat(s.findings()).filteredOn(f -> f.rule() == SastRule.SQL_INJECTION).hasSize(1);
    assertThat(sql.location()).isEqualTo(PATH + ":4");
    assertThat(sql.certainty()).isEqualTo(Certainty.STATEMENT);
    assertThat(sql.tools()).containsExactly("sys-mri", "SpotBugs");
    assertThat(sql.toolRules()).containsExactly("SpotBugs SQL_INJECTION_JDBC");
    assertThat(sql.overlapped()).isTrue();

    SastFinding random =
        s.findings().stream().filter(f -> f.rule() == SastRule.RANDOM_WEAK).findFirst().get();
    assertThat(random.externalOnly()).isTrue();
    assertThat(random.certainty()).isEqualTo(Certainty.INFERRED);
    assertThat(random.owner()).isEqualTo("TransferService.transfer");
    assertThat(random.level()).isEqualTo("중간"); // sys-mri 기준 sast.random.weak.level

    // 같은 이름 파일이 둘(lib·web)이라 경로를 못 맞춤 → 그대로 싣고 "경로 못 찾음"
    SastFinding param =
        s.findings().stream().filter(f -> f.rule() == SastRule.EXTERNAL).findFirst().get();
    assertThat(param.location()).isEqualTo("com/other/Util.java:3");
    assertThat(param.variant()).isEqualTo("note");
    assertThat(param.level()).isEqualTo("참고");

    assertThat(s.tools()).hasSize(1);
    SastTool t = s.tools().get(0);
    assertThat(t)
        .extracting(
            SastTool::name,
            SastTool::version,
            SastTool::total,
            SastTool::kept,
            SastTool::suppressed,
            SastTool::unplaced,
            SastTool::overlap,
            SastTool::only)
        .containsExactly("SpotBugs", "4.10.5", 4, 3, 1, 1, 1, 2);
    assertThat(s.byTool()).containsEntry("sys-mri", 1L).containsEntry("SpotBugs", 3L);

    // 두 번 얹어도 같다(노드 id 가 같다)
    CodeGraph twice = SastOverlay.apply(g, read("spotbugs.sarif", SPOTBUGS));
    assertThat(twice.nodes()).hasSameSizeAs(g.nodes());
  }

  @Test
  void semgrepTagsLowConfidenceAndNonSecurityRules() {
    List<SastImport.Batch> b = read("semgrep.sarif", SEMGREP);
    assertThat(b)
        .singleElement()
        .satisfies(
            x -> {
              assertThat(x.tool()).isEqualTo("Semgrep-OSS");
              assertThat(x.version()).isEqualTo("1.189.0");
              assertThat(x.skipped()).isEqualTo(1); // eqeq — 보안 아님
              assertThat(x.results())
                  .extracting(SastImport.Result::cwe)
                  .containsExactly("CWE-89", "CWE-116");
              // LOW CONFIDENCE 는 한 단계 낮춘다
              assertThat(x.results()).extracting(SastImport.Result::level).containsOnly("note");
            });
    Sast s = Sast.of(SastOverlay.apply(graph(), b), MriCriteria.defaults().sast());
    // file:/// 절대 경로도 그래프 경로 뒤쪽이 맞으면 같은 파일 — sys-mri 소견과 겹침
    assertThat(s.findings())
        .filteredOn(f -> f.rule() == SastRule.SQL_INJECTION)
        .singleElement()
        .satisfies(f -> assertThat(f.tools()).containsExactly("sys-mri", "Semgrep-OSS"));
    // CWE-116 은 대응 규칙이 없어 이름에 xss 가 있어도 외부 도구 소견
    assertThat(s.findings())
        .filteredOn(f -> f.location().equals("web/a.jsp:1"))
        .singleElement()
        .satisfies(f -> assertThat(f.rule()).isEqualTo(SastRule.EXTERNAL));
  }

  @Test
  void sonarQubeIssuesAndHotspots() {
    List<SastImport.Batch> b = read("sonar-issues.json", SONAR);
    assertThat(b)
        .singleElement()
        .satisfies(
            x -> {
              assertThat(x.tool()).isEqualTo("SonarQube");
              assertThat(x.total()).isEqualTo(4);
              assertThat(x.skipped()).isEqualTo(1); // CODE_SMELL
              assertThat(x.suppressed()).isEqualTo(1); // FALSE-POSITIVE
            });
    Sast s = Sast.of(SastOverlay.apply(graph(), b), MriCriteria.defaults().sast());
    assertThat(s.findings())
        .extracting(f -> f.rule().id() + "@" + f.line() + "/" + String.join("+", f.tools()))
        .containsExactlyInAnyOrder("sql.injection@4/sys-mri+SonarQube", "crypto.weak@15/SonarQube");
  }

  @Test
  void csvForToolsWithoutSarifAndCriteriaMapping() {
    List<SastImport.Batch> b = read("sparrow.csv", CSV);
    assertThat(b.get(0).tool()).isEqualTo("Sparrow");
    CodeGraph g = SastOverlay.apply(graph(), b);
    Sast s = Sast.of(g, MriCriteria.defaults().sast());
    assertThat(s.findings())
        .extracting(f -> f.rule().id() + "@" + f.line() + "/" + f.level())
        .containsExactlyInAnyOrder("sql.injection@4/높음", "external@30/중간");
    assertThat(s.findings().get(0).evidence()).isEqualTo("st.executeQuery(\"...\" + id)");

    // 기준 파일 대응표: 도구 규칙 id → sys-mri 규칙, off 는 버림
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\nsast.map.SPR-0042 = csrf.disabled\nsast.map.SQL_INJ_01 = off\n",
            "t");
    Sast mapped = Sast.of(g, k.sast());
    assertThat(mapped.findings())
        .extracting(f -> f.rule().id() + "@" + f.line() + "/" + String.join("+", f.tools()))
        .containsExactlyInAnyOrder("sql.injection@4/sys-mri", "csrf.disabled@30/Sparrow");
    assertThatThrownBy(
            () -> MriCriteria.parse("format = sysmri-mri-criteria/1\nsast.map.X = nope\n", "t"))
        .hasMessageContaining("nope");
  }

  @Test
  void answerFiltersByTool() {
    CodeGraph g = SastOverlay.apply(graph(), read("spotbugs.sarif", SPOTBUGS));
    Sast s = Sast.of(g, MriCriteria.defaults().sast());
    assertThat(
            SastMaps.answer(s, new SastMaps.Filter(null, null, null, null, "overlap"), 50)
                .get("matched"))
        .isEqualTo(1);
    assertThat(
            SastMaps.answer(s, new SastMaps.Filter(null, null, null, null, "external"), 50)
                .get("matched"))
        .isEqualTo(2);
    assertThat(
            SastMaps.answer(s, new SastMaps.Filter(null, null, null, null, "spotbugs"), 50)
                .get("matched"))
        .isEqualTo(3);
    Map<String, Object> all =
        SastMaps.answer(s, new SastMaps.Filter(null, null, null, null, null), 50);
    assertThat(all).containsKeys("tools", "byTool", "overlap", "externalOnly");
    assertThat(SastMaps.sheets(s)).extracting(x -> x.title()).contains("외부 도구 결과");
  }

  @Test
  void mappingByCweThenWords() {
    assertThat(SastMapping.rule("CWE-611", "", "", "")).isEqualTo(SastRule.XXE);
    assertThat(SastMapping.rule("", "XSS_REQUEST_PARAMETER_TO_SERVLET_WRITER", "", ""))
        .isEqualTo(SastRule.XSS);
    assertThat(SastMapping.rule("", "java:S2245", "", "")).isEqualTo(SastRule.RANDOM_WEAK);
    assertThat(SastMapping.rule("", "java:S20681", "", "")).isEqualTo(SastRule.EXTERNAL);
    assertThat(SastMapping.rule("", "hotspot:x", "", "SECURITY_HOTSPOT ssrf"))
        .isEqualTo(SastRule.SSRF);
    assertThat(SastImport.normalize("file:///C:/work/app/A.java")).isEqualTo("C:/work/app/A.java");
    assertThat(SastImport.normalize(".\\src\\A%20B.java")).isEqualTo("src/A B.java");
  }
}
