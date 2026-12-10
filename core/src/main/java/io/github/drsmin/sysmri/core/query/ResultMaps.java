package io.github.drsmin.sysmri.core.query;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 질의 결과 → JSON 으로 쓸 Map·List 모양(FR-45). CLI {@code --json}·MCP 도구·웹 API 가 모두 이 모양을 쓴다 — 같은 질의의 결과가
 * 소비자마다 달라 보이지 않게 한다. 신뢰도 낮음은 지우지 않고 {@code candidate:true} 로 표시한다(D-019).
 */
public final class ResultMaps {

  private ResultMaps() {}

  /** 영향도 결과. */
  public static Map<String, Object> impact(ImpactResult r) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("target", r.target());
    m.put("total", r.total());
    m.put("truncated", r.truncated());
    List<Object> hits = new ArrayList<>();
    for (ImpactResult.Impacted h : r.hits()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("id", h.id());
      o.put("kind", h.kind().name());
      o.put("name", h.name());
      o.put("location", h.location());
      o.put("confidence", h.confidence().label());
      o.put("candidate", h.candidate());
      o.put("path", hops(h.path()));
      hits.add(o);
    }
    m.put("hits", hits);
    return m;
  }

  /** 추적·경로 결과. */
  public static Map<String, Object> trace(TraceResult r) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("entry", r.entry());
    m.put("truncated", r.truncated());
    List<Object> ends = new ArrayList<>();
    for (TraceResult.Endpoint e : r.endpoints()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("table", e.table());
      o.put("crud", e.crud());
      o.put("confidence", e.confidence().label());
      ends.add(o);
    }
    m.put("endpoints", ends);
    List<Object> paths = new ArrayList<>();
    for (FlowPath p : r.paths()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("confidence", p.confidence().label());
      o.put("hops", hops(p));
      paths.add(o);
    }
    m.put("paths", paths);
    if (!r.sqlWithoutTables().isEmpty()) {
      List<Object> loose = new ArrayList<>();
      for (TraceResult.LooseSql q : r.sqlWithoutTables()) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("sql", q.sql());
        if (q.type() != null) {
          o.put("type", q.type());
        }
        o.put("reason", q.reason());
        o.put("via", q.via());
        o.put("confidence", q.confidence().label());
        o.put("location", q.location());
        loose.add(o);
      }
      m.put("sqlWithoutTables", loose);
    }
    return m;
  }

  /** 변경 영향 결과. */
  public static Map<String, Object> change(ChangeImpact r) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("changes", r.changes().stream().map(Change::label).toList());
    m.put("unresolved", r.unresolved());
    m.put("code", items(r.code()));
    m.put("screens", items(r.screens()));
    m.put("transactions", items(r.transactions()));
    m.put("tables", items(r.tables()));
    return m;
  }

  /**
   * CRUD 매트릭스. {@code rows} 가 화면·거래 순서 그대로, 칸은 닿는 테이블만. {@code columns=false} 면 컬럼 드릴다운을 뺀다(응답 크기).
   */
  public static Map<String, Object> crud(CrudMatrix m, boolean columns) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("tables", m.tables());
    out.put("screens", rows(m.screens(), columns));
    out.put("transactions", rows(m.transactions(), columns));
    return out;
  }

  private static List<Object> rows(List<CrudMatrix.Row> rows, boolean columns) {
    List<Object> out = new ArrayList<>();
    for (CrudMatrix.Row r : rows) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("id", r.id());
      o.put("name", r.name());
      o.put("location", r.location());
      Map<String, Object> cells = new LinkedHashMap<>();
      new java.util.TreeMap<>(r.cells())
          .forEach(
              (t, c) -> {
                Map<String, Object> cell = new LinkedHashMap<>();
                cell.put("crud", c.crud());
                cell.put("confidence", c.confidence().label());
                cell.put("candidate", c.candidate());
                if (columns) {
                  cell.put("columns", new LinkedHashMap<>(new java.util.TreeMap<>(c.columns())));
                  cell.put("queries", c.queries());
                }
                cells.put(t, cell);
              });
      o.put("cells", cells);
      out.add(o);
    }
    return out;
  }

  private static List<Object> items(List<ChangeImpact.Item> items) {
    List<Object> out = new ArrayList<>();
    for (ChangeImpact.Item i : items) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("id", i.id());
      o.put("name", i.name());
      o.put("location", i.location());
      o.put("crud", i.crud());
      if (!i.crudBy().isEmpty()) {
        o.put("crudBy", i.crudBy());
      }
      o.put("confidence", i.confidence().label());
      o.put("candidate", i.candidate());
      o.put("evidence", hops(i.evidence()));
      out.add(o);
    }
    return out;
  }

  /** 경로의 홉 목록. 홉마다 근거 위치·신뢰도·거래코드. */
  public static List<Object> hops(FlowPath p) {
    List<Object> hops = new ArrayList<>();
    for (Hop h : p.hops()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("from", h.from());
      o.put("kind", h.kind().name());
      o.put("to", h.to());
      o.put("location", h.location());
      o.put("confidence", h.confidence().label());
      if (h.transactionCode() != null) {
        o.put("tx", h.transactionCode());
      }
      hops.add(o);
    }
    return hops;
  }
}
