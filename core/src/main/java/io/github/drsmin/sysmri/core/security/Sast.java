package io.github.drsmin.sysmri.core.security;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import io.github.drsmin.sysmri.core.tuning.SqlTuning;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 코드 보안 점검(SAST, D-119) 판정. 언어 플러그인이 그래프에 실은 점검 노드({@link SastScan})와 매퍼 SQL 의 문자열 치환({@code
 * sql.subst})을 모아 중요도(기준 파일 {@code sast.*})를 붙이고, 소견마다 담은 메서드와 닿는 화면·거래를 잇는다. 새 분석은 없다 — 같은 그래프·같은
 * 기준 → 같은 소견.
 *
 * @param findings 소견(중요도 → 확인 수준 → 규칙 → 위치 순)
 * @param scanned 언어 → 점검한 파일 수(비면 점검하지 않은 그래프 — D-119 전 스냅샷)
 * @param tools 합친 외부 도구(D-144, 이름 순, 없으면 빈 목록)
 */
public record Sast(List<SastFinding> findings, Map<String, Integer> scanned, List<SastTool> tools) {

  /** 외부 도구 소견을 sys-mri 소견과 같은 곳으로 볼 줄 차이(도구마다 줄을 잡는 자리가 조금 다르다). */
  public static final int NEAR_LINES = 2;

  /** 중요도 순서. */
  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /** 화면·거래를 찾아 거슬러 올라가는 깊이. */
  private static final int ENTRY_DEPTH = 8;

  /** 소견 하나에 싣는 화면·거래 수. */
  private static final int ENTRY_MAX = 5;

  public Sast {
    findings = List.copyOf(findings);
    scanned = Map.copyOf(new TreeMap<>(scanned));
    tools = List.copyOf(tools);
  }

  public Sast(List<SastFinding> findings, Map<String, Integer> scanned) {
    this(findings, scanned, List.of());
  }

  public static Sast of(CodeGraph graph, SastConfig cfg) {
    Index ix = new Index(graph);
    Entries entries = new Entries(graph);
    List<SastFinding> out = new ArrayList<>();
    List<SastFinding> ext = new ArrayList<>();
    for (CodeNode n : ix.hits) {
      SastFinding f = fromHit(n, cfg, ix, entries);
      if (f != null) {
        (f.externalOnly() ? ext : out).add(f);
      }
    }
    if (!cfg.off(SastRule.SQL_INJECTION)) {
      for (CodeNode q : ix.mappers) {
        SastFinding f = fromMapper(q, cfg, entries);
        if (f != null) {
          out.add(f);
        }
      }
    }
    Map<String, int[]> overlap = merge(out, ext);
    out.sort(
        Comparator.comparingInt((SastFinding f) -> rank(f.level()))
            .thenComparing(SastFinding::certainty)
            .thenComparing(SastFinding::rule)
            .thenComparing(SastFinding::location));
    return new Sast(out, ix.scanned, tools(ix.toolNodes, out, overlap));
  }

  /**
   * 외부 도구 소견을 합친다(D-144): 같은 파일·같은 규칙·줄 차이 {@value #NEAR_LINES} 안의 소견이 있으면 그 소견에 도구 이름만 더하고(먼저
   * sys-mri 소견, 다음 먼저 들어온 다른 도구 소견), 없으면 같은 메서드 안 같은 규칙 소견이 꼭 하나일 때 그것에, 그래도 없으면 따로 싣는다. 대응 규칙이 없는
   * 것(external)은 같은 줄일 때만 합친다.
   *
   * @return 도구 → {sys-mri 와 합친 수}
   */
  private static Map<String, int[]> merge(List<SastFinding> out, List<SastFinding> ext) {
    Map<String, int[]> overlap = new TreeMap<>();
    ext.sort(
        Comparator.comparing((SastFinding f) -> f.tools().get(0))
            .thenComparing(SastFinding::location));
    for (SastFinding e : ext) {
      String tool = e.tools().get(0);
      overlap.computeIfAbsent(tool, k -> new int[1]);
      int at = near(out, e, tool);
      if (at < 0) {
        at = sameOwner(out, e, tool);
      }
      if (at < 0) {
        out.add(e);
      } else {
        SastFinding f = out.get(at);
        if (!f.externalOnly()) {
          overlap.get(tool)[0]++;
        }
        out.set(at, f.withTools(e.tools(), e.toolRules()));
      }
    }
    return overlap;
  }

