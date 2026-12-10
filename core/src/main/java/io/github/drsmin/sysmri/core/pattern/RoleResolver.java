package io.github.drsmin.sysmri.core.pattern;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * 노드 → 역할, 엣지 → 커넥터(D-021). 규칙은 노드 attributes 만 본다 — 언어별 키(예 {@code java.supertypes})는 그 언어 기본 묶음이
 * 쓰고, core 는 키 뜻을 모른다. 함수 노드는 담는 타입({@code TYPE -CONTAINS-> FUNCTION})을 {@code owner.*} 로 본다. 근거 세기
 * 순(Q-12), 같은 세기면 규칙 순서.
 */
final class RoleResolver {

  /** 판정 결과. */
  record Hit(String role, String basis) {}

  private static final Hit NONE = new Hit(null, "");

  private final CodeGraph graph;
  private final PatternRules rules;
  private final Map<String, CodeNode> owner = new HashMap<>();
  private final Map<String, Hit> cache = new HashMap<>();

  RoleResolver(CodeGraph graph, PatternRules rules) {
    this.graph = graph;
    this.rules = rules;
    for (CodeEdge e : graph.edges()) {
      if (e.kind() == EdgeKind.CONTAINS) {
        CodeNode from = graph.nodes().get(e.from());
        if (from.kind() == NodeKind.TYPE) {
          owner.putIfAbsent(e.to(), from);
        }
      }
    }
  }

  /** 노드의 역할. 맞는 규칙이 없으면 role 이 null. */
  Hit role(String nodeId) {
    return cache.computeIfAbsent(nodeId, this::resolve);
  }

  private Hit resolve(String nodeId) {
    CodeNode n = graph.nodes().get(nodeId);
    if (n == null) {
      return NONE;
    }
    Function<String, String> lookup = field -> nodeField(n, field);
    for (Tier tier : Tier.values()) {
      for (RoleRule r : rules.roles()) {
        if (r.tier() == tier && r.test(lookup)) {
          return new Hit(r.role(), r.basis());
        }
      }
    }
    return NONE;
  }

  /** 엣지의 커넥터 단계 이름({@code {TX}}). 없으면 null. */
  String connector(Map<String, String> edgeAttributes, EdgeKind kind) {
    Function<String, String> lookup =
        field -> {
          if (field.equals("edge.kind")) {
            return kind.name();
          }
          return field.startsWith("edge.") ? edgeAttributes.get(field.substring(5)) : null;
        };
    for (RoleRule r : rules.connectors()) {
      if (r.test(lookup)) {
        return "{" + r.role() + "}";
      }
    }
    return null;
  }

  private String nodeField(CodeNode n, String field) {
    if (field.startsWith("owner.")) {
      CodeNode o = owner.get(n.id());
      return o == null ? null : basic(o, field.substring(6));
    }
    return basic(n, field);
  }

  private static String basic(CodeNode n, String field) {
    return switch (field) {
      case "kind" -> n.kind().name();
      case "id" -> n.id();
      case "name" -> n.name();
      case "language" -> n.language();
      default -> field.startsWith("attr.") ? n.attributes().get(field.substring(5)) : null;
    };
  }
}
