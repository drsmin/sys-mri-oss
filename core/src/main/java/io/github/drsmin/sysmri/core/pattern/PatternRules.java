package io.github.drsmin.sysmri.core.pattern;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 패턴 규칙 묶음(FR-81, D-021): 역할 판정 규칙·커넥터 규칙·정식 패턴·승인 변형·예외 표시. 코드가 아니라 데이터(규칙 파일)이고, 파일 여러 개를 겹친다 —
 * 언어 플러그인 기본 묶음 → 은행 공통 → 시스템 덮어쓰기(Q-13). 뒤 파일이 같은 이름의 역할·커넥터·패턴을 바꾸고, 새 역할·커넥터는 앞 파일보다 먼저 본다(시스템
 * 규칙이 이긴다). 승인 변형·예외는 쌓인다.
 */
public final class PatternRules {

  /** 언어 플러그인이 기본 묶음을 싣는 클래스패스 자원 이름. */
  public static final String BUNDLE_RESOURCE = "META-INF/sysmri/patterns.rules";

  /** 검토 임계값 기본(FR-83). */
  public static final int DEFAULT_THRESHOLD = 80;

  /** 이보다 낮으면 가장 가까운 패턴도 "미분류"로 본다. */
  public static final int DEFAULT_FLOOR = 60;

  private final List<String> sources;
  private final int threshold;
  private final int floor;
  private final List<RoleRule> roles;
  private final List<RoleRule> connectors;
  private final List<PatternDef> patterns;
  private final List<Variant> variants;
  private final List<Exemption> exemptions;

  PatternRules(
      List<String> sources,
      int[] thresholdAndFloor,
      List<List<RoleRule>> rolesAndConnectors,
      List<PatternDef> patterns,
      List<Variant> variants,
      List<Exemption> exemptions) {
    this.sources = List.copyOf(sources);
    this.threshold = thresholdAndFloor[0];
    this.floor = thresholdAndFloor[1];
    this.roles = List.copyOf(rolesAndConnectors.get(0));
    this.connectors = List.copyOf(rolesAndConnectors.get(1));
    this.patterns = List.copyOf(patterns);
    this.variants = List.copyOf(variants);
    this.exemptions = List.copyOf(exemptions);
  }

  /** 빈 묶음(패턴 없음 — 모든 거래가 미분류). */
  public static PatternRules empty() {
    return new PatternRules(
        List.of(),
        new int[] {DEFAULT_THRESHOLD, DEFAULT_FLOOR},
        List.of(List.of(), List.of()),
        List.of(),
        List.of(),
        List.of());
  }

  /** 규칙 글 하나. {@code source} 는 오류·출처 표시에 쓴다. */
  public static PatternRules parse(String text, String source) {
    return RulesParser.parse(text, source);
  }

