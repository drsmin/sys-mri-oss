package io.github.drsmin.sysmri.core.stack;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.vuln.JarHashes;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** D-069 jar 해시로 좌표 찾기 · D-070 예외 목록. */
class StackHashExceptionTest {

  private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

  private static CodeNode lib(String name, String coord, String version, String loc, String sha) {
    Map<String, String> a = new LinkedHashMap<>();
    a.put(TechStack.CATEGORY, "LIBRARY");
    a.put(TechStack.NAME, name);
    a.put(TechStack.VERSION, version);
    a.put(TechStack.COORD, coord);
    a.put(TechStack.BASIS, sha.isEmpty() ? "pom" : "jar");
    a.put(TechStack.SNIPPET, loc);
    if (!sha.isEmpty()) {
      a.put(TechStack.SHA1, sha);
    }
    return new CodeNode("x:" + name + "@" + loc, NodeKind.CONTAINER, "x", name, loc, a);
  }

  // 이름을 바꿔 넣은 jar(버전 모름) + pom 의 jquery 대신 쓸 npm 하나
  private static final CodeGraph GRAPH =
      new CodeGraph(
          List.of(
              lib("Jackson Databind", "Maven::jdb", "-", "WEB-INF/lib/jdb.jar:1", SHA),
              lib(
                  "Commons Collections",
                  "Maven:commons-collections:commons-collections",
                  "3.2.1",
                  "pom.xml:9",
                  ""),
              lib("jQuery", "npm:jquery", "1.8.3", "a.jsp:3", "")),
          List.of());

  private static final VulnBundle BUNDLE =
      VulnBundle.parse(
          "# format = sysmri-vuln/1\n# as-of = 2026-11-20\n"
              + "Maven\tcom.fasterxml.jackson.core:jackson-databind\tGHSA-j\tCVE-2017-7525\tCRITICAL\t0..2.6.7.1\t\tdeser\n"
              + "Maven\tcommons-collections:commons-collections\tGHSA-c\tCVE-2015-7501\tCRITICAL\t0..3.2.2\t\tcc\n"
              + "npm\tjquery\tGHSA-q\tCVE-2020-11022\tMEDIUM\t1.2..3.5.0\t\txss\n",
          "b");

  private static final JarHashes HASHES =
      JarHashes.parse(
          SHA + "\tMaven:com.fasterxml.jackson.core:jackson-databind\t2.6.7\trepo\n", "h");

  private static final VulnExceptions EXCEPTIONS =
      VulnExceptions.parse(
          "CVE-2015-7501\tMaven:commons-collections:commons-collections\t2026-12-31\t보안팀\t직렬화 입구 없음(검토서 2026-07)\n"
              + "CVE-2020-11022\tnpm:jquery@1.8.3\t2026-10-31\t보안팀\t관리자 화면만\n"
              + "CVE-2099-0001\t*\t2027-01-01\t보안팀\t오타\n",
          "bank.tsv",
          LocalDate.parse("2026-11-28"));

  @Test
  void 해시가_없으면_버전을_몰라_못_맞추고_대응표가_있으면_정확한_좌표로_맞춘다() {
    TechStack plain = TechStack.of(GRAPH, EolTable.empty().withVulns(BUNDLE));
    assertThat(plain.allVulnerabilities()).noneMatch(v -> v.name().equals("Jackson Databind"));
    assertThat(plain.guessedJars()).hasSize(1);

    TechStack s = TechStack.of(GRAPH, EolTable.empty().withVulns(BUNDLE).withJarHashes(HASHES));
    StackItem j = s.find("LIBRARY", "Jackson Databind").orElseThrow();
    assertThat(j.versions()).containsExactly("2.6.7");
    StackEvidence e = j.evidence().get(0);
    assertThat(e.basis()).isEqualTo(TechStack.BASIS_SHA1);
    assertThat(e.coords()).containsExactly("Maven:com.fasterxml.jackson.core:jackson-databind");
    assertThat(e.snippet()).contains("SHA-1 일치 com.fasterxml.jackson.core:jackson-databind:2.6.7");
    assertThat(s.guessedJars()).isEmpty();
    assertThat(s.hashResolvedJars()).isEqualTo(1);
    assertThat(s.vulnerabilities())
        .filteredOn(v -> v.name().equals("Jackson Databind"))
        .singleElement()
        .satisfies(v -> assertThat(v.match().exact()).isTrue());
  }

  @Test
  void 유효한_예외는_판정에서_빠져_따로_보이고_만료된_예외는_다시_보인다() {
    TechStack s =
        TechStack.of(
            GRAPH,
            EolTable.empty().withVulns(BUNDLE).withJarHashes(HASHES).withExceptions(EXCEPTIONS));
    assertThat(s.exceptedVulnerabilities())
        .extracting(v -> v.match().advisory().primaryId())
        .containsExactly("CVE-2015-7501");
    assertThat(s.vulnerabilities())
        .extracting(v -> v.match().advisory().primaryId())
        .containsExactly("CVE-2017-7525", "CVE-2020-11022");
    StackVuln jq = s.vulnerabilities().get(1);
    assertThat(jq.exception().state()).isEqualTo(VulnExceptions.State.EXPIRED);
    // 가려진 것은 스택 판정(색칠)에 안 들어간다
    assertThat(s.find("LIBRARY", "Commons Collections").orElseThrow().eol()).isEmpty();
    assertThat(s.find("LIBRARY", "jQuery").orElseThrow().eol()).isNotEmpty();
    assertThat(s.unusedExceptions())
        .extracting(VulnExceptions.Entry::id)
        .containsExactly("CVE-2099-0001");

    Map<String, Object> m = VulnQuery.search(s, "system", null, null, 50);
    assertThat(m).containsEntry("total", 2).containsEntry("exceptedTotal", 1);
    @SuppressWarnings("unchecked")
    Map<String, Object> ex = (Map<String, Object>) m.get("exceptions");
    assertThat(ex)
        .containsEntry("hidden", 1)
        .containsEntry("expired", 1L)
        .containsEntry("today", "2026-11-28");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> rows = (List<Map<String, Object>>) m.get("excepted");
    @SuppressWarnings("unchecked")
    Map<String, Object> x = (Map<String, Object>) rows.get(0).get("exception");
    assertThat(x)
        .containsEntry("approver", "보안팀")
        .containsEntry("state", "ACTIVE")
        .containsEntry("daysLeft", 33L);
    @SuppressWarnings("unchecked")
    Map<String, Object> h = (Map<String, Object>) m.get("jarHashes");
    assertThat(h).containsEntry("resolved", 1L).containsEntry("guessed", 0);
    // 번들 전체 검색은 가린 것도 걸린 것으로 보이되 예외 처리됨을 단다
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> b =
        (List<Map<String, Object>>) VulnQuery.search(s, "bundle", null, "7501", 50).get("items");
    assertThat(b.get(0)).containsEntry("affectsSystem", true).containsEntry("excepted", true);
  }
}