  /** 같은 파일·같은 규칙·줄 차이 안에서 가장 가까운 소견(같은 거리면 sys-mri 쪽). 없으면 -1. */
  private static int near(List<SastFinding> out, SastFinding e, String tool) {
    int at = -1;
    int best = Integer.MAX_VALUE;
    int limit = e.rule() == SastRule.EXTERNAL ? 0 : NEAR_LINES;
    for (int i = 0; i < out.size(); i++) {
      SastFinding f = out.get(i);
      int d = Math.abs(f.line() - e.line());
      // 같은 도구는 같은 줄의 다른 규칙 id 만 합친다(SQL_INJECTION_JDBC + SQL_NONCONSTANT…)
      boolean same = f.rule() == e.rule() && f.path().equals(e.path());
      int score = d * 2 + (f.externalOnly() ? 1 : 0);
      if (same && d <= limit && !(f.tools().contains(tool) && d != 0) && score < best) {
        best = score;
        at = i;
      }
    }
    return at;
  }

  /**
   * 줄이 떨어져 있어도 같은 메서드 안에서 같은 규칙 소견이 꼭 하나면 그것(도구마다 잡는 줄이 다르다 — sys-mri 는 파서 만드는 줄, SpotBugs 는 parse
   * 줄). 없거나 둘 이상이면 -1.
   */
  private static int sameOwner(List<SastFinding> out, SastFinding e, String tool) {
    if (e.owner().isEmpty()) {
      return -1;
    }
    int at = -1;
    for (int i = 0; i < out.size(); i++) {
      SastFinding f = out.get(i);
      if (f.rule() == e.rule()
          && f.path().equals(e.path())
          && f.owner().equals(e.owner())
          && !f.tools().contains(tool)
          && e.rule() != SastRule.EXTERNAL) {
        if (at >= 0) {
          return -1;
        }
        at = i;
      }
    }
    return at;
  }

  private static List<SastTool> tools(
      List<CodeNode> markers, List<SastFinding> findings, Map<String, int[]> overlap) {
    List<SastTool> out = new ArrayList<>();
    for (CodeNode n : markers) {
      Map<String, String> a = n.attributes();
      String name = n.name();
      int only =
          (int)
              findings.stream()
                  .filter(f -> f.tools().size() == 1 && f.tools().get(0).equals(name))
                  .count();
      out.add(
          new SastTool(
              name,
              a.getOrDefault(SastOverlay.EXT_VERSION, ""),
              a.getOrDefault(SastOverlay.EXT_SOURCE, ""),
              num(a, SastOverlay.EXT_TOTAL),
              num(a, SastOverlay.EXT_KEPT),
              num(a, SastOverlay.EXT_SKIPPED),
              num(a, SastOverlay.EXT_SUPPRESSED),
              num(a, SastOverlay.EXT_UNPLACED),
              overlap.getOrDefault(name, new int[1])[0],
              only));
    }
    return out;
  }

