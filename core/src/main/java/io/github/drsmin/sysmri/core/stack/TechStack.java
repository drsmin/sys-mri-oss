package io.github.drsmin.sysmri.core.stack;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.vuln.Advisory;
import io.github.drsmin.sysmri.core.vuln.BomTable;
import io.github.drsmin.sysmri.core.vuln.JarHashes;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import io.github.drsmin.sysmri.core.vuln.VulnMatch;
import io.github.drsmin.sysmri.core.vuln.VulnVersion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * 그래프의 기술 스택(FR-90~94, D-022). 언어 플러그인이 근거 하나마다 {@code CONTAINER} 노드 하나를 {@code stack.*} 속성으로 내고,
 * 여기서 분류·이름으로 묶어 버전과 EOL 판정을 붙인다. EOL 은 저장하지 않고 물을 때 목록 파일로 계산한다 — 목록을 고치면 재분석 없이 바로 반영된다.
 */
public final class TechStack {

  /** 노드 속성 키. 언어 플러그인이 채운다. */
  public static final String CATEGORY = "stack.category";

  public static final String NAME = "stack.name";
  public static final String VERSION = "stack.version";
  public static final String SNIPPET = "stack.snippet";
  public static final String BASIS = "stack.basis";

  /** 패키지 좌표(쉼표로 여럿, D-066). 오프라인 취약점 번들과 맞추는 열쇠. */
  public static final String COORD = "stack.coord";

  /** jar 의 SHA-1(D-069). 해시 대응표로 좌표·버전을 정확히 찾는 열쇠. */
  public static final String SHA1 = "stack.sha1";

  /** 해시 대응표로 좌표를 찾은 근거의 근거 종류. */
  public static final String BASIS_SHA1 = "jar-sha1";

  /** 빌드 의존 범위(D-094, test·provided·runtime, compile 이면 없음). */
  public static final String SCOPE = "stack.scope";

  /** BOM 관리 버전으로 버전을 채운 근거의 근거 종류(D-094). */
  public static final String BASIS_BOM = "bom";

  /** BOM 아래 스타터가 끌어온 라이브러리 근거의 근거 종류(D-094). 빌드 파일에는 안 적혀 있다. */
  public static final String BASIS_BOM_PULL = "bom-pull";

  /** 보이는 순서. 목록에 없는 분류는 뒤에 이름 순. */
  public static final List<String> CATEGORY_ORDER =
      List.of(
          "LANGUAGE",
          "FRAMEWORK",
          "PERSISTENCE",
          "DBMS",
          "DBMS_DRIVER",
          "CONNECTION_POOL",
          "MIDDLEWARE",
          "WAS",
          "SERVLET",
          "SCREEN",
          "LIBRARY");

  private final List<StackItem> items;
  private final List<String> eolAsOf;
  private final VulnBundle vulns;
  private final VulnChanges changes;
  private final EolTable table;

  private TechStack(
      List<StackItem> items,
      List<String> eolAsOf,
      VulnBundle vulns,
      VulnChanges changes,
      EolTable table) {
    this.items = List.copyOf(items);
    this.eolAsOf = List.copyOf(eolAsOf);
    this.vulns = vulns;
    this.changes = changes;
    this.table = table;
  }

  /** 스택 노드인가. */
  public static boolean isStackNode(CodeNode n) {
    return n.kind() == NodeKind.CONTAINER && n.attributes().containsKey(CATEGORY);
  }

  /** 그래프의 스택 노드를 묶는다. */
  public static TechStack of(CodeGraph graph, EolTable eol) {
    Map<String, List<CodeNode>> groups = new LinkedHashMap<>();
    List<CodeNode> stack =
        graph.nodes().values().stream()
            .filter(TechStack::isStackNode)
            .map(n -> resolve(n, eol.jarHashes()))
            .sorted(Comparator.comparing(CodeNode::location).thenComparing(CodeNode::id))
            .toList();
    BomApply.apply(stack, eol.boms(), eol.labels()).stream()
        .sorted(Comparator.comparing(CodeNode::location).thenComparing(CodeNode::id))
        .forEach(
            n ->
                groups
                    .computeIfAbsent(
                        n.attributes().get(CATEGORY) + "\t" + n.attributes().get(NAME),
                        k -> new ArrayList<>())
                    .add(n));
    List<StackItem> items = new ArrayList<>();
    groups.values().forEach(g -> items.add(item(g, eol)));
    items.sort(
        Comparator.comparing((StackItem i) -> rank(i.category()))
            .thenComparing(StackItem::category)
            .thenComparing(StackItem::name));
    TechStack now = new TechStack(items, eol.asOf(), eol.vulns(), VulnChanges.none(), eol);
    if (eol.previousVulns().isEmpty()) {
      return now;
    }
    TechStack before =
        of(graph, eol.withVulns(eol.previousVulns()).withPreviousVulns(VulnBundle.empty()));
    return new TechStack(
        items,
        eol.asOf(),
        eol.vulns(),
        VulnChanges.of(
            before.allVulnerabilities(),
            eol.previousVulns(),
            now.allVulnerabilities(),
            eol.vulns()),
        eol);
  }

