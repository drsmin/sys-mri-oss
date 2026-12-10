package io.github.drsmin.sysmri.core.stack;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.stack.VulnChanges.Kind;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VulnChangesTest {

  private static CodeNode lib(String name, String coord, String version, String location) {
    return new CodeNode(
        "x:stack:LIBRARY:" + name + "@" + version + "@" + location,
        NodeKind.CONTAINER,
        "x",
        name,
        location,
        Map.of(
            TechStack.CATEGORY, "LIBRARY",
            TechStack.NAME, name,
            TechStack.VERSION, version,
            TechStack.COORD, coord));
  }

  private static final CodeGraph GRAPH =
      new CodeGraph(
          List.of(
              lib("a", "Maven:org.ex:a", "1.0", "pom.xml:10"),
              lib("b", "Maven:org.ex:b", "2.0", "pom.xml:11"),
              lib("c", "Maven:org.ex:c", "3.0", "pom.xml:12"),
              lib("d", "Maven:org.ex:d", "4.0", "pom.xml:13"),
              lib("e", "npm:e", "5.0", "x.jsp:3")),
          List.of());

  private static final String HEAD = "# format = sysmri-vuln/1\n# as-of = %s\n# source = t\n";

  // 지난 판: a(그대로), b(심각도·고친 버전 바뀜), c(뒤에 범위 좁아짐), d(뒤에 빠짐). e 공지 없음
  private static final VulnBundle OLD =
      VulnBundle.parse(
          HEAD.formatted("2026-08-31")
              + "Maven\torg.ex:a\tGHSA-a\tCVE-1\tHIGH\t0..1.1\t\ta\n"
              + "Maven\torg.ex:b\tGHSA-b\tCVE-2\tMEDIUM\t0..=2.0\t\tb\n"
              + "Maven\torg.ex:c\tGHSA-c\tCVE-3\tLOW\t0..\t\tc\n"
              + "Maven\torg.ex:d\tGHSA-d\tCVE-4\tHIGH\t0..\t\td\n"
              + "npm\te\tGHSA-e\tCVE-5\tCRITICAL\t9.0..\t\te\n",
          "old");

  // 이번 판: e 범위 넓어짐, 새 공지 a2
  private static final VulnBundle NEW =
      VulnBundle.parse(
          HEAD.formatted("2026-11-20")
              + "Maven\torg.ex:a\tGHSA-a\tCVE-1\tHIGH\t0..1.1\t\ta\n"
              + "Maven\torg.ex:a\tGHSA-a2\tCVE-6\tCRITICAL\t0..1.5\t\ta2\n"
              + "Maven\torg.ex:b\tGHSA-b\tCVE-2\tHIGH\t0..2.0.1\t\tb\n"
              + "Maven\torg.ex:c\tGHSA-c\tCVE-3\tLOW\t0..2.9\t\tc\n"
              + "npm\te\tGHSA-e\tCVE-5\tCRITICAL\t0..\t\te\n",
          "new");

  private static TechStack stack(VulnBundle cur, VulnBundle prev) {
    return TechStack.of(GRAPH, EolTable.empty().withVulns(cur).withPreviousVulns(prev));
  }

  @Test
  void 새로_걸림_바뀜_해소를_사유와_함께_가른다() {
    VulnChanges c = stack(NEW, OLD).vulnChanges();
    assertThat(c.available()).isTrue();
    assertThat(c.reversed()).isFalse();
    assertThat(c.unchanged()).isEqualTo(1); // a·CVE-1
    assertThat(c.changes())
        .extracting(
            x -> x.kind() + " " + x.vuln().match().advisory().primaryId() + " " + x.reason())
        .containsExactly(
            "NEW CVE-6 새 공지",
            "NEW CVE-5 영향 범위 넓어짐(공지 수정)",
            "CHANGED CVE-2 심각도 MEDIUM → HIGH · 고친 버전 나옴 2.0.1",
            "RESOLVED CVE-4 공지 빠짐(철회·삭제)",
            "RESOLVED CVE-3 영향 범위 좁아짐(공지 수정)");
    assertThat(c.advisoryCounts())
        .containsExactly(
            Map.entry(Kind.NEW, 2), Map.entry(Kind.CHANGED, 1), Map.entry(Kind.RESOLVED, 2));
  }

  @Test
  void 지난_번들은_판정과_색칠에_섞이지_않는다() {
    TechStack with = stack(NEW, OLD);
    TechStack without = TechStack.of(GRAPH, EolTable.empty().withVulns(NEW));
    assertThat(with.vulnerabilities()).isEqualTo(without.vulnerabilities());
    assertThat(with.items()).isEqualTo(without.items());
    assertThat(without.vulnChanges().available()).isFalse();
  }

  @Test
  void 두_파일을_바꿔_주면_알아챈다() {
    VulnChanges c = stack(OLD, NEW).vulnChanges();
    assertThat(c.reversed()).isTrue();
    assertThat(c.changes(Kind.NEW))
        .extracting(x -> x.vuln().match().advisory().primaryId())
        .contains("CVE-4");
  }

  @Test
  void 질의는_종류별_개수와_지난_기준일을_싣는다() {
    Map<String, Object> m = VulnQuery.search(stack(NEW, OLD), "changes", "HIGH", null, 50);
    assertThat(m.get("scope")).isEqualTo("changes");
    assertThat(m.get("previousLoaded")).isEqualTo(true);
    assertThat(((Map<?, ?>) m.get("previous")).get("asOf")).isEqualTo("2026-08-31");
    assertThat(m.get("counts").toString()).isEqualTo("{NEW=2, CHANGED=1, RESOLVED=1, UNCHANGED=1}");
    List<?> items = (List<?>) m.get("items");
    assertThat(items).hasSize(4);
    Map<?, ?> changed = (Map<?, ?>) items.get(2);
    assertThat(changed.get("change")).isEqualTo("CHANGED");
    assertThat(changed.get("beforeSeverity")).isEqualTo("MEDIUM");
    assertThat(changed.get("beforeFixed")).isEqualTo("");
    Map<String, Object> none =
        VulnQuery.search(
            TechStack.of(GRAPH, EolTable.empty().withVulns(NEW)), "changes", null, null, 50);
    assertThat(none.get("previousLoaded")).isEqualTo(false);
    assertThat((String) none.get("hint")).contains("--vuln-prev");
  }
}
