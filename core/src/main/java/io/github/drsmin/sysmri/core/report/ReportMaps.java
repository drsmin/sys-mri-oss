package io.github.drsmin.sysmri.core.report;

import io.github.drsmin.sysmri.core.query.ResultMaps;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 리포트 → JSON 모양(FR-45). CLI {@code --format json}·MCP {@code change_impact}·웹 API 가 같은 모양을 쓴다.
 * {@link ResultMaps#change} 의 키(changes·unresolved·code·screens·transactions·tables)는 그대로 두고 항목에 칸을
 * 더한다 — 예전 소비자가 깨지지 않는다.
 */
public final class ReportMaps {

  private ReportMaps() {}

  /** {@code limit} = 구역별 상한(넘으면 {@code truncated} 에 그 구역 이름). */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> report(ImpactReport r, int limit) {
    Map<String, Object> base = ResultMaps.change(r.impact());
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("meta", new LinkedHashMap<>(r.meta()));
    m.put("summary", summary(r));
    m.put("requests", requests(r));
    m.put("warnings", r.warnings());
    m.put("changes", base.get("changes"));
    m.put("unresolved", unresolved(r));
    List<String> truncated = new ArrayList<>();
    m.put("code", cut((List<Object>) base.get("code"), limit, "code", truncated));
    List<Object> screens = (List<Object>) base.get("screens");
    for (int i = 0; i < screens.size(); i++) {
      Map<String, Object> o = (Map<String, Object>) screens.get(i);
      ImpactReport.Screen s = r.screens().get(i);
      o.put("url", s.url());
      o.put("pattern", s.pattern());
      o.put("patternName", s.patternName());
      o.put("match", s.match());
      o.put("rate", s.rate());
      o.put("irregular", s.irregular());
      o.put("txCodes", s.transactions());
    }
    m.put("screens", cut(screens, limit, "screens", truncated));
    List<Object> txs = (List<Object>) base.get("transactions");
    for (int i = 0; i < txs.size(); i++) {
      Map<String, Object> o = (Map<String, Object>) txs.get(i);
      ImpactReport.Transaction t = r.transactions().get(i);
      o.put("mci", t.mci());
      o.put("usedBy", t.screens());
      o.put("touches", t.tables());
    }
    m.put("transactions", cut(txs, limit, "transactions", truncated));
    m.put("tables", cut((List<Object>) base.get("tables"), limit, "tables", truncated));
    m.put("mci", mci(r));
    m.put("tests", cut(tests(r), limit, "tests", truncated));
    m.put("truncated", truncated);
    return m;
  }

  /** 근거 경로 모양(MCP {@code change_impact} 의 {@code evidence}): 홉 객체 그대로 · 줄인 문자열 · 뺌. */
  public static final List<String> EVIDENCE_MODES = List.of("compact", "full", "none");

  private static final List<String> SECTIONS = List.of("code", "screens", "transactions", "tables");

  /**
   * 리포트 JSON 의 항목 근거({@code evidence})를 줄인다(AC-6 후속 — 한 컬럼 변경이 1만 자를 넘었다). {@code compact} 는 첫 줄이
   * 출발 노드, 다음 줄부터 홉마다 {@code "종류 → 도착 @ 위치"}(거래코드가 있으면 {@code " tx=…"}, 신뢰도가 높음이 아니면 {@code "
   * (중간)"} 처럼) — 앞 홉의 도착이 다음 홉의 출발이라 {@code from} 을 되풀이하지 않는다. {@code none} 은 근거를 빼고, {@code full}
   * 은 그대로 둔다(웹·CLI 와 같은 모양).
   */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> evidence(Map<String, Object> report, String mode) {
    if (!EVIDENCE_MODES.contains(mode)) {
      throw new IllegalArgumentException("evidence 는 " + EVIDENCE_MODES + " 중 하나다: " + mode);
    }
    if (mode.equals("full")) {
      return report;
    }
    for (String section : SECTIONS) {
      Object xs = report.get(section);
      if (!(xs instanceof List<?> list)) {
        continue;
      }
      for (Object x : list) {
        Map<String, Object> item = (Map<String, Object>) x;
        if (mode.equals("none")) {
          item.remove("evidence");
        } else if (item.get("evidence") instanceof List<?> hops) {
          item.put("evidence", compact((List<Map<String, Object>>) hops));
        }
      }
    }
    return report;
  }

  static List<String> compact(List<Map<String, Object>> hops) {
    List<String> out = new ArrayList<>();
    for (Map<String, Object> h : hops) {
      if (out.isEmpty()) {
        out.add(String.valueOf(h.get("from")));
      }
      StringBuilder b = new StringBuilder();
      b.append(h.get("kind")).append(" → ").append(h.get("to"));
      if (h.get("location") != null) {
        b.append(" @ ").append(h.get("location"));
      }
      if (h.get("tx") != null) {
        b.append(" tx=").append(h.get("tx"));
      }
      Object c = h.get("confidence");
      if (c != null && !"high".equals(c)) {
        b.append(" (").append(c).append(')');
      }
      out.add(b.toString());
    }
    return out;
  }

  private static Map<String, Object> summary(ImpactReport r) {
    Map<String, Object> s = new LinkedHashMap<>();
    s.put("requests", r.requests().size());
    s.put("unresolved", r.unresolved().size() + r.impact().unresolved().size());
    s.put("screens", r.screens().size());
    s.put("transactions", r.transactions().size());
    s.put("tables", r.impact().tables().size());
    s.put("code", r.impact().code().size());
    s.put("mci", r.transactions().stream().filter(t -> !t.mci().isEmpty()).count());
    s.put("tests", r.tests().size());
    s.put("highRisk", r.tests().stream().filter(t -> t.level().equals("높음")).count());
    s.put("irregular", r.screens().stream().filter(ImpactReport.Screen::irregular).count());
    return s;
  }

  private static List<Object> requests(ImpactReport r) {
    List<Object> out = new ArrayList<>();
    for (ChangeRequest c : r.requests()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("spec", c.spec());
      o.put("kind", c.kind().label());
      o.put("resolved", c.resolved());
      o.put("nodes", c.changes().stream().map(x -> x.label()).toList());
      o.put("note", c.note());
      out.add(o);
    }
    return out;
  }

  private static List<String> unresolved(ImpactReport r) {
    List<String> out = new ArrayList<>();
    r.unresolved().forEach(c -> out.add(c.spec()));
    out.addAll(r.impact().unresolved());
    return out;
  }

  private static List<Object> mci(ImpactReport r) {
    List<Object> out = new ArrayList<>();
    for (ImpactReport.Transaction t : r.transactions()) {
      if (!t.mci().isEmpty()) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("id", t.item().id());
        o.put("interface", t.mci());
        o.put("name", t.item().name());
        o.put("location", t.item().location());
        o.put("crud", t.item().crud());
        out.add(o);
      }
    }
    return out;
  }

  private static List<Object> tests(ImpactReport r) {
    List<Object> out = new ArrayList<>();
    int rank = 1;
    for (ImpactReport.TestTarget t : r.tests()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("rank", rank++);
      o.put("id", t.id());
      o.put("name", t.name());
      o.put("crud", t.crud());
      o.put("risk", t.risk());
      o.put("level", t.level());
      o.put("factors", t.factors());
      o.put("scenarios", t.scenarios());
      o.put("existingTests", t.existingTests());
      o.put("candidate", t.candidate());
      out.add(o);
    }
    return out;
  }

  private static List<Object> cut(List<Object> xs, int limit, String name, List<String> truncated) {
    if (xs.size() <= limit) {
      return xs;
    }
    truncated.add(name);
    return new ArrayList<>(xs.subList(0, limit));
  }
}