  /**
   * jar 근거의 SHA-1 이 대응표에 있으면(D-069) 좌표·버전을 표 값으로 바꾼 노드. 그래프는 그대로 두고 물을 때 바꾼다 — 표를 새로 반입하면 재분석 없이
   * 반영된다. 한 해시에 좌표가 여럿이면 좌표를 모두 싣고 버전은 첫 줄 것.
   */
  private static CodeNode resolve(CodeNode n, JarHashes hashes) {
    String sha = n.attributes().get(SHA1);
    List<JarHashes.Entry> hit = hashes.lookup(sha);
    if (hit.isEmpty()) {
      return n;
    }
    Map<String, String> a = new LinkedHashMap<>(n.attributes());
    LinkedHashSet<String> coords = new LinkedHashSet<>();
    hit.forEach(e -> coords.add(e.coord()));
    String version = hit.get(0).version();
    a.put(COORD, String.join(",", coords));
    a.put(VERSION, version);
    a.put(BASIS, BASIS_SHA1);
    String was = n.attributes().getOrDefault(VERSION, "-");
    a.put(
        SNIPPET,
        n.attributes().getOrDefault(SNIPPET, "")
            + " · SHA-1 일치 "
            + hit.get(0).gav()
            + (was.equals(version) ? "" : " (이름·내용으로는 " + was + ")"));
    return new CodeNode(n.id(), n.kind(), n.language(), n.name(), n.location(), a);
  }

  private static StackItem item(List<CodeNode> nodes, EolTable eol) {
    CodeNode first = nodes.get(0);
    String name = first.attributes().get(NAME);
    TreeSet<String> versions = new TreeSet<>(EolTable::compareThenText);
    List<StackEvidence> evidence = new ArrayList<>();
    List<StackVuln> vulns = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (CodeNode n : nodes) {
      String v = n.attributes().getOrDefault(VERSION, "-");
      if (!v.equals("-")) {
        versions.add(v);
      }
      List<String> coords = coords(n.attributes().getOrDefault(COORD, ""));
      evidence.add(
          new StackEvidence(
              v,
              n.location(),
              n.attributes().getOrDefault(SNIPPET, ""),
              n.attributes().getOrDefault(BASIS, ""),
              n.id(),
              coords,
              n.attributes().getOrDefault(SHA1, "")));
      for (String c : coords) {
        for (VulnMatch m : eol.vulns().match(c, v)) {
          if (seen.add(c + "\t" + v + "\t" + m.advisory().id() + "\t" + n.location())) {
            vulns.add(
                new StackVuln(
                    first.attributes().get(CATEGORY),
                    name,
                    m,
                    n.location(),
                    n.id(),
                    eol.exceptions().find(m, n.location()).orElse(null)));
          }
        }
      }
    }
    vulns.sort(VULN_ORDER);
    List<EolStatus> statuses = new ArrayList<>();
    if (versions.isEmpty()) {
      statuses.addAll(eol.lookup(name, "-"));
    }
    versions.forEach(v -> statuses.addAll(eol.lookup(name, v)));
    versions.forEach(v -> summary(v, vulns, eol.vulns().asOf()).ifPresent(statuses::add));
    return new StackItem(
        first.attributes().get(CATEGORY), name, List.copyOf(versions), evidence, statuses, vulns);
  }

  /** 심각도 높은 순 → 좌표 → 대표 id. */
  public static final Comparator<StackVuln> VULN_ORDER =
      Comparator.comparing((StackVuln x) -> -Advisory.rank(x.match().advisory().severity()))
          .thenComparing(x -> x.match().coord())
          .thenComparing(x -> x.match().advisory().primaryId());

  private static List<String> coords(String attr) {
    return attr.isBlank()
        ? List.of()
        : Arrays.stream(attr.split(",")).map(String::strip).filter(c -> !c.isEmpty()).toList();
  }

