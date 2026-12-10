package io.github.drsmin.sysmri.core.model;

import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 결정론 검사용 정렬 덤프(NFR-21). 같은 그래프면 저장소·실행 순서와 상관없이 같은 문자열이 나온다.
 *
 * <p>한 줄에 노드 하나({@code N}) 또는 엣지 하나({@code E}), 필드는 탭 구분, attributes 는 키 순. 값 안의 역슬래시·탭·줄바꿈은
 * 이스케이프한다. 노드는 id 순, 엣지는 from·kind·to 순.
 */
public final class GraphDump {

  private static final Comparator<CodeEdge> EDGE_ORDER =
      Comparator.comparing(CodeEdge::from)
          .thenComparing(e -> e.kind().name())
          .thenComparing(CodeEdge::to);

  private GraphDump() {}

  /** 그래프를 정렬된 텍스트로 바꾼다. */
  public static String of(CodeGraph graph) {
    StringBuilder out = new StringBuilder();
    graph.nodes().values().stream()
        .sorted(Comparator.comparing(CodeNode::id))
        .forEach(
            n ->
                line(
                    out,
                    "N",
                    n.id(),
                    n.kind().name(),
                    n.language(),
                    n.name(),
                    n.location(),
                    attrs(n.attributes())));
    graph.edges().stream()
        .sorted(EDGE_ORDER)
        .forEach(
            e ->
                line(
                    out,
                    "E",
                    e.from(),
                    e.kind().name(),
                    e.to(),
                    e.origin().name(),
                    attrs(e.attributes())));
    return out.toString();
  }

  private static String attrs(Map<String, String> attributes) {
    return new TreeMap<>(attributes)
        .entrySet().stream()
            .map(a -> escape(a.getKey()) + "=" + escape(a.getValue()))
            .collect(Collectors.joining("\u001f"));
  }

  private static void line(StringBuilder out, String... fields) {
    for (int i = 0; i < fields.length; i++) {
      if (i > 0) {
        out.append('\t');
      }
      // attributes 필드(마지막)는 이미 이스케이프했다.
      out.append(i == fields.length - 1 ? fields[i] : escape(fields[i]));
    }
    out.append('\n');
  }

  static String escape(String value) {
    return value
        .replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\u001f", "\\u001f");
  }
}
