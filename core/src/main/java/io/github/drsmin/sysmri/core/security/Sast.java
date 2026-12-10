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
 */
public record Sast(List<SastFinding> findings, Map<String, Integer> scanned) {

  /** 중요도 순서. */
  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /** 화면·거래를 찾아 거슬러 올라가는 깊이. */
  private static final int ENTRY_DEPTH = 8;

  /** 소견 하나에 싣는 화면·거래 수. */
  private static final int ENTRY_MAX = 5;

  public Sast {
    findings = List.copyOf(findings);
    scanned = Map.copyOf(new TreeMap<>(scanned));
  }

  public static Sast of(CodeGraph graph, SastConfig cfg) {
    Index ix = new Index(graph);
    Entries entries = new Entries(graph);
    List<SastFinding> out = new ArrayList<>();
    for (CodeNode n : ix.hits) {
      SastFinding f = fromHit(n, cfg, ix, entries);
      if (f != null) {
        out.add(f);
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
    out.sort(
        Comparator.comparingInt((SastFinding f) -> rank(f.level()))
            .thenComparing(SastFinding::certainty)
            .thenComparing(SastFinding::rule)
            .thenComparing(SastFinding::location));
    return new Sast(out, ix.scanned);
  }

  private static SastFinding fromHit(CodeNode n, SastConfig cfg, Index ix, Entries entries) {
    SastRule rule;
    try {
      rule = SastRule.of(n.attributes().getOrDefault(SastScan.RULE, ""));
    } catch (IllegalArgumentException e) {
      return null; // 다른 판의 규칙
    }
    if (cfg.off(rule) || rule == SastRule.SECRET && ix.agentSecrets.contains(n.location())) {
      return null; // 에이전트 장 "키 하드코딩" 에 이미 있다
    }
    String variant = n.attributes().getOrDefault(SastScan.VARIANT, "");
    CodeNode owner = owner(ix.owners, n.location());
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
        owner == null ? List.of() : entries.of(owner));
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
        entries.of(q));
  }

  /** 그래프 한 번 훑어 모은 것: 점검 노드·매퍼·담은 곳·에이전트 장 비밀값 줄. */
  private static final class Index {
    final Map<String, Integer> scanned = new TreeMap<>();
    final Set<String> agentSecrets = new HashSet<>();
    final Map<String, TreeMap<Integer, CodeNode>> owners = new HashMap<>();
    final List<CodeNode> hits = new ArrayList<>();
    final List<CodeNode> mappers = new ArrayList<>();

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
