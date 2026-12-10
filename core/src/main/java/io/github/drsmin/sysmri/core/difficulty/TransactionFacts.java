package io.github.drsmin.sysmri.core.difficulty;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.pattern.Flow;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.FlowPath;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.Hop;
import io.github.drsmin.sysmri.core.query.TraceResult;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 거래 하나에서 센 원재료(점수 계산 전). 모두 정렬 집합이라 같은 그래프면 같은 순서다.
 *
 * @param tx 분류 결과
 * @param nodes 경로가 지나는 노드(진입점 포함)
 * @param files 그 노드들의 파일
 * @param moduleNodes 모듈 → 그 모듈에 있는 노드 수(테이블 제외)
 * @param paths 경로 수
 * @param longest 가장 긴 경로 홉 수
 * @param functions 메서드
 * @param queries SQL
 * @param dynamic 동적 SQL 조건 태그 합
 * @param tables 닿는 테이블
 * @param writes 쓰는 테이블
 * @param txCodes 거래코드
 * @param mci MCI 인터페이스({@code 프로토콜/ID})
 * @param layouts 전문 레이아웃 의존({@code 출발 → 파일})
 */
record TransactionFacts(
    Transaction tx,
    Set<String> nodes,
    Set<String> files,
    Map<String, Integer> moduleNodes,
    int paths,
    int longest,
    Set<String> functions,
    Set<String> queries,
    int dynamic,
    Set<String> tables,
    Set<String> writes,
    Set<String> txCodes,
    Set<String> mci,
    Set<String> layouts) {

  /** 동적 SQL 조건 수를 싣는 QUERY 노드 속성(언어 플러그인이 쓴다). */
  static final String SQL_DYNAMIC = "sql.dynamic";

  /** 필수 단계가 빠지거나 순서가 다른 흐름 수. */
  int missingFlows() {
    return (int)
        tx.flows().stream()
            .filter(f -> f.classified() && f.match() != null && f.match().missingRequired())
            .count();
  }

  /** 역할을 못 정한 노드(흐름 전체, 정렬). */
  Set<String> unroled() {
    Set<String> out = new TreeSet<>();
    for (Flow f : tx.flows()) {
      out.addAll(f.unroled());
    }
    return out;
  }

  /** 모은다. {@code outgoing} 은 노드 → 나가는 엣지(DEPENDS_ON 을 보려고). */
  static TransactionFacts of(
      Transaction tx,
      TraceResult trace,
      GraphQuery query,
      Map<String, List<CodeEdge>> outgoing,
      Modules modules) {
    Acc a = new Acc();
    a.nodes.add(tx.entry());
    for (FlowPath p : trace.paths()) {
      a.longest = Math.max(a.longest, p.length());
      a.nodes.addAll(p.nodes());
      p.hops().forEach(a::hop);
    }
    for (TraceResult.Endpoint e : trace.endpoints()) {
      a.tables.add(e.table());
      if (e.crud().chars().anyMatch(c -> c == 'C' || c == 'U' || c == 'D')) {
        a.writes.add(e.table());
      }
    }
    for (String id : a.nodes) {
      a.node(query.node(id), modules);
      for (CodeEdge e : outgoing.getOrDefault(id, List.of())) {
        if (e.kind() == EdgeKind.DEPENDS_ON) {
          a.layouts.add(e.from() + " → " + e.to());
        }
      }
    }
    return new TransactionFacts(
        tx,
        a.nodes,
        a.files,
        a.moduleNodes,
        trace.paths().size(),
        a.longest,
        a.functions,
        a.queries,
        a.dynamic,
        a.tables,
        a.writes,
        a.txCodes,
        a.mci,
        a.layouts);
  }

  /** 모으는 동안의 가변 상태. */
  private static final class Acc {
    final Set<String> nodes = new TreeSet<>();
    final Set<String> files = new TreeSet<>();
    final Map<String, Integer> moduleNodes = new TreeMap<>();
    final Set<String> functions = new TreeSet<>();
    final Set<String> queries = new TreeSet<>();
    final Set<String> tables = new TreeSet<>();
    final Set<String> writes = new TreeSet<>();
    final Set<String> txCodes = new TreeSet<>();
    final Set<String> mci = new TreeSet<>();
    final Set<String> layouts = new TreeSet<>();
    int longest;
    int dynamic;

    void hop(Hop h) {
      String tx = h.attributes().get("tx.code");
      if (tx != null) {
        txCodes.add(tx);
      }
      String id = h.attributes().get("mci.id");
      if (id != null) {
        mci.add(h.attributes().getOrDefault("mci.protocol", "?") + "/" + id);
      }
    }

    void node(CodeNode n, Modules modules) {
      if (n == null) {
        return;
      }
      String file = Modules.fileOf(n.location());
      if (n.kind() == NodeKind.FUNCTION) {
        functions.add(n.id());
      } else if (n.kind() == NodeKind.QUERY) {
        queries.add(n.id());
        dynamic += parse(n.attributes().get(SQL_DYNAMIC));
      }
      if (file.isEmpty() || n.kind() == NodeKind.TABLE) {
        return; // 테이블은 데이터라 모듈 몫에 넣지 않는다
      }
      files.add(file);
      moduleNodes.merge(modules.moduleOf(file), 1, Integer::sum);
    }

    private static int parse(String v) {
      if (v == null) {
        return 0;
      }
      try {
        return Math.max(0, Integer.parseInt(v.trim()));
      } catch (NumberFormatException e) {
        return 0;
      }
    }
  }
}
