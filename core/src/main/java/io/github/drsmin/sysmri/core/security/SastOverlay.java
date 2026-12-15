package io.github.drsmin.sysmri.core.security;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 외부 도구 결과를 그래프에 얹는다(D-144). 결과마다 {@code sast:} 점검 노드 하나(같은 노드 계약 + {@code sast.tool*}), 도구마다 표식
 * {@code sast-ext:<도구>}. 파일 경로는 그래프에 있는 파일 중 뒤쪽 경로가 가장 길게 맞는 것으로 바꾼다(SpotBugs 는 패키지 경로만, SonarQube
 * 는 프로젝트 기준 경로를 낸다). 같은 입력이면 같은 노드 id 라 두 번 얹어도 그대로다.
 */
public final class SastOverlay {

  /** 도구 표식 노드 id 접두. */
  public static final String TOOL_PREFIX = "sast-ext:";

  public static final String TOOL = "sast.tool";
  public static final String TOOL_RULE = "sast.tool.rule";
  public static final String TOOL_LEVEL = "sast.tool.level";
  public static final String TOOL_CWE = "sast.tool.cwe";

  public static final String EXT_VERSION = "sast.ext.version";
  public static final String EXT_SOURCE = "sast.ext.source";
  public static final String EXT_TOTAL = "sast.ext.total";
  public static final String EXT_KEPT = "sast.ext.kept";
  public static final String EXT_SKIPPED = "sast.ext.skipped";
  public static final String EXT_SUPPRESSED = "sast.ext.suppressed";
  public static final String EXT_UNPLACED = "sast.ext.unplaced";

  private SastOverlay() {}

  /** 얹은 그래프. 묶음이 없으면 그대로. */
  public static CodeGraph apply(CodeGraph graph, List<SastImport.Batch> batches) {
    if (batches.isEmpty()) {
      return graph;
    }
    Files files = new Files(graph);
    Map<String, CodeNode> nodes = new LinkedHashMap<>(graph.nodes());
    Map<String, Map<String, String>> tools = new TreeMap<>();
    for (SastImport.Batch b : batches) {
      Map<String, String> t = tools.computeIfAbsent(b.tool(), k -> new LinkedHashMap<>());
      if (!b.version().isEmpty()) {
        t.put(EXT_VERSION, b.version());
      }
      t.merge(EXT_SOURCE, fileName(b.source()), (x, y) -> x.contains(y) ? x : x + ", " + y);
      add(t, EXT_TOTAL, b.total());
      add(t, EXT_SKIPPED, b.skipped());
      add(t, EXT_SUPPRESSED, b.suppressed());
      int kept = 0;
      int unplaced = 0;
      for (SastImport.Result r : b.results()) {
        String path = files.place(r.uri());
        if (path == null) {
          unplaced++;
          path = r.uri().isEmpty() ? "(경로 없음)" : r.uri();
        }
        CodeNode n = node(r, path, files.language(path));
        nodes.put(n.id(), n);
        kept++;
      }
      add(t, EXT_KEPT, kept);
      add(t, EXT_UNPLACED, unplaced);
    }
    tools.forEach(
        (tool, attrs) ->
            nodes.put(
                TOOL_PREFIX + tool,
                new CodeNode(TOOL_PREFIX + tool, NodeKind.CONTAINER, "sast", tool, "", attrs)));
    return new CodeGraph(new ArrayList<>(nodes.values()), graph.edges());
  }

  private static void add(Map<String, String> m, String key, int n) {
    m.merge(
        key,
        String.valueOf(n),
        (a, b) -> String.valueOf(Integer.parseInt(a) + Integer.parseInt(b)));
  }

  private static String fileName(String source) {
    String s = source.replace('\\', '/');
    return s.substring(s.lastIndexOf('/') + 1);
  }

  private static CodeNode node(SastImport.Result r, String path, String language) {
    SastRule rule = SastMapping.rule(r.cwe(), r.ruleId(), r.ruleName(), r.category());
    Map<String, String> a = new LinkedHashMap<>();
    a.put(SastScan.RULE, rule.id());
    if (rule == SastRule.EXTERNAL) {
      a.put(SastScan.VARIANT, r.level());
    }
    a.put(SastScan.CERTAINTY, "inferred");
    a.put(SastScan.EVIDENCE, r.message());
    a.put(TOOL, r.tool());
    a.put(TOOL_RULE, r.ruleId());
    a.put(TOOL_LEVEL, r.level());
    if (!r.cwe().isEmpty()) {
      a.put(TOOL_CWE, r.cwe());
    }
    String safeRule = r.ruleId().replaceAll("[^A-Za-z0-9_.\\-]", "_");
    return new CodeNode(
        SastScan.PREFIX
            + language
            + ":"
            + path
            + ":"
            + r.line()
            + ":x."
            + r.tool()
            + "."
            + safeRule,
        NodeKind.CONTAINER,
        language,
        rule == SastRule.EXTERNAL
            ? (r.ruleName().isEmpty() ? r.ruleId() : r.ruleName())
            : rule.title(),
        path + ":" + r.line(),
        a);
  }

  /** 그래프에 있는 파일 경로(노드 위치에서 줄을 뗀 것) — 결과 경로를 맞출 때. */
  static final class Files {
    private final Map<String, List<String>> byName = new HashMap<>();
    private final Map<String, String> language = new HashMap<>();

    Files(CodeGraph g) {
      for (CodeNode n : g.nodes().values()) {
        String loc = n.location();
        if (loc == null || loc.isEmpty() || n.id().startsWith(SastScan.PREFIX)) {
          continue;
        }
        String p = loc.replaceFirst(":\\d+$", "").replace('\\', '/');
        if (language.putIfAbsent(p, n.language()) == null) {
          byName.computeIfAbsent(name(p), k -> new ArrayList<>()).add(p);
        }
      }
    }

    private static String name(String p) {
      return p.substring(p.lastIndexOf('/') + 1);
    }

    /** 그래프 경로. 못 맞추거나 둘 이상이 같은 만큼 맞으면 null. */
    String place(String uri) {
      if (uri.isEmpty()) {
        return null;
      }
      if (language.containsKey(uri)) {
        return uri;
      }
      List<String> cands = byName.getOrDefault(name(uri), List.of());
      String[] u = uri.split("/");
      String best = null;
      int bestScore = 0;
      boolean tie = false;
      for (String c : cands) {
        int s = suffix(u, c.split("/"));
        if (s > bestScore) {
          best = c;
          bestScore = s;
          tie = false;
        } else if (s == bestScore && s > 0) {
          tie = true;
        }
      }
      return tie ? null : best;
    }

    /** 뒤에서부터 같은 조각 수. 한쪽 경로가 다른 쪽 뒤에 통째로 들어가야 같은 파일로 본다 — 파일 이름만 같은 다른 파일은 0. */
    private static int suffix(String[] u, String[] p) {
      int s = 0;
      while (s < u.length && s < p.length && u[u.length - 1 - s].equals(p[p.length - 1 - s])) {
        s++;
      }
      return s < u.length && s < p.length ? 0 : s;
    }

    String language(String path) {
      String l = language.get(path);
      if (l != null && !l.isEmpty()) {
        return l;
      }
      String ext = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
      return switch (ext) {
        case "java", "jsp", "xml", "properties", "kt" -> "java";
        case "py" -> "python";
        case "js", "jsx", "ts", "tsx", "mjs", "cjs" -> "js";
        case "php" -> "php";
        default -> "other";
      };
    }
  }
}
