package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.choice;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.next;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.strings;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotMaps;
import io.github.drsmin.sysmri.mcp.Tool;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 노드 찾기·검색·노드 상세·이웃 도구. 대부분의 첫 호출이 여기서 시작한다(UC-4). */
final class NodeTools {

  private static final int ATTR_MAX = 300;

  private final SnapshotContext ctx;

  NodeTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(findNodes(), search(), getNode(), neighbors());
  }

  private Tool findNodes() {
    return new Tool(
        "find_nodes",
        "이름(클래스·메서드·화면·테이블 이름 조각)으로 노드 id 를 찾는다. 대부분의 첫 호출 — 다른 도구는 id 를 받는다. "
            + "이름이 정확히 같은 것 → 앞부분이 같은 것 → 포함하는 것 순. query 를 비우고 kind 만 주면 그 종류 전부"
            + "(예 kind=[ENTRYPOINT] 로 화면 목록, [TABLE] 로 테이블 목록). 이름을 모르고 SQL·URL 속 낱말만 알면 search 를 쓴다.",
        object(
            List.of(),
            "query",
            str(
                "이름 조각. 공백으로 나눈 낱말이 모두 들어 있어야 한다(대소문자 무시). 예 transfer, TB_ACCOUNT, balance.jsp. 비우면 kind·language 만으로 거른다"),
            "kind",
            strings(Schemas.KINDS_DESC),
            "language",
            str("언어 플러그인 id(예 java, sql, jsp)"),
            "limit",
            integer("결과 상한", 20, 100)),
        this::runFind);
  }

  private Map<String, Object> runFind(ToolArgs a) {
    String q = a.string("query", "").trim();
    Set<NodeKind> kinds = Schemas.kinds(a, "kind", Set.of());
    int limit = a.integer("limit", 20, 100);
    Map<String, Object> m = SnapshotMaps.find(ctx, q, kinds, a.string("language", null), limit);
    List<?> nodes = (List<?>) m.get("nodes");
    if (nodes.isEmpty()) {
      m.put("next", next("search", "이름에 없으면 SQL·문자열·주석 본문에서 찾는다", "text", q));
    } else {
      Object first = ((Map<?, ?>) nodes.get(0)).get("id");
      m.put("next", next("get_node", "노드 하나를 자세히", "id", first));
    }
    return m;
  }

  private Tool search() {
    return new Tool(
        "search",
        "노드 이름·id, SQL 본문(text.sql), 화면(JSP·XML)이 부르는 URL·거래코드 문자열(text.literals)에서 낱말로 찾는다(전문검색) — "
            + "컬럼명, URL 조각(예 tx.do), 거래코드처럼 노드 이름이 아닌 단서만 있을 때. Java 메서드 안의 문자열·주석은 아직 넣지 않았다. "
            + "한 노드는 한 번만, 어느 필드에서 맞았는지(field)와 맞은 조각(snippet), 위치를 준다. next 는 맞은 노드 종류에 맞는 다음 도구다.",
        object(
            List.of("text"),
            "text",
            str(
                "검색 낱말. 공백으로 나눈 낱말이 모두 한 필드 안에 있어야 맞는다. 예 LAST_TRN_DTM, /account/transfer.do, ACC0102"),
            "kind",
            strings(Schemas.KINDS_DESC),
            "limit",
            integer("결과 상한", 20, 100)),
        this::runSearch);
  }

  private Map<String, Object> runSearch(ToolArgs a) {
    String text = a.string("text");
    Set<NodeKind> kinds = Schemas.kinds(a, "kind", Set.of());
    Map<String, Object> m = SnapshotMaps.search(ctx, text, kinds, a.integer("limit", 20, 100));
    List<?> hits = (List<?>) m.get("hits");
    if (!hits.isEmpty()) {
      String id = (String) ((Map<?, ?>) hits.get(0)).get("id");
      m.put("next", nextFor(ctx.graph().nodes().get(id)));
    }
    return m;
  }

  /** 맞은 노드 종류에 맞는 다음 도구 — 화면은 흐름, 테이블은 영향, 파일(전문 레이아웃 등)은 변경 영향, 그 밖은 상세. */
  static Map<String, Object> nextFor(CodeNode n) {
    return switch (n.kind()) {
      case ENTRYPOINT -> next("trace_flow", "화면에서 테이블까지 흐름", "entry", n.id());
      case TABLE -> next("impact_of", "이 테이블을 쓰는 화면·거래", "id", n.id());
      case CONTAINER ->
          n.id().startsWith("file:")
              ? next("change_impact", "이 파일을 바꾸면 영향", "changes", List.of(n.id()))
              : next("get_node", "맞은 노드를 자세히", "id", n.id());
      case QUERY -> next("impact_of", "이 SQL 을 쓰는 화면·거래", "id", n.id());
      default -> next("get_node", "맞은 노드를 자세히", "id", n.id());
    };
  }

  private Tool getNode() {
    return new Tool(
        "get_node",
        "노드 하나의 전체 정보(종류·위치·속성)와 들어오고 나가는 엣지 종류별 개수. 무엇을 부르고 누가 부르는지는 neighbors 로 본다.",
        object(List.of("id"), "id", str("노드 id")),
        a -> {
          CodeNode n = node(a.string("id"));
          Map<String, Object> m = SnapshotMaps.node(ctx, n);
          m.put("next", next("neighbors", "연결된 노드 보기", "id", n.id(), "direction", "both"));
          return m;
        });
  }

  private Tool neighbors() {
    return new Tool(
        "neighbors",
        "노드의 이웃 — out = 이 노드가 부르는·읽는 것, in = 이 노드를 부르는 것(호출자). 엣지마다 근거 위치·신뢰도. "
            + "\"누가 이 메서드를 부르나\", \"이 클래스가 무엇에 의존하나\" 에 쓴다. 화면에서 테이블까지 끝까지 가려면 trace_flow 가 낫다.",
        object(
            List.of("id"),
            "id",
            str("노드 id"),
            "direction",
            choice("방향", "both", "in", "out", "both"),
            "edge_kinds",
            strings(
                "엣지 종류로 거른다: CALLS, ROUTES_TO, EXECUTES, READS, WRITES, DEPENDS_ON, CONTAINS. 비면 전부"),
            "depth",
            integer("몇 홉까지", 1, 3),
            "limit",
            integer("엣지 상한", 50, 200)),
        this::runNeighbors);
  }

  private Map<String, Object> runNeighbors(ToolArgs a) {
    return SnapshotMaps.neighbors(
        ctx,
        node(a.string("id")),
        a.string("direction", "both"),
        SnapshotMaps.edgeKinds(a.strings("edge_kinds")),
        a.integer("depth", 1, 3),
        a.integer("limit", 50, 200));
  }

  private CodeNode node(String id) {
    try {
      return ctx.query().node(id);
    } catch (IllegalArgumentException e) {
      throw Schemas.notFound(e);
    }
  }
}