  /**
   * 클래스패스의 기본 묶음 전부({@link #BUNDLE_RESOURCE}, 자원 URL 순서). 언어 기본 묶음끼리는 같은 역할의 판정 줄을 바꾸지 않고 합친다 —
   * Java 와 Python 이 {@code SERVICE} 를 서로 다른 근거로 알아보기 때문이다(D-107). 사용자 규칙 파일({@link #load})은 그대로
   * 바꾼다.
   */
  public static PatternRules bundled(ClassLoader loader) throws IOException {
    List<URL> urls = Collections.list(loader.getResources(BUNDLE_RESOURCE));
    urls.sort((a, b) -> a.toString().compareTo(b.toString()));
    PatternRules r = empty();
    for (URL u : urls) {
      try (InputStream in = u.openStream()) {
        r = r.combine(parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), label(u)));
      }
    }
    return r;
  }

  /** {@link #overlay} 와 같되 역할·커넥터 판정 줄은 합친다(앞 묶음 줄이 먼저). */
  private PatternRules combine(PatternRules over) {
    PatternRules o = overlay(over);
    List<RoleRule> rs = new ArrayList<>(roles);
    rs.addAll(over.roles);
    List<RoleRule> cs = new ArrayList<>(connectors);
    cs.addAll(over.connectors);
    return new PatternRules(
        o.sources,
        new int[] {o.threshold, o.floor},
        List.of(rs, cs),
        o.patterns,
        o.variants,
        o.exemptions);
  }

  /** 자원 출처 이름: jar 면 jar 파일 이름, 아니면 {@code classpath}. 절대 경로를 결과에 남기지 않는다. */
  private static String label(URL u) {
    String s = u.toString();
    int bang = s.indexOf("!/");
    return bang > 0 ? s.substring(s.lastIndexOf('/', bang) + 1, bang) : "classpath";
  }

  /** 기본 묶음 위에 파일들을 차례로 겹친다. 없는 파일은 오류. */
  public static PatternRules load(ClassLoader loader, List<Path> files) throws IOException {
    PatternRules r = bundled(loader);
    for (Path f : files) {
      r = r.overlay(parse(Files.readString(f, StandardCharsets.UTF_8), f.toString()));
    }
    return r;
  }

  /** {@code over} 를 이 묶음 위에 겹친 새 묶음. */
  public PatternRules overlay(PatternRules over) {
    List<String> src = new ArrayList<>(sources);
    src.addAll(over.sources);
    List<PatternDef> pats = new ArrayList<>(patterns);
    for (PatternDef p : over.patterns) {
      int i = indexOf(pats, p.id());
      if (i >= 0) {
        pats.set(i, p);
      } else {
        pats.add(p);
      }
    }
    List<Variant> vars = new ArrayList<>(variants);
    vars.addAll(over.variants);
    List<Exemption> ex = new ArrayList<>(exemptions);
    ex.addAll(over.exemptions);
    return new PatternRules(
        src,
        new int[] {pick(over.threshold, threshold), pick(over.floor, floor)},
        List.of(layer(roles, over.roles), layer(connectors, over.connectors)),
        pats,
        vars,
        ex);
  }

  private static List<RoleRule> layer(List<RoleRule> base, List<RoleRule> over) {
    Set<String> replaced = new LinkedHashSet<>();
    over.forEach(r -> replaced.add(r.role()));
    List<RoleRule> out = new ArrayList<>(over);
    base.stream().filter(r -> !replaced.contains(r.role())).forEach(out::add);
    return out;
  }

  private static int pick(int over, int base) {
    return over >= 0 ? over : base;
  }

  private static int indexOf(List<PatternDef> list, String id) {
    for (int i = 0; i < list.size(); i++) {
      if (list.get(i).id().equals(id)) {
        return i;
      }
    }
    return -1;
  }

  /** 겹친 파일 출처({@code bundle@version (파일)}) — 결과에 같이 내서 "같은 패턴 버전"을 확인하게 한다(FR-82). */
  public List<String> sources() {
    return sources;
  }

  /** 규칙 버전 한 줄: 출처를 {@code " + "} 로 이은 것. */
  public String version() {
    return sources.isEmpty() ? "(규칙 없음)" : String.join(" + ", sources);
  }

  /** 검토 임계값(%, FR-83). 어느 파일도 정하지 않으면 {@link #DEFAULT_THRESHOLD}. */
  public int threshold() {
    return threshold >= 0 ? threshold : DEFAULT_THRESHOLD;
  }

  /** 분류 하한(%). 가장 가까운 패턴의 일치율이 이보다 낮으면 미분류. */
  public int floor() {
    return floor >= 0 ? floor : DEFAULT_FLOOR;
  }

  /** 역할 규칙(우선 순서). */
  public List<RoleRule> roles() {
    return roles;
  }

  /** 커넥터 규칙(우선 순서). */
  public List<RoleRule> connectors() {
    return connectors;
  }

  /** 정식 패턴 전부(꺼진 것 포함, 파일 순서). */
  public List<PatternDef> patterns() {
    return patterns;
  }

  /** 분류에 쓰는 패턴. */
  public List<PatternDef> enabledPatterns() {
    return patterns.stream().filter(p -> !p.disabled()).toList();
  }

  public List<Variant> variants() {
    return variants;
  }

  public List<Exemption> exemptions() {
    return exemptions;
  }

  /** 진입점의 예외 표시(마지막 것). 없으면 null. */
  public Exemption exemption(String entry) {
    Exemption hit = null;
    for (Exemption e : exemptions) {
      if (e.entry().equals(entry)) {
        hit = e;
      }
    }
    return hit;
  }

  /** 규칙 문제: 정의되지 않은 역할·커넥터를 쓰는 패턴, 없는 패턴을 가리키는 변형. */
  public List<String> problems() {
    Set<String> roleNames = new LinkedHashSet<>();
    roles.forEach(r -> roleNames.add(r.role()));
    Set<String> connNames = new LinkedHashSet<>();
    connectors.forEach(r -> connNames.add("{" + r.role() + "}"));
    List<String> out = new ArrayList<>();
    for (PatternDef p : patterns) {
      for (Stage s : p.stages()) {
        boolean known = s.connector() ? connNames.contains(s.name()) : roleNames.contains(s.name());
        if (!known) {
          out.add("패턴 " + p.id() + " 의 단계 " + s.name() + " 를 판정하는 규칙이 없다");
        }
      }
    }
    Map<String, PatternDef> byId = new LinkedHashMap<>();
    patterns.forEach(p -> byId.put(p.id(), p));
    for (Variant v : variants) {
      if (!byId.containsKey(v.patternId())) {
        out.add("변형이 없는 패턴 " + v.patternId() + " 을 가리킨다");
      }
    }
    return out;
  }
}
