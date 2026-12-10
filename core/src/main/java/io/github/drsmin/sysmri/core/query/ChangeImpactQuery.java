package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 변경 영향 계산(FR-101, D-019). 변경을 <b>씨앗</b>으로 바꾼 뒤 역방향으로 화면·거래를, 순방향으로 테이블을 찾는다.
 *
 * <ul>
 *   <li>컬럼·테이블 변경 → 그 컬럼을 쓰는 SQL 이 씨앗, 씨앗의 CRUD 는 그 SQL 이 그 테이블에 하는 일
 *   <li>노드 변경 → 그 노드와, 그 노드에 {@code change.together} DEPENDS_ON 으로 기댄 코드(함께 고칠 코드)가 씨앗. 씨앗의 CRUD 는
 *       씨앗에서 순방향으로 닿는 테이블 작업
 * </ul>
 *
 * 화면·거래의 CRUD 는 그 화면·거래에서 순방향으로 닿는 씨앗의 CRUD 합이다 — "이 변경을 거쳐 무엇을 하나". 글자마다 그 글자를 만든 SQL 을 {@link
 * ChangeImpact.Item#crudBy()} 에 남긴다(D-086).
 */
public final class ChangeImpactQuery {

  private final GraphQuery q;

  public ChangeImpactQuery(GraphQuery query) {
    this.q = query;
  }

  /** 변경 목록의 영향. 없는 노드는 {@link ChangeImpact#unresolved()} 로 돌려준다(예외 아님). */
  public ChangeImpact run(List<Change> changes, QueryOptions o) {
    Run r = new Run(o);
    List<String> unresolved = new ArrayList<>();
    for (Change c : changes) {
      if (q.kindOf(c.nodeId()) == null) {
        unresolved.add(c.label());
      } else if (c.column() != null || q.kindOf(c.nodeId()) == NodeKind.TABLE) {
        r.columnChange(c);
      } else {
        r.nodeChange(c.nodeId());
      }
    }
    r.downstream();
    Map<String, FlowPath> up = q.reach(r.seeds, o, true);
    Map<String, Map<String, Set<String>>> crud = r.upstreamCrud();
    return new ChangeImpact(
        changes,
        unresolved,
        sorted(r.code),
        sorted(screens(up, crud)),
        sorted(transactions(up, crud)),
        sorted(r.tables));
  }

  private Map<String, ChangeImpact.Item> screens(
      Map<String, FlowPath> up, Map<String, Map<String, Set<String>>> crud) {
    Map<String, ChangeImpact.Item> out = new TreeMap<>();
    up.forEach(
        (id, p) -> {
          CodeNode n = q.graph().nodes().get(id);
          if (n.kind() == NodeKind.ENTRYPOINT) {
            out.put(id, item(n, crud.getOrDefault(id, Map.of()), p));
          }
        });
    return out;
  }

  private Map<String, ChangeImpact.Item> transactions(
      Map<String, FlowPath> up, Map<String, Map<String, Set<String>>> crud) {
    Map<String, ChangeImpact.Item> out = new TreeMap<>();
    up.forEach(
        (id, p) -> {
          for (CodeEdge e : q.incoming(id)) {
            Hop hop = Hop.of(e);
            String code = hop.transactionCode();
            if (e.kind() != EdgeKind.ROUTES_TO || code == null || !up.containsKey(e.from())) {
              continue;
            }
            List<Hop> hops = new ArrayList<>(List.of(hop));
            hops.addAll(p.hops());
            FlowPath ev = FlowPath.of(hops);
            CodeNode target = q.graph().nodes().get(id);
            Map<String, Set<String>> by = crud.getOrDefault(id, Map.of());
            ChangeImpact.Item it =
                new ChangeImpact.Item(
                    code,
                    target.name(),
                    hop.location(),
                    letters(by),
                    ev.confidence(),
                    ev,
                    lists(by));
            out.merge(code, it, ChangeImpactQuery::better);
          }
        });
    return out;
  }

  /** 같은 id 두 항목 → CRUD 는 합치고, 근거는 더 믿을 만한(같으면 더 짧은) 쪽. */
  static ChangeImpact.Item better(ChangeImpact.Item a, ChangeImpact.Item b) {
    String crud = Crud.merge(a.crud(), b.crud());
    int cmp = a.confidence().compareTo(b.confidence());
    boolean keepA = cmp > 0 || (cmp == 0 && a.evidence().length() <= b.evidence().length());
    ChangeImpact.Item k = keepA ? a : b;
    Map<String, List<String>> by = new LinkedHashMap<>();
    for (ChangeImpact.Item i : List.of(a, b)) {
      i.crudBy().forEach((ch, ids) -> by.computeIfAbsent(ch, x -> new ArrayList<>()).addAll(ids));
    }
    return new ChangeImpact.Item(
        k.id(), k.name(), k.location(), crud, k.confidence(), k.evidence(), by);
  }

  private static ChangeImpact.Item item(CodeNode n, Map<String, Set<String>> by, FlowPath p) {
    return new ChangeImpact.Item(
        n.id(), n.name(), n.location(), letters(by), p.confidence(), p, lists(by));
  }

  /** 글자 하나하나에 그 글자를 만든 SQL 하나. */
  private static Map<String, Set<String>> by(String crud, String sql) {
    Map<String, Set<String>> m = new TreeMap<>();
    for (char ch : crud.toCharArray()) {
      m.computeIfAbsent(String.valueOf(ch), k -> new TreeSet<>()).add(sql);
    }
    return m;
  }

  private static void mergeBy(Map<String, Set<String>> into, Map<String, Set<String>> from) {
    from.forEach((ch, ids) -> into.computeIfAbsent(ch, k -> new TreeSet<>()).addAll(ids));
  }

  private static String letters(Map<String, Set<String>> by) {
    return Crud.normalize(String.join("", by.keySet()));
  }

  private static Map<String, List<String>> lists(Map<String, Set<String>> by) {
    Map<String, List<String>> m = new LinkedHashMap<>();
    by.forEach((ch, ids) -> m.put(ch, new ArrayList<>(ids)));
    return m;
  }

  private static List<ChangeImpact.Item> sorted(Map<String, ChangeImpact.Item> items) {
    List<ChangeImpact.Item> out = new ArrayList<>(items.values());
    out.sort(
        Comparator.comparing(ChangeImpact.Item::confidence)
            .reversed()
            .thenComparing(ChangeImpact.Item::id));
    return out;
  }

  /** 한 번의 계산 상태. */
  private final class Run {
    private final QueryOptions o;
    private final Map<String, FlowPath> seeds = new LinkedHashMap<>();
    private final Map<String, Map<String, Set<String>>> seedCrud = new HashMap<>();
    private final List<String> nodeSeeds = new ArrayList<>();
    private final Map<String, ChangeImpact.Item> code = new TreeMap<>();
    private final Map<String, ChangeImpact.Item> tables = new TreeMap<>();

    Run(QueryOptions o) {
      this.o = o;
    }

    void columnChange(Change c) {
      q.columnSeeds(c.nodeId(), c.column())
          .forEach(
              (qid, p) -> {
                if (!p.confidence().atLeast(o.minConfidence())) {
                  return;
                }
                Hop hop = p.hops().get(0);
                String crud = Crud.of(hop.kind(), hop.attributes());
                seeds.merge(qid, p, ChangeImpactQuery::stronger);
                mergeBy(seedCrud.computeIfAbsent(qid, k -> new TreeMap<>()), by(crud, qid));
                CodeNode t = q.graph().nodes().get(c.nodeId());
                tables.merge(t.id(), item(t, by(crud, qid), p), ChangeImpactQuery::better);
              });
    }

    void nodeChange(String id) {
      seeds.put(id, FlowPath.of(List.of()));
      nodeSeeds.add(id);
      for (CodeEdge e : q.incomingAll(id)) {
        Hop hop = Hop.of(e);
        if (e.kind() != EdgeKind.DEPENDS_ON
            || !"true".equals(e.attributes().get("change.together"))
            || !hop.confidence().atLeast(o.minConfidence())) {
          continue;
        }
        FlowPath p = FlowPath.of(List.of(hop));
        CodeNode n = q.graph().nodes().get(e.from());
        code.merge(n.id(), item(n, Map.of(), p), ChangeImpactQuery::better);
        seeds.merge(n.id(), p, ChangeImpactQuery::stronger);
        nodeSeeds.add(n.id());
      }
    }

    /** 노드 씨앗의 CRUD 와 테이블: 순방향으로 닿는 READS·WRITES. */
    void downstream() {
      for (String s : nodeSeeds) {
        Map<String, FlowPath> fwd = q.reach(Map.of(s, FlowPath.of(List.of())), o, false);
        fwd.forEach(
            (id, p) -> {
              for (CodeEdge e : q.outgoing(id)) {
                String crud = Crud.of(e);
                if (crud.isEmpty() || !Confidence.of(e).atLeast(o.minConfidence())) {
                  continue;
                }
                List<Hop> hops = new ArrayList<>(p.hops());
                hops.add(Hop.of(e));
                FlowPath ev = FlowPath.of(hops);
                mergeBy(seedCrud.computeIfAbsent(s, k -> new TreeMap<>()), by(crud, id));
                CodeNode t = q.graph().nodes().get(e.to());
                tables.merge(t.id(), item(t, by(crud, id), ev), ChangeImpactQuery::better);
              }
            });
      }
    }

    /** 노드마다: 순방향으로 닿는 씨앗들의 CRUD 합(글자 → 그 글자를 만든 SQL). */
    Map<String, Map<String, Set<String>>> upstreamCrud() {
      Map<String, Map<String, Set<String>>> out = new HashMap<>();
      seeds.forEach(
          (s, p) -> {
            Map<String, Set<String>> crud = seedCrud.getOrDefault(s, Map.of());
            q.reach(Map.of(s, p), o, true)
                .keySet()
                .forEach(id -> mergeBy(out.computeIfAbsent(id, k -> new TreeMap<>()), crud));
          });
      return out;
    }
  }

  private static FlowPath stronger(FlowPath a, FlowPath b) {
    int cmp = a.confidence().compareTo(b.confidence());
    return cmp > 0 || (cmp == 0 && a.length() <= b.length()) ? a : b;
  }
}
