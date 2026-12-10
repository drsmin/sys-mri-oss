package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * CRUD 매트릭스(FR-23·36, UC-5): 행 = 화면(ENTRYPOINT) 또는 거래(거래코드·MCI 인터페이스 ID), 열 = 테이블, 칸 = 그 행에서 순방향으로
 * 닿는 SQL 이 그 테이블에 하는 C·R·U·D. 칸마다 컬럼별 CRUD(컬럼 드릴다운)와 가장 믿을 만한 경로의 신뢰도를 둔다. 화면과 거래는 같은 {@link
 * GraphQuery} 탐색을 쓴다 — 영향도·추적과 답이 갈라지지 않는다.
 *
 * @param tables 열(테이블 id, 이름 순)
 * @param screens 화면 행(id 순)
 * @param transactions 거래 행(코드 순)
 */
public record CrudMatrix(List<String> tables, List<Row> screens, List<Row> transactions) {

  public CrudMatrix {
    tables = List.copyOf(tables);
    screens = List.copyOf(screens);
    transactions = List.copyOf(transactions);
  }

  /**
   * 행 하나.
   *
   * @param id 화면 노드 id 또는 거래코드
   * @param name 이름(거래면 받는 메서드)
   * @param location 위치
   * @param cells 테이블 id → 칸(닿는 테이블만)
   */
  public record Row(String id, String name, String location, Map<String, Cell> cells) {

    public Row {
      cells = Map.copyOf(cells);
    }
  }

  /**
   * 칸 하나.
   *
   * @param crud C·R·U·D 순
   * @param confidence 가장 믿을 만한 근거의 신뢰도. 낮음 = 후보
   * @param columns 컬럼 → CRUD(이름 순). {@code *} = 전체 컬럼, 비면 컬럼을 모른다(정규식 폴백 SQL)
   * @param queries 이 칸을 만든 SQL 노드 id
   */
  public record Cell(
      String crud, Confidence confidence, Map<String, String> columns, List<String> queries) {

    public Cell {
      columns = Map.copyOf(columns);
      queries = List.copyOf(queries);
    }

    public boolean candidate() {
      return confidence == Confidence.LOW;
    }
  }

  /** 그 테이블(id 또는 이름) 열만 남기고, 그 테이블에 닿지 않는 행은 뺀다. null·빈 값이면 그대로. */
  public CrudMatrix onlyTable(String table) {
    if (table == null || table.isBlank()) {
      return this;
    }
    String id =
        table.startsWith("table:") ? table : "table:" + table.toUpperCase(java.util.Locale.ROOT);
    if (!tables.contains(id)) {
      throw new IllegalArgumentException("매트릭스에 없는 테이블: " + table + ". 있는 것: " + tables);
    }
    return new CrudMatrix(List.of(id), keep(screens, id), keep(transactions, id));
  }

  private static List<Row> keep(List<Row> rows, String table) {
    List<Row> out = new ArrayList<>();
    for (Row r : rows) {
      Cell c = r.cells().get(table);
      if (c != null) {
        out.add(new Row(r.id(), r.name(), r.location(), Map.of(table, c)));
      }
    }
    return out;
  }