  /** 버전 하나에 맞은 공지를 EOL 줄 하나로: {@code 알려진 취약점 3건(최고 CRITICAL) CVE-…·… · 모두 고친 버전 x · OSV 기준일}. */
  private static Optional<EolStatus> summary(String version, List<StackVuln> all, String asOf) {
    List<StackVuln> mine = all.stream().filter(x -> x.match().version().equals(version)).toList();
    List<StackVuln> hit = mine.stream().filter(x -> !x.excepted()).toList();
    long excepted =
        mine.stream()
            .filter(StackVuln::excepted)
            .map(x -> x.match().advisory().id())
            .distinct()
            .count();
    if (hit.isEmpty()) {
      return Optional.empty();
    }
    Set<String> ids = new LinkedHashSet<>();
    String fixAll = "";
    boolean exact = true;
    for (StackVuln x : hit) {
      ids.add(x.match().advisory().primaryId());
      String f = x.match().fixed();
      if (!f.isEmpty() && (fixAll.isEmpty() || VulnVersion.compare(f, fixAll) > 0)) {
        fixAll = f;
      }
      exact &= x.match().exact();
    }
    List<String> shown = ids.stream().limit(3).toList();
    StringBuilder note =
        new StringBuilder("알려진 취약점 ")
            .append(ids.size())
            .append("건(최고 ")
            .append(hit.get(0).match().advisory().severity())
            .append(") ")
            .append(String.join("·", shown));
    if (ids.size() > shown.size()) {
      note.append(" 외 ").append(ids.size() - shown.size());
    }
    if (!fixAll.isEmpty()) {
      note.append(" · 모두 고친 버전 ").append(fixAll).append(" 이상");
    }
    if (!exact) {
      note.append(" · groupId 없이 artifactId 로 추정");
    }
    if (excepted > 0) {
      note.append(" · 예외 처리 ").append(excepted).append("건 뺌");
    }
    if (!asOf.isEmpty()) {
      note.append(" · 취약점 데이터 기준일 ").append(asOf);
    }
    return Optional.of(new EolStatus(version, "VULNERABLE", "-", note.toString()));
  }

  private static int rank(String category) {
    int i = CATEGORY_ORDER.indexOf(category);
    return i < 0 ? CATEGORY_ORDER.size() : i;
  }

  /** 항목 전부(분류 순 → 이름 순). */
  public List<StackItem> items() {
    return items;
  }

  /** 분류 하나(대소문자 무시). */
  public List<StackItem> items(String category) {
    return items.stream().filter(i -> i.category().equalsIgnoreCase(category)).toList();
  }

  /** 이름으로 찾기(대소문자 무시). */
  public Optional<StackItem> find(String category, String name) {
    return items.stream()
        .filter(i -> i.category().equalsIgnoreCase(category) && i.name().equalsIgnoreCase(name))
        .findFirst();
  }

  /** 소스 문법이 빌드 대상 Java 보다 높으면 그 내용(D-082). */
  public Optional<SyntaxCheck> syntaxAboveTarget() {
    return SyntaxCheck.of(items);
  }

  /** EOL·취약 판정이 하나라도 있는 항목. */
  public List<StackItem> flagged() {
    return items.stream().filter(i -> !i.eol().isEmpty()).toList();
  }

  /** 번들과 맞은 취약점 중 유효한 예외로 가려지지 않은 것(심각도 높은 순). 만료된 예외가 붙은 것은 여기 다시 나온다. */
  public List<StackVuln> vulnerabilities() {
    return allVulnerabilities().stream().filter(v -> !v.excepted()).toList();
  }

  /** 유효한 예외로 가려진 취약점(D-070, 심각도 높은 순). */
  public List<StackVuln> exceptedVulnerabilities() {
    return allVulnerabilities().stream().filter(StackVuln::excepted).toList();
  }

  /**
   * 지금 가리고 있지만 만료 임박({@link VulnExceptions#soonDays()}일 안)인 예외 줄(D-080). 줄마다 하나, 남은 날 적은 순 → 적힌 곳
   * 순. 이 시스템 취약점에 붙지 않은 줄은 넣지 않는다(쓰이지 않은 예외로 따로 보인다).
   */
  public List<VulnExceptions.Applied> expiringExceptions() {
    return distinctApplied(
        exceptedVulnerabilities().stream().filter(v -> v.exception().expiresSoon()));
  }

  /** 만료돼 가리던 취약점이 다시 보이는 예외 줄(D-080). 줄마다 하나, 만료가 오래된 순. */
  public List<VulnExceptions.Applied> expiredExceptions() {
    return distinctApplied(vulnerabilities().stream().filter(v -> v.exception() != null));
  }

