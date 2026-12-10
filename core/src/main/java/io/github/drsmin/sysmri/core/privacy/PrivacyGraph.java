package io.github.drsmin.sysmri.core.privacy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.security.SastScan;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 개인정보 흐름 판정(D-120)이 그래프에서 한 번 모아 두는 것: 호출을 거꾸로 따라갈 길, SQL → 테이블 엣지, 파일 줄 → 담은 메서드, 마스킹·암호화 사실을 가진
 * 메서드, 원문 사실(화면·URL·외부 전송), 점검 표식, DDL 컬럼, 로그 민감값 위치. 거슬러 오르기({@link #reach})도 여기서 한다.
 */
final class PrivacyGraph {

  private static final int DEPTH = 8;

  /** 이름으로 본 마스킹·암호화 메서드(호출 그래프의 불린 쪽). */
  private static final Pattern MASK_NAME =
      Pattern.compile("(?i)^(?:mask|masking|redact)|mask(?:ing)?$");

  private static final Pattern CRYPTO_NAME =
      Pattern.compile(
          "(?i)^(?:en|de)crypt|^(?:enc|dec)(?!ode|imal|lare|line|rease|ide|ision)[A-Z_]|^(?:enc|dec)$|cipher");

  final CodeGraph g;
  final Map<String, Map<String, PiiDdl.Column>> ddl = new TreeMap<>();
  final Map<String, List<CodeEdge>> sqlEdges = new HashMap<>();
  final List<CodeNode> sinks = new ArrayList<>();
  final Map<String, Integer> scanned = new TreeMap<>();
  final List<String> logs = new ArrayList<>();
  private final Map<String, List<String>> callers = new HashMap<>();
  private final Map<String, List<String>> callees = new HashMap<>();
  private final Map<String, TreeMap<Integer, CodeNode>> owners = new HashMap<>();
  private final Set<String> maskOwners = new HashSet<>();
  private final Set<String> cryptoOwners = new HashSet<>();
  private final Map<String, Reach> memo = new HashMap<>();
  private final Pattern userMask;
  private final Pattern userCrypto;

  /** 거슬러 올라 본 것: 닿는 진입점(전부)·길 위 마스킹·암호화. */
  record Reach(List<String> entries, boolean masked, boolean crypto) {
    static final Reach NONE = new Reach(List.of(), false, false);
  }

  PrivacyGraph(
      CodeGraph g, PrivacyConfig cfg, PiiDict dict, Map<String, Map<String, PiiDdl.Column>> extra) {
    this.g = g;
    this.userMask = cfg.mask();
    this.userCrypto = cfg.crypto();
    PiiDdl.merge(ddl, extra);
    for (CodeEdge e : g.edges()) {
      edge(e);
    }
    List<CodeNode> sorted = List.copyOf(new TreeMap<>(g.nodes()).values());
    sorted.forEach(n -> node(n, dict));
    sorted.stream().filter(PiiScan::isFact).forEach(this::fact);
  }

  private void edge(CodeEdge e) {
    switch (e.kind()) {
      case CALLS -> {
        callers.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e.from());
        callees.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e.to());
      }
      case ROUTES_TO, EXECUTES ->
          callers.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e.from());
      case READS, WRITES -> sqlEdges.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e);
      default -> {}
    }
  }

  private void node(CodeNode n, PiiDict dict) {
    if (n.kind() == NodeKind.FUNCTION || n.kind() == NodeKind.ENTRYPOINT) {
      owner(n);
    } else if (n.kind() == NodeKind.TABLE) {
      Map<String, PiiDdl.Column> c = PiiDdl.fromAttributes(n.attributes());
      if (!c.isEmpty()) {
        PiiDdl.merge(ddl, Map.of(n.name().toUpperCase(Locale.ROOT), c));
      }
    } else if (n.kind() == NodeKind.CONTAINER
        && n.id().startsWith(SastScan.SCAN_PREFIX)
        && "true".equals(n.attributes().get(PiiScan.MARKER))) {
      scanned.merge(
          n.language(),
          Integer.parseInt(n.attributes().getOrDefault(SastScan.FILES, "0")),
          Integer::sum);
    } else if (n.kind() == NodeKind.CONTAINER
        && n.id().startsWith(SastScan.PREFIX)
        && "log.sensitive".equals(n.attributes().get(SastScan.RULE))
        && !dict.find(n.attributes().getOrDefault(SastScan.EVIDENCE, "")).isEmpty()) {
      logs.add(n.location());
    }
  }

  private void fact(CodeNode n) {
    PiiScan.Fact f = PiiScan.factOf(n);
    if (f == PiiScan.Fact.MASK || f == PiiScan.Fact.CRYPTO) {
      CodeNode o = owner(n.location());
      if (o != null) {
        (f == PiiScan.Fact.MASK ? maskOwners : cryptoOwners).add(o.id());
      }
    } else if (f != null) {
      sinks.add(n);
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

  /** 이 위치(파일:줄)를 담은 메서드·화면(모르면 null). */
  CodeNode owner(String location) {
    int c = location.lastIndexOf(':');
    TreeMap<Integer, CodeNode> in = c < 0 ? null : owners.get(location.substring(0, c));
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

  Reach reach(CodeNode start) {
    return memo.computeIfAbsent(start.id(), k -> walk(start));
  }

  private Reach walk(CodeNode start) {
    TreeSet<String> entries = new TreeSet<>();
    Set<String> seen = new HashSet<>();
    Deque<String[]> dq = new ArrayDeque<>();
    dq.add(new String[] {start.id(), "0"});
    seen.add(start.id());
    boolean masked = false;
    boolean crypto = false;
    while (!dq.isEmpty()) {
      String[] cur = dq.poll();
      CodeNode n = g.nodes().get(cur[0]);
      if (n != null && n.kind() == NodeKind.ENTRYPOINT) {
        entries.add(n.name());
      }
      masked |= maskOwners.contains(cur[0]) || calls(cur[0], MASK_NAME, userMask);
      crypto |= cryptoOwners.contains(cur[0]) || calls(cur[0], CRYPTO_NAME, userCrypto);
      int d = Integer.parseInt(cur[1]);
      for (String from : d >= DEPTH ? List.<String>of() : callers.getOrDefault(cur[0], List.of())) {
        if (seen.add(from)) {
          dq.add(new String[] {from, String.valueOf(d + 1)});
        }
      }
    }
    return new Reach(List.copyOf(entries), masked, crypto);
  }

  /** 이 함수가 이름이 마스킹·암호화인 메서드를 부르나. */
  private boolean calls(String id, Pattern builtin, Pattern user) {
    for (String to : callees.getOrDefault(id, List.of())) {
      CodeNode n = g.nodes().get(to);
      String name = n == null ? to : n.name();
      String simple = name.replaceAll("\\(.*", "");
      simple = simple.substring(Math.max(simple.lastIndexOf('.'), simple.lastIndexOf('#')) + 1);
      if (builtin.matcher(simple).find() || user != null && user.matcher(name).find()) {
        return true;
      }
    }
    return false;
  }

  /** TABLE 노드(이름으로, 없으면 null). */
  CodeNode table(String name) {
    CodeNode t = g.nodes().get("table:" + name);
    if (t != null) {
      return t;
    }
    return g.nodes().values().stream()
        .filter(n -> n.kind() == NodeKind.TABLE && n.name().equalsIgnoreCase(name))
        .findFirst()
        .orElse(null);
  }
}
