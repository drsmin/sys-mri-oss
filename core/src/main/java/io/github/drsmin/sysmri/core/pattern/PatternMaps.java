package io.github.drsmin.sysmri.core.pattern;

import io.github.drsmin.sysmri.core.query.ResultMaps;
import io.github.drsmin.sysmri.core.query.TraceResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 분류 결과 → JSON 으로 쓸 Map·List 모양(FR-45, {@link ResultMaps} 와 같은 원칙). CLI {@code --json}·MCP 도구·웹 API
 * 가 같은 모양을 쓴다.
 */
public final class PatternMaps {

  private PatternMaps() {}

  /** 패턴 목록과 통계(FR-86) — {@code list_patterns}. */
  public static Map<String, Object> patterns(Classification c, int sampleEntries) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rules", c.rules().version());
    m.put("transactions", c.transactions().size());
    m.put("reviewQueue", c.reviewQueue(c.rules().threshold()).size());
    m.put("irregularPercent", c.irregularPercent());
    m.put("threshold", c.rules().threshold());
    List<Object> pats = new ArrayList<>();
    for (Classification.PatternStat s : c.stats()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("id", s.pattern().id());
      o.put("name", s.pattern().name());
      o.put("group", s.pattern().group());
      o.put("stages", Stage.format(s.pattern().stages()));
      o.put("transactions", s.transactions());
      o.put("full", s.full());
      o.put("averageRate", s.averageRate());
      o.put("entries", s.entries().stream().limit(sampleEntries).toList());
      pats.add(o);
    }
    m.put("patterns", pats);
    m.put("unclassified", c.unclassified().stream().map(Transaction::entry).toList());
    if (!c.rules().problems().isEmpty()) {
      m.put("rulesProblems", c.rules().problems());
    }
    return m;
  }

  /** 거래 요약 한 줄 — 대기열·목록용. 정형이 아니면 첫 흐름의 단계별 근거 위치({@code steps})도 붙여 한 번에 답하게 한다. */
  public static Map<String, Object> summary(Transaction t, int threshold) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("entry", t.entry());
    m.put("name", t.name());
    m.put("location", t.location());
    m.put("pattern", t.patternId());
    m.put("match", t.level().name());
    m.put("rate", t.rate());
    m.put("review", t.needsReview(threshold));
    m.put("reasons", t.reasons(threshold).stream().map(Enum::name).toList());
    List<String> dev = new ArrayList<>();
    List<String> sig = new ArrayList<>();
    for (Flow f : t.flows()) {
      sig.add(f.signature());
      if (f.match() != null) {
        f.match().deviations().forEach(d -> dev.add(d.label()));
      }
    }
    m.put("deviations", dev.stream().distinct().toList());
    m.put("observed", sig);
    m.put("tables", t.endpoints().stream().map(e -> e.table() + " " + e.crud()).toList());
    if (!t.flows().isEmpty() && t.level() != Transaction.Level.FULL) {
      m.put(
          "steps",
          t.flows().get(0).steps().stream().map(s -> s.stage() + " " + s.location()).toList());
    }
    if (t.exemption() != null) {
      m.put("exception", provenance(t.exemption().provenance()));
    }
    return m;
  }

  /** 거래 전체 — {@code get_transaction}. 흐름마다 단계·근거·어긋남·대표 경로. */
  public static Map<String, Object> transaction(Transaction t, int threshold) {
    Map<String, Object> m = summary(t, threshold);
    m.put("truncated", t.truncated());
    List<Object> ends = new ArrayList<>();
    for (TraceResult.Endpoint e : t.endpoints()) {
      ends.add(ordered("table", e.table(), "crud", e.crud(), "confidence", e.confidence().label()));
    }
    m.put("endpoints", ends);
    List<Object> flows = new ArrayList<>();
    for (Flow f : t.flows()) {
      flows.add(flow(f));
    }
    m.put("flows", flows);
    return m;
  }

  private static Map<String, Object> flow(Flow f) {
    Map<String, Object> o = new LinkedHashMap<>();
    o.put("observed", f.signature());
    o.put("paths", f.paths());
    o.put("codes", f.codes());
    o.put("classified", f.classified());
    if (f.match() != null) {
      Match mt = f.match();
      o.put("pattern", mt.pattern().id());
      o.put("patternName", mt.pattern().name());
      o.put("expected", Stage.format(mt.pattern().stages()));
      o.put("rate", mt.rate());
      if (mt.variant() != null) {
        Map<String, Object> v = provenance(mt.variant().provenance());
        v.put("entry", mt.variant().entry());
        o.put("approvedVariant", v);
      }
      List<Object> dev = new ArrayList<>();
      for (Deviation d : mt.deviations()) {
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("type", d.type().name());
        x.put("stage", d.stage());
        if (!d.ref().isEmpty()) {
          x.put("node", d.ref());
          x.put("location", d.location());
        }
        dev.add(x);
      }
      o.put("deviations", dev);
      if (!mt.skipped().isEmpty()) {
        o.put("skippedOptional", mt.skipped());
      }
    }
    List<Object> steps = new ArrayList<>();
    for (Step s : f.steps()) {
      steps.add(
          ordered(
              "stage", s.stage(), "node", s.ref(), "location", s.location(), "basis", s.basis()));
    }
    o.put("steps", steps);
    if (!f.unroled().isEmpty()) {
      o.put("unroled", f.unroled());
    }
    o.put("examplePath", ResultMaps.hops(f.example()));
    return o;
  }

  /** 키 순서를 지키는 작은 Map(Map.of 는 순서가 실행마다 다르다 — 결정론 출력). */
  private static Map<String, Object> ordered(Object... kv) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      m.put((String) kv[i], kv[i + 1]);
    }
    return m;
  }

  private static Map<String, Object> provenance(Provenance p) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("by", p.by());
    m.put("at", p.at());
    m.put("why", p.why());
    return m;
  }

  /**
   * 검토 대기열(FR-83): 일치율 낮은 순 {@code limit} 건과 전체 수. MCP {@code list_review_queue}·웹 검토 화면이 같은 모양을
   * 쓴다.
   */
  public static Map<String, Object> queue(Classification c, int threshold, int limit) {
    List<Transaction> queue = c.reviewQueue(threshold);
    List<Object> items = new ArrayList<>();
    queue.stream().limit(limit).forEach(t -> items.add(summary(t, threshold)));
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rules", c.rules().version());
    m.put("threshold", threshold);
    m.put("total", queue.size());
    m.put("ofTransactions", c.transactions().size());
    m.put("truncated", queue.size() > limit);
    m.put("items", items);
    return m;
  }
}
