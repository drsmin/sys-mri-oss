package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 분석이 끊기거나 정하지 못한 곳(요구사항 §6 {@code list_unresolved}, D-085). 저장된 그래프만 보고 다섯 갈래로 모은다:
 *
 * <ul>
 *   <li>{@code candidate} — 낮음(후보) 엣지. 같은 호출 지점(from·location)의 후보는 한 항목으로 묶는다.
 *   <li>{@code ambiguous} — 오버로드·URL 이 여럿과 맞아 하나로 정하지 못한 연결({@code java.resolution=ambiguous}).
 *   <li>{@code sql} — 테이블로 이어지지 않는 SQL(시퀀스·프로시저·동적). 까닭은 trace_flow 의 {@code sqlWithoutTables} 와
 *       같다.
 *   <li>{@code entry} — 나가는 흐름 엣지가 하나도 없는 화면·URL(호출 URL·거래코드를 못 찾았을 수 있다).
 *   <li>{@code telegram} — 코드가 읽는 전문 길이가 레이아웃과 다른 연결({@code telegram.mismatch}).
 * </ul>
 *
 * 분석 중 없는 노드를 가리켜 버린 엣지(dangling)는 그래프에 남지 않아 여기 없다 — 수는 {@code sysmri analyze} 출력에 있다. 같은 그래프 → 같은
 * 결과(정렬 결정적).
 */
public final class Unresolved {

  /** 갈래 이름(입력·출력 같은 소문자). 순서 = 출력 순서. */
  public static final List<String> KINDS =
      List.of("candidate", "ambiguous", "sql", "entry", "telegram");

  /** 후보 묶음 하나에 싣는 대상 수 상한. */
  static final int TARGETS_MAX = 10;

  /**
   * 끊긴 곳 하나.
   *
   * @param kind 갈래({@link #KINDS})
   * @param node 끊긴 노드(호출하는 쪽·SQL·화면)
   * @param location 근거 파일:줄
   * @param reason 까닭(사람이 읽는 한 줄)
   * @param targets 후보·모호 대상(그 밖 갈래는 빈 목록)
   */
  public record Item(
      String kind, String node, String location, String reason, List<String> targets) {

    public Item {
      targets = List.copyOf(targets);
    }
  }

  private Unresolved() {}

  /** 전부 모은다(갈래 순 → 노드 → 위치). */
  public static List<Item> of(GraphQuery q) {
    List<Item> out = new ArrayList<>();
    out.addAll(grouped(q, "candidate", e -> Confidence.of(e) == Confidence.LOW));
    out.addAll(
        grouped(
            q,
            "ambiguous",
            e ->
                "ambiguous".equals(e.attributes().get("java.resolution"))
                    && Confidence.of(e) != Confidence.LOW));
    out.addAll(sqls(q));
    out.addAll(entries(q));
    out.addAll(telegrams(q));
    return out;
  }

  /** 갈래만 골라 낸다. 빈 집합이면 전부. */
  public static List<Item> of(GraphQuery q, Set<String> kinds) {
    List<Item> all = of(q);
    return kinds.isEmpty() ? all : all.stream().filter(i -> kinds.contains(i.kind())).toList();
  }

  /** 갈래별 개수(모든 갈래, 0 포함, {@link #KINDS} 순). */
  public static Map<String, Integer> counts(List<Item> items) {
    Map<String, Integer> m = new LinkedHashMap<>();
    KINDS.forEach(k -> m.put(k, 0));
    items.forEach(i -> m.merge(i.kind(), 1, Integer::sum));
    return m;
  }

