package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 진입점에서 닿지만 테이블로 이어지지 않는 SQL(AC-6 후속). 순방향 추적은 테이블로 가는 가지만 걷기 때문에 시퀀스 채번({@code SEQ.NEXTVAL FROM
 * DUAL})·동적 SQL·프로시저 호출은 경로에 없다. 같은 깊이·신뢰도로 너비 우선 탐색해 READS·WRITES 가 하나도 없는 QUERY 노드를 모은다.
 */
final class LooseSqls {

  /** 응답 크기 상한. 화면 하나가 테이블 없는 SQL 을 이보다 많이 부르는 일은 드물다. */
  static final int CAP = 50;

  private static final Pattern SEQUENCE =
      Pattern.compile(
          "(?i)(?:\\b([A-Za-z_][\\w$#.]*)\\s*\\.\\s*(?:NEXTVAL|CURRVAL)\\b"
              + "|\\bNEXT\\s+VALUE\\s+FOR\\s+([A-Za-z_][\\w$#.]*))");

  private LooseSqls() {}

  static List<TraceResult.LooseSql> from(GraphQuery q, String entry, QueryOptions o) {
    Map<String, FlowPath> found = q.reach(Map.of(entry, FlowPath.of(List.of())), o, false);
    List<TraceResult.LooseSql> out = new ArrayList<>();
    found.forEach(
        (id, p) -> {
          if (p.length() == 0 || q.kindOf(id) != NodeKind.QUERY || touchesTable(q, id)) {
            return;
          }
          CodeNode n = q.node(id);
          Hop last = p.hops().get(p.length() - 1);
          out.add(
              new TraceResult.LooseSql(
                  id,
                  n.attributes().get("sql.type"),
                  n.location(),
                  reason(n),
                  last.from(),
                  p.confidence()));
        });
    out.sort(
        Comparator.comparing(TraceResult.LooseSql::confidence)
            .reversed()
            .thenComparing(TraceResult.LooseSql::sql));
    return out.size() > CAP ? out.subList(0, CAP) : out;
  }

  private static boolean touchesTable(GraphQuery q, String id) {
    for (CodeEdge e : q.outgoing(id)) {
      if (e.kind() == EdgeKind.READS || e.kind() == EdgeKind.WRITES) {
        return true;
      }
    }
    return false;
  }

  /** 테이블이 없는 까닭. 시퀀스가 가장 흔하고(채번) 이름이 있으면 답이 된다. */
  static String reason(CodeNode n) {
    String text = n.attributes().getOrDefault("text.sql", "");
    TreeSet<String> seqs = new TreeSet<>();
    Matcher m = SEQUENCE.matcher(text);
    while (m.find()) {
      String name = m.group(1) != null ? m.group(1) : m.group(2);
      seqs.add(name.toUpperCase(java.util.Locale.ROOT));
    }
    if (!seqs.isEmpty()) {
      return "시퀀스 " + String.join(", ", seqs);
    }
    if ("CALL".equals(n.attributes().get("sql.type"))) {
      return "프로시저 호출";
    }
    if (n.attributes().containsKey("sql.dynamic")) {
      return "동적 SQL(테이블을 정하지 못함)";
    }
    return "테이블 없음";
  }
}
