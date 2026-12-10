package io.github.drsmin.sysmri.core.pattern;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 패턴 테스트용 작은 그래프: 정형 화면 a, 서비스를 건너뛴 b, JSP 가 SQL 을 직접 읽는 c. */
final class MiniBank {

  static final String RULES =
      """
      format = sysmri-patterns/1
      bundle = mini
      version = 7
      [role SCREEN]
      match.strong = kind = ENTRYPOINT ; attr.entry.type = jsp
      [role CONTROLLER]
      match.name = kind = FUNCTION ; owner.name $= Controller
      [role SERVICE]
      match.strong = kind = FUNCTION ; owner.attr.supertypes has$= Service
      match.name = kind = FUNCTION ; owner.name $= Service
      [role DAO]
      match.name = kind = FUNCTION ; owner.name $= Dao
      [role QUERY]
      match.strong = kind = QUERY
      [role TABLE]
      match.strong = kind = TABLE
      [connector TX]
      match = edge.tx.code ?
      [pattern STD]
      name = 표준
      group = 3계층
      stages = SCREEN > CONTROLLER > {TX} > SERVICE > DAO > QUERY > TABLE
      """;

  private final List<CodeNode> nodes = new ArrayList<>();
  private final List<CodeEdge> edges = new ArrayList<>();

  static GraphQuery query() {
    return new GraphQuery(build());
  }

  static CodeGraph build() {
    MiniBank b = new MiniBank();
    b.entry("jsp:a");
    b.entry("jsp:b");
    b.entry("jsp:c");
    b.method("t:web.AController", "AController", Map.of(), "list");
    b.method("t:web.BController", "BController", Map.of(), "get");
    b.method(
        "t:svc.AccountServiceImpl",
        "AccountServiceImpl",
        Map.of("supertypes", "svc.AccountService"),
        "find");
    b.method("t:dao.AccountDao", "AccountDao", Map.of(), "select");
    b.method("t:util.Helper", "Helper", Map.of(), "help");
    b.nodes.add(new CodeNode("q:1", NodeKind.QUERY, "sql", "q1", "x.xml:1", Map.of()));
    b.nodes.add(new CodeNode("q:2", NodeKind.QUERY, "sql", "q2", "c.jsp:9", Map.of()));
    b.nodes.add(new CodeNode("table:T", NodeKind.TABLE, "sql", "T", "s.sql:1", Map.of()));
    b.edge("jsp:a", "t:web.AController#list", EdgeKind.ROUTES_TO, Map.of());
    b.edge(
        "t:web.AController#list",
        "t:svc.AccountServiceImpl#find",
        EdgeKind.ROUTES_TO,
        Map.of("tx.code", "TX01"));
    b.edge("t:svc.AccountServiceImpl#find", "t:util.Helper#help", EdgeKind.CALLS, Map.of());
    b.edge("t:util.Helper#help", "t:dao.AccountDao#select", EdgeKind.CALLS, Map.of());
    b.edge("t:dao.AccountDao#select", "q:1", EdgeKind.EXECUTES, Map.of());
    b.edge("q:1", "table:T", EdgeKind.READS, Map.of());
    b.edge("jsp:b", "t:web.BController#get", EdgeKind.ROUTES_TO, Map.of());
    b.edge(
        "t:web.BController#get",
        "t:dao.AccountDao#select",
        EdgeKind.ROUTES_TO,
        Map.of("tx.code", "TX02"));
    b.edge("jsp:c", "q:2", EdgeKind.EXECUTES, Map.of());
    b.edge("q:2", "table:T", EdgeKind.READS, Map.of());
    return new CodeGraph(b.nodes, b.edges);
  }

  private void entry(String id) {
    nodes.add(
        new CodeNode(id, NodeKind.ENTRYPOINT, "java", id, id + ":1", Map.of("entry.type", "jsp")));
  }

  private void method(String type, String name, Map<String, String> attrs, String method) {
    nodes.add(new CodeNode(type, NodeKind.TYPE, "java", name, name + ".java:1", attrs));
    String id = type + "#" + method;
    nodes.add(
        new CodeNode(
            id, NodeKind.FUNCTION, "java", name + "." + method, name + ".java:5", Map.of()));
    edges.add(new CodeEdge(type, id, EdgeKind.CONTAINS));
  }

  private void edge(String from, String to, EdgeKind kind, Map<String, String> attrs) {
    edges.add(new CodeEdge(from, to, kind, EdgeOrigin.STATIC, attrs));
  }
}