  /**
   * 응답 모양(MCP {@code list_unresolved}·웹 같은 모양): {@code total}·{@code counts}(골라 낸 갈래 기준이 아니라
   * 전체)·{@code truncated}·{@code items}.
   */
  public static Map<String, Object> map(GraphQuery q, Set<String> kinds, int limit) {
    List<Item> all = of(q);
    List<Item> picked =
        kinds.isEmpty() ? all : all.stream().filter(i -> kinds.contains(i.kind())).toList();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("total", picked.size());
    m.put("counts", counts(all));
    m.put("truncated", picked.size() > limit);
    List<Object> items = new ArrayList<>();
    for (Item i : picked.subList(0, Math.min(limit, picked.size()))) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("kind", i.kind());
      o.put("node", i.node());
      o.put("location", i.location());
      o.put("reason", i.reason());
      if (!i.targets().isEmpty()) {
        o.put("targets", i.targets());
      }
      items.add(o);
    }
    m.put("items", items);
    return m;
  }

  /** 입력 갈래 이름 검사. 모르는 이름이면 예외. */
  public static String kind(String text) {
    String k = text.trim().toLowerCase(Locale.ROOT);
    if (!KINDS.contains(k)) {
      throw new IllegalArgumentException("모르는 갈래: " + text + " — " + String.join("·", KINDS));
    }
    return k;
  }

  private static List<Item> grouped(
      GraphQuery q, String kind, java.util.function.Predicate<CodeEdge> pick) {
    Map<List<String>, TreeSet<String>> targets = new TreeMap<>(Unresolved::compareKey);
    Map<List<String>, CodeEdge> first = new LinkedHashMap<>();
    for (CodeEdge e : q.graph().edges()) {
      if (!pick.test(e)) {
        continue;
      }
      List<String> key = List.of(e.from(), e.attributes().getOrDefault("location", ""));
      targets.computeIfAbsent(key, k -> new TreeSet<>()).add(e.to());
      first.putIfAbsent(key, e);
    }
    List<Item> out = new ArrayList<>();
    targets.forEach(
        (key, to) -> {
          List<String> shown = new ArrayList<>(to);
          String reason = reason(kind, first.get(key), to.size());
          out.add(
              new Item(
                  kind,
                  key.get(0),
                  key.get(1),
                  reason,
                  shown.size() > TARGETS_MAX ? shown.subList(0, TARGETS_MAX) : shown));
        });
    return out;
  }

  private static int compareKey(List<String> a, List<String> b) {
    int c = a.get(0).compareTo(b.get(0));
    return c != 0 ? c : a.get(1).compareTo(b.get(1));
  }

  private static String reason(String kind, CodeEdge e, int n) {
    String via = e.attributes().get("java.via");
    String viaText = via == null ? "" : " (" + via + ")";
    if (kind.equals("ambiguous")) {
      return e.kind() == EdgeKind.ROUTES_TO
          ? "URL 을 받는 메서드가 " + n + "개라 하나로 정하지 못함"
          : "같은 이름 메서드(오버로드) " + n + "개 중 하나로 정하지 못함";
    }
    String ref = e.attributes().get("java.bean.ref");
    if (ref != null) {
      return "주입 설정 ref '" + ref + "' 를 소스에서 못 찾아 구현 " + n + "개를 후보로 이음" + viaText;
    }
    if ("candidate".equals(e.attributes().get("java.dispatch"))) {
      return "주입 근거가 없어 구현 " + n + "개를 후보로 이음" + viaText;
    }
    return "근거가 약한 연결(낮음) " + n + "개";
  }

  private static List<Item> sqls(GraphQuery q) {
    List<Item> out = new ArrayList<>();
    for (CodeNode n : sortedNodes(q, NodeKind.QUERY)) {
      boolean table = false;
      for (CodeEdge e : q.outgoing(n.id())) {
        if (e.kind() == EdgeKind.READS || e.kind() == EdgeKind.WRITES) {
          table = true;
          break;
        }
      }
      if (!table) {
        out.add(new Item("sql", n.id(), n.location(), LooseSqls.reason(n), List.of()));
      }
    }
    return out;
  }

  private static List<Item> entries(GraphQuery q) {
    List<Item> out = new ArrayList<>();
    for (CodeNode n : sortedNodes(q, NodeKind.ENTRYPOINT)) {
      if (q.outgoing(n.id()).isEmpty()) {
        out.add(
            new Item(
                "entry",
                n.id(),
                n.location(),
                "나가는 흐름이 없음 — 호출 URL·거래코드를 못 찾았거나 정적 화면",
                List.of()));
      }
    }
    return out;
  }

  private static List<Item> telegrams(GraphQuery q) {
    List<CodeEdge> picked = new ArrayList<>();
    for (CodeEdge e : q.graph().edges()) {
      if (e.attributes().containsKey("telegram.mismatch")) {
        picked.add(e);
      }
    }
    picked.sort(
        Comparator.comparing(CodeEdge::from)
            .thenComparing(e -> e.attributes().getOrDefault("location", ""))
            .thenComparing(CodeEdge::to));
    List<Item> out = new ArrayList<>();
    for (CodeEdge e : picked) {
      out.add(
          new Item(
              "telegram",
              e.from(),
              e.attributes().getOrDefault("location", ""),
              "전문 길이가 레이아웃과 다름: " + e.attributes().get("telegram.mismatch"),
              List.of(e.to())));
    }
    return out;
  }

  private static List<CodeNode> sortedNodes(GraphQuery q, NodeKind kind) {
    return q.graph().nodes().values().stream()
        .filter(n -> n.kind() == kind)
        .sorted(Comparator.comparing(CodeNode::id))
        .toList();
  }
}