  /** 그래프 전체의 매트릭스. */
  public static CrudMatrix of(GraphQuery q, QueryOptions o) {
    TreeSet<String> tables = new TreeSet<>();
    List<Row> screens = new ArrayList<>();
    for (CodeNode n : new TreeMap<>(q.graph().nodes()).values()) {
      if (n.kind() == NodeKind.ENTRYPOINT) {
        Row r = row(q, n.id(), n.name(), n.location(), Map.of(n.id(), FlowPath.of(List.of())), o);
        screens.add(r);
        tables.addAll(r.cells().keySet());
      }
    }
    Map<String, Map<String, FlowPath>> txSeeds = new TreeMap<>();
    Map<String, CodeEdge> txFirst = new TreeMap<>();
    for (CodeEdge e : q.graph().edges()) {
      String code = e.kind() == EdgeKind.ROUTES_TO ? Hop.of(e).transactionCode() : null;
      if (code != null) {
        txSeeds.computeIfAbsent(code, k -> new TreeMap<>()).put(e.to(), FlowPath.of(List.of()));
        txFirst.putIfAbsent(code, e);
      }
    }
    List<Row> txs = new ArrayList<>();
    txSeeds.forEach(
        (code, seeds) -> {
          CodeEdge e = txFirst.get(code);
          String name = q.graph().nodes().get(e.to()).name();
          Row r = row(q, code, name, Hop.of(e).location(), seeds, o);
          txs.add(r);
          tables.addAll(r.cells().keySet());
        });
    return new CrudMatrix(new ArrayList<>(tables), screens, txs);
  }

  /** 거래 하나의 행(그 코드로 이어진 ROUTES_TO 의 도착점들에서 순방향). 없는 코드면 빈 칸 행. */
  public static Row transaction(GraphQuery q, String code, QueryOptions o) {
    Map<String, FlowPath> seeds = new TreeMap<>();
    String name = "";
    String location = "";
    for (CodeEdge e : q.graph().edges()) {
      if (e.kind() == EdgeKind.ROUTES_TO && code.equals(Hop.of(e).transactionCode())) {
        seeds.put(e.to(), FlowPath.of(List.of()));
        if (name.isEmpty()) {
          name = q.graph().nodes().get(e.to()).name();
          location = Hop.of(e).location();
        }
      }
    }
    return row(q, code, name, location, seeds, o);
  }

  /**
   * 노드 여럿에서 순방향으로 닿는 테이블 칸(배치 작업처럼 진입점이 아닌 출발점, D-121).
   *
   * @param seeds 출발 노드 id(그래프에 없는 것은 무시)
   */
  public static Row from(
      GraphQuery q, String id, String name, java.util.Collection<String> seeds, QueryOptions o) {
    Map<String, FlowPath> s = new TreeMap<>();
    seeds.stream()
        .filter(x -> q.graph().nodes().containsKey(x))
        .forEach(x -> s.put(x, FlowPath.of(List.of())));
    return row(q, id, name, "", s, o);
  }

  private static Row row(
      GraphQuery q,
      String id,
      String name,
      String location,
      Map<String, FlowPath> seeds,
      QueryOptions o) {
    Map<String, CellBuilder> cells = new TreeMap<>();
    q.reach(seeds, o, false)
        .forEach(
            (nid, p) -> {
              for (CodeEdge e : q.outgoing(nid)) {
                String crud = Crud.of(e);
                Confidence c = p.confidence().min(Confidence.of(e));
                if (!crud.isEmpty() && c.atLeast(o.minConfidence())) {
                  cells.computeIfAbsent(e.to(), k -> new CellBuilder()).add(e, crud, c);
                }
              }
            });
    Map<String, Cell> out = new TreeMap<>();
    cells.forEach((t, b) -> out.put(t, b.build()));
    return new Row(id, name, location, out);
  }

  /** 한 칸을 모은다. */
  private static final class CellBuilder {
    private String crud = "";
    private Confidence confidence = Confidence.LOW;
    private final Map<String, String> columns = new TreeMap<>();
    private final TreeSet<String> queries = new TreeSet<>();

    void add(CodeEdge e, String op, Confidence c) {
      crud = Crud.merge(crud, op);
      confidence = queries.isEmpty() ? c : confidence.max(c);
      queries.add(e.from());
      String cols = e.attributes().get("sql.columns");
      if (cols != null) {
        for (String col : cols.split(",")) {
          if (!col.isBlank()) {
            columns.merge(col.trim().toUpperCase(java.util.Locale.ROOT), op, Crud::merge);
          }
        }
      }
    }

    Cell build() {
      return new Cell(crud, confidence, columns, new ArrayList<>(queries));
    }
  }
}