  /** 예외 줄 하나가 이 시스템에서 가리는(또는 만료로 다시 보이는) 근거 수. */
  public long coveredBy(VulnExceptions.Entry e) {
    return allVulnerabilities().stream()
        .filter(v -> v.exception() != null && v.exception().entry().equals(e))
        .count();
  }

  private static List<VulnExceptions.Applied> distinctApplied(Stream<StackVuln> vs) {
    Map<VulnExceptions.Entry, VulnExceptions.Applied> by = new LinkedHashMap<>();
    vs.forEach(v -> by.putIfAbsent(v.exception().entry(), v.exception()));
    return by.values().stream()
        .sorted(
            Comparator.comparingLong(VulnExceptions.Applied::daysLeft)
                .thenComparing(a -> a.entry().location()))
        .toList();
  }

  /** 번들과 맞은 취약점 전부(가려진 것 포함, 심각도 높은 순). */
  public List<StackVuln> allVulnerabilities() {
    return items.stream().flatMap(i -> i.vulns().stream()).sorted(VULN_ORDER).toList();
  }

  /** 실린 예외 목록(D-070, 없으면 빈 목록). */
  public VulnExceptions exceptions() {
    return table.exceptions();
  }

  /** 이 시스템의 어느 취약점에도 붙지 않은 예외(오타·이미 고친 것 — 목록 정리 대상). */
  public List<VulnExceptions.Entry> unusedExceptions() {
    Set<VulnExceptions.Entry> used = new HashSet<>();
    allVulnerabilities().stream()
        .filter(v -> v.exception() != null)
        .forEach(v -> used.add(v.exception().entry()));
    // 한 근거에는 가장 맞는 예외 하나만 붙는다 — 같은 근거에 맞는 다른 줄도 쓰인 것으로 본다
    for (StackVuln v : allVulnerabilities()) {
      for (VulnExceptions.Entry e : table.exceptions().entries()) {
        if (!used.contains(e) && table.exceptions().matches(e, v.match(), v.location())) {
          used.add(e);
        }
      }
    }
    return table.exceptions().entries().stream().filter(e -> !used.contains(e)).toList();
  }

  /** 실린 jar 해시 대응표(D-069, 없으면 빈 표). */
  public JarHashes jarHashes() {
    return table.jarHashes();
  }

  /** groupId 를 모르는 jar 근거(해시 대응표로 풀 대상, D-069). 해시가 있는 것만. */
  public List<StackEvidence> guessedJars() {
    return items.stream()
        .flatMap(i -> i.evidence().stream())
        .filter(e -> e.guessed() && !e.sha1().isEmpty())
        .toList();
  }

  /** 해시 대응표로 좌표를 찾은 jar 근거 수. */
  public long hashResolvedJars() {
    return items.stream()
        .flatMap(i -> i.evidence().stream())
        .filter(e -> e.basis().equals(BASIS_SHA1))
        .count();
  }

  /** 실린 BOM 관리 버전 표(D-094, 없으면 빈 표). */
  public BomTable bomTable() {
    return table.boms();
  }

  /** 근거 종류가 이것인 근거 수({@link #BASIS_BOM}·{@link #BASIS_BOM_PULL} 등). */
  public long evidenceWithBasis(String basis) {
    return items.stream()
        .flatMap(i -> i.evidence().stream())
        .filter(e -> e.basis().equals(basis))
        .count();
  }

  /** 버전을 모르는 Maven 좌표 근거(groupId 아는 것) — BOM 표로 풀 대상(D-094). */
  public long unversionedMaven() {
    return items.stream()
        .flatMap(i -> i.evidence().stream())
        .filter(
            e ->
                e.version().equals("-")
                    && e.coords().stream()
                        .anyMatch(c -> c.startsWith("Maven:") && !c.startsWith("Maven::")))
        .count();
  }

  /** 쓴 취약점 번들(없으면 빈 번들). */
  public VulnBundle vulnBundle() {
    return vulns;
  }

  /** 지난 번들 대비 새로 걸림·바뀜·해소(D-068). 지난 번들이 없으면 {@link VulnChanges#available()} 가 거짓. */
  public VulnChanges vulnChanges() {
    return changes;
  }

  /** 취약점 데이터 기준일(번들 없으면 빈 값). */
  public String vulnAsOf() {
    return vulns.asOf();
  }

  /** 쓴 EOL 목록의 기준일. */
  public List<String> eolAsOf() {
    return eolAsOf;
  }
}
