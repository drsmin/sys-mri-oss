package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentMeasured.Dist;
import io.github.drsmin.sysmri.core.agent.AgentTraces.Span;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Tool;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * RAG 파이프라인 부품과 검색 실측(D-118). 언어 플러그인이 실은 CONTAINER {@code rag:} 노드({@code rag.kind}=
 * splitter·embedding·store·retriever·reranker, {@code rag.*} 값, {@code rag.owner})만 읽는다. 부품을 쓰는
 * 에이전트는 부르는 함수가 그 에이전트의 도구·노드이거나, 에이전트를 정의한 파일에 있을 때로 잇는다.
 *
 * @param parts 부품(파일·줄 순)
 * @param searches 트레이스의 검색(retriever) 단계 — 스팬 이름별
 */
public record AgentRag(List<Part> parts, List<Search> searches) {

  public static final List<String> KINDS =
      List.of("splitter", "embedding", "store", "retriever", "reranker");

  public AgentRag {
    parts = List.copyOf(parts);
    searches = List.copyOf(searches);
  }

  /**
   * 부품 하나.
   *
   * @param kind splitter·embedding·store·retriever·reranker
   * @param agents 쓰는 에이전트 이름
   * @param inAgent 부르는 함수가 에이전트 도구·노드인가(아니면 같은 파일이라 이은 것)
   */
  public record Part(
      String id,
      String kind,
      String name,
      String location,
      List<String> agents,
      boolean inAgent,
      Map<String, String> attrs) {
    public Part {
      agents = List.copyOf(agents);
      attrs = Map.copyOf(attrs);
    }

    /** {@code rag.<key>} 값(없으면 빈 값). */
    public String get(String key) {
      return attrs.getOrDefault("rag." + key, "");
    }

    public boolean is(String key) {
      return "true".equals(get(key));
    }

    /** 숫자 값(없거나 숫자가 아니면 -1). */
    public double num(String key) {
      try {
        return Double.parseDouble(get(key).replace("_", ""));
      } catch (NumberFormatException e) {
        return -1;
      }
    }

    /** 위치의 파일 경로. */
    public String file() {
      int c = location.lastIndexOf(':');
      return c < 0 ? location : location.substring(0, c);
    }
  }

  /**
   * 트레이스 검색 단계 하나(스팬 이름별).
   *
   * @param ms 걸린 시간 분포
   * @param docs 한 번에 돌려준 문서 수 평균(모르면 -1)
   * @param chars 한 번에 돌려준 본문 글자 수 평균(모르면 -1)
   */
  public record Search(String name, int calls, int failed, Dist ms, double docs, double chars) {}

  public static AgentRag none() {
    return new AgentRag(List.of(), List.of());
  }

  public boolean isEmpty() {
    return parts.isEmpty() && searches.isEmpty();
  }

  public List<Part> of(String kind) {
    return parts.stream().filter(p -> p.kind().equals(kind)).toList();
  }

  // ───────────────────────── 만들기 ─────────────────────────

  static AgentRag of(
      Map<String, CodeNode> nodes,
      Map<String, List<CodeEdge>> out,
      List<Agent> agents,
      List<Tool> tools,
      AgentTraces traces) {
    List<Part> parts = new ArrayList<>();
    for (CodeNode n : nodes.values()) {
      if (n.kind() != NodeKind.CONTAINER || !n.id().startsWith("rag:")) {
        continue;
      }
      Map<String, String> a = n.attributes();
      String owner = a.getOrDefault("rag.owner", "");
      List<String> direct = users(owner, out, agents, tools);
      parts.add(
          new Part(
              n.id(),
              a.getOrDefault("rag.kind", ""),
              n.name(),
              n.location(),
              direct.isEmpty() ? sameFile(n.location(), agents) : direct,
              !direct.isEmpty(),
              a));
    }
    parts.sort(
        java.util.Comparator.comparing(Part::file)
            .thenComparingInt(p -> line(p.location()))
            .thenComparing(Part::id));
    return new AgentRag(parts, searches(traces));
  }

  private static int line(String location) {
    int c = location.lastIndexOf(':');
    try {
      return c < 0 ? 0 : Integer.parseInt(location.substring(c + 1));
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  /** 부르는 함수가 도구·노드인 에이전트. */
  private static List<String> users(
      String owner, Map<String, List<CodeEdge>> out, List<Agent> agents, List<Tool> tools) {
    Set<String> names = new LinkedHashSet<>();
    for (Tool t : tools) {
      if (t.id().equals(owner)) {
        names.addAll(t.agents());
      }
    }
    for (Agent ag : agents) {
      for (CodeEdge e : out.getOrDefault(ag.id(), List.of())) {
        if (e.kind() == EdgeKind.ROUTES_TO && e.to().equals(owner)) {
          names.add(ag.name());
        }
      }
    }
    return new ArrayList<>(names);
  }

  /** 같은 파일에 정의한 에이전트. */
  private static List<String> sameFile(String location, List<Agent> agents) {
    String file = location.contains(":") ? location.substring(0, location.lastIndexOf(':')) : "";
    List<String> names = new ArrayList<>();
    for (Agent ag : agents) {
      if (ag.location().startsWith(file + ":")) {
        names.add(ag.name());
      }
    }
    return names;
  }

  private static List<Search> searches(AgentTraces traces) {
    Map<String, List<Span>> by = new LinkedHashMap<>();
    for (Span s : traces.spans()) {
      if (s.kind().equals("retriever")) {
        by.computeIfAbsent(s.name().isEmpty() ? "retriever" : s.name(), k -> new ArrayList<>())
            .add(s);
      }
    }
    List<Search> list = new ArrayList<>();
    by.forEach(
        (name, ss) ->
            list.add(
                new Search(
                    name,
                    ss.size(),
                    (int) ss.stream().filter(Span::failed).count(),
                    Dist.of(ss.stream().map(Span::ms).toList()),
                    avg(ss.stream().mapToLong(Span::docs).toArray()),
                    avg(ss.stream().mapToLong(Span::docChars).toArray()))));
    return list;
  }

  private static double avg(long[] xs) {
    long n = 0;
    long sum = 0;
    for (long x : xs) {
      if (x >= 0) {
        n++;
        sum += x;
      }
    }
    return n == 0 ? -1 : (double) sum / n;
  }
}