  private static int num(Map<String, String> a, String k) {
    try {
      return Integer.parseInt(a.getOrDefault(k, "0"));
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static SastFinding fromHit(CodeNode n, SastConfig cfg, Index ix, Entries entries) {
    SastRule rule;
    try {
      rule = SastRule.of(n.attributes().getOrDefault(SastScan.RULE, ""));
    } catch (IllegalArgumentException e) {
      return null; // 다른 판의 규칙
    }
    String variant = n.attributes().getOrDefault(SastScan.VARIANT, "");
    if (cfg.ignored(n.attributes().get(SastOverlay.TOOL_RULE))) {
      return null; // 기준 파일에서 끈 도구 규칙(sast.map.<id> = off)
    }
    SastRule m = cfg.mapped(n.attributes().get(SastOverlay.TOOL_RULE));
    if (m != null) {
      rule = m; // 기준 파일 대응표(sast.map.*) — 도구 규칙 id 를 사람이 맞춘 것
      variant = "";
    }
    if (cfg.off(rule) || rule == SastRule.SECRET && ix.agentSecrets.contains(n.location())) {
      return null; // 에이전트 장 "키 하드코딩" 에 이미 있다
    }
    CodeNode owner = owner(ix.owners, n.location());
    String tool = n.attributes().get(SastOverlay.TOOL);
    return new SastFinding(
        rule,
        variant,
        cfg.level(rule, variant),
        "statement".equals(n.attributes().get(SastScan.CERTAINTY))
            ? Certainty.STATEMENT
            : Certainty.INFERRED,
        n.language(),
        n.location(),
        n.attributes().getOrDefault(SastScan.EVIDENCE, ""),
        n.attributes().getOrDefault(SastScan.NOTE, ""),
        owner == null ? "" : owner.name(),
        owner == null ? List.of() : entries.of(owner),
        tool == null ? List.of(SastFinding.SELF) : List.of(tool),
        tool == null
            ? List.of()
            : List.of(tool + " " + n.attributes().getOrDefault(SastOverlay.TOOL_RULE, "")));
  }

  /** 매퍼 {@code ${}} 치환 → SQL 인젝션(갈래 mapper·paging). */
  private static SastFinding fromMapper(CodeNode q, SastConfig cfg, Entries entries) {
    String v = SqlTuning.substVariant(q.attributes());
    if (v == null) {
      return null;
    }
    String variant = v.isEmpty() ? "mapper" : v;
    String names = q.attributes().get("sql.subst");
    return new SastFinding(
        SastRule.SQL_INJECTION,
        variant,
        cfg.level(SastRule.SQL_INJECTION, variant),
        Certainty.STATEMENT,
        q.language(),
        q.location(),
        "${" + names.replace(",", "}, ${") + "}",
        "매퍼 문자열 치환 · SQL " + q.name(),
        q.name(),
        entries.of(q),
        List.of(SastFinding.SELF),
        List.of());
  }

  /** 그래프 한 번 훑어 모은 것: 점검 노드·매퍼·담은 곳·에이전트 장 비밀값 줄. */
  private static final class Index {
    final Map<String, Integer> scanned = new TreeMap<>();
    final Set<String> agentSecrets = new HashSet<>();
    final Map<String, TreeMap<Integer, CodeNode>> owners = new HashMap<>();
    final List<CodeNode> hits = new ArrayList<>();
    final List<CodeNode> mappers = new ArrayList<>();
    final List<CodeNode> toolNodes = new ArrayList<>();

    Index(CodeGraph graph) {
      for (CodeNode n : new TreeMap<>(graph.nodes()).values()) {
        sort(n);
        if (n.kind() == NodeKind.FUNCTION || n.kind() == NodeKind.ENTRYPOINT) {
          owner(n);
        }
        String s = n.attributes().get("secret.found");
        if (s != null) {
          secrets(n, s);
        }
      }
    }

    private void sort(CodeNode n) {
      if (n.kind() == NodeKind.CONTAINER && n.id().startsWith(SastScan.SCAN_PREFIX)) {
        scanned.merge(
            n.language(),
            Integer.parseInt(n.attributes().getOrDefault(SastScan.FILES, "0")),
            Integer::sum);
      } else if (n.kind() == NodeKind.CONTAINER && n.id().startsWith(SastScan.PREFIX)) {
        hits.add(n);
      } else if (n.kind() == NodeKind.CONTAINER && n.id().startsWith(SastOverlay.TOOL_PREFIX)) {
        toolNodes.add(n);
      } else if (n.kind() == NodeKind.QUERY
          && !n.attributes().getOrDefault("sql.subst", "").isBlank()) {
        mappers.add(n);
      }
    }

    private void owner(CodeNode n) {
      int c = n.location().lastIndexOf(':');
      if (c <= 0) {
        return;
      }
      try {
        owners
            .computeIfAbsent(n.location().substring(0, c), k -> new TreeMap<>())
            .putIfAbsent(Integer.parseInt(n.location().substring(c + 1)), n);
      } catch (NumberFormatException e) {
        // 줄 없는 위치는 담은 곳으로 쓰지 않는다
      }
    }

    private void secrets(CodeNode n, String s) {
      String path = n.location().replaceFirst(":\\d+$", "");
      for (String one : s.split(";")) {
        int colon = one.indexOf(':');
        if (colon > 0) {
          agentSecrets.add(path + ":" + one.substring(0, colon).trim());
        }
      }
    }
  }

  private static CodeNode owner(Map<String, TreeMap<Integer, CodeNode>> owners, String location) {
    int c = location.lastIndexOf(':');
    if (c < 0) {
      return null;
    }
    TreeMap<Integer, CodeNode> in = owners.get(location.substring(0, c));
    if (in == null) {
      return null;
    }
    try {
      Map.Entry<Integer, CodeNode> e = in.floorEntry(Integer.parseInt(location.substring(c + 1)));
      return e == null ? in.firstEntry().getValue() : e.getValue();
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** 점검 노드가 있는 그래프인가(D-119 뒤 분석). */
  public boolean scannedAny() {
    return !scanned.isEmpty();
  }

  /** 외부 도구 결과를 합쳤는가(D-144). */
  public boolean hasTools() {
    return !tools.isEmpty();
  }

  /** 도구 → 소견 수(합친 소견은 도구마다 센다, sys-mri 포함). */
  public Map<String, Long> byTool() {
    Map<String, Long> m = new LinkedHashMap<>();
    m.put(SastFinding.SELF, 0L);
    tools.forEach(t -> m.put(t.name(), 0L));
    findings.forEach(f -> f.tools().forEach(t -> m.merge(t, 1L, Long::sum)));
    return m;
  }

  /** 점검한 파일 수. */
  public int files() {
    return scanned.values().stream().mapToInt(Integer::intValue).sum();
  }

  public static int rank(String level) {
    int i = LEVELS.indexOf(level);
    return i < 0 ? LEVELS.size() : i;
  }

  public Map<String, Long> byLevel() {
    Map<String, Long> m = new LinkedHashMap<>();
    LEVELS.forEach(l -> m.put(l, 0L));
    findings.forEach(f -> m.merge(f.level(), 1L, Long::sum));
    return m;
  }

  public Map<Certainty, Long> byCertainty() {
    Map<Certainty, Long> m = new LinkedHashMap<>();
    m.put(Certainty.STATEMENT, 0L);
    m.put(Certainty.INFERRED, 0L);
    findings.forEach(f -> m.merge(f.certainty(), 1L, Long::sum));
    return m;
  }

  public Map<SastRule, Long> byRule() {
    Map<SastRule, Long> m = new TreeMap<>();
    findings.forEach(f -> m.merge(f.rule(), 1L, Long::sum));
    return m;
  }

  /** 소견이 있는 파일 수. */
  public long filesWithFindings() {
    return findings.stream().map(SastFinding::path).distinct().count();
  }

  /** 거꾸로 따라가 닿는 화면·거래(ENTRYPOINT) 이름. */
  private static final class Entries {
    private final Map<String, List<String>> callers = new HashMap<>();
    private final Map<String, CodeNode> nodes;
    private final Map<String, List<String>> memo = new HashMap<>();

    Entries(CodeGraph g) {
      this.nodes = g.nodes();
      for (CodeEdge e : g.edges()) {
        if (e.kind() != EdgeKind.CALLS
            && e.kind() != EdgeKind.ROUTES_TO
            && e.kind() != EdgeKind.EXECUTES) {
          continue; // 담기·읽기·쓰기는 거꾸로 따라가면 상관없는 화면까지 간다
        }
        callers.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e.from());
      }
    }

    List<String> of(CodeNode start) {
      return memo.computeIfAbsent(start.id(), k -> walk(start));
    }

    private List<String> walk(CodeNode start) {
      TreeSet<String> found = new TreeSet<>();
      Set<String> seen = new HashSet<>();
      Deque<String[]> q = new ArrayDeque<>();
      q.add(new String[] {start.id(), "0"});
      seen.add(start.id());
      while (!q.isEmpty()) {
        String[] cur = q.poll();
        CodeNode n = nodes.get(cur[0]);
        if (n != null && n.kind() == NodeKind.ENTRYPOINT) {
          found.add(n.name());
        }
        int d = Integer.parseInt(cur[1]);
        if (d >= ENTRY_DEPTH) {
          continue;
        }
        for (String from : callers.getOrDefault(cur[0], List.of())) {
          if (seen.add(from)) {
            q.add(new String[] {from, String.valueOf(d + 1)});
          }
        }
      }
      return found.stream().limit(ENTRY_MAX).toList();
    }
  }
}
