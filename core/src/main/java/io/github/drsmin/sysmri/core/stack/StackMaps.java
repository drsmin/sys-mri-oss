package io.github.drsmin.sysmri.core.stack;

import io.github.drsmin.sysmri.core.vuln.Advisory;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 기술 스택 → JSON 으로 쓸 Map·List 모양. CLI {@code --json}·MCP {@code tech_stack}·웹 API 가 같은 모양을 쓴다. */
public final class StackMaps {

  private StackMaps() {}

  /**
   * 스택 전체 또는 분류 하나.
   *
   * @param category 분류(null 이면 전부)
   * @param evidenceLimit 항목마다 보일 근거 수 상한(나머지는 개수만)
   */
  public static Map<String, Object> stack(TechStack s, String category, int evidenceLimit) {
    List<StackItem> items = category == null ? s.items() : s.items(category);
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("summary", summary(items));
    m.put("flagged", items.stream().filter(i -> !i.eol().isEmpty()).map(StackItem::label).toList());
    m.put("eolAsOf", s.eolAsOf());
    if (!s.vulnBundle().isEmpty()) {
      m.put("vulnAsOf", s.vulnAsOf());
      m.put("vulnSource", s.vulnBundle().meta().getOrDefault("source", ""));
      m.put(
          "vulnCount",
          items.stream().flatMap(i -> i.vulns().stream()).filter(v -> !v.excepted()).count());
      long excepted =
          items.stream().flatMap(i -> i.vulns().stream()).filter(StackVuln::excepted).count();
      if (excepted > 0) {
        m.put("exceptedCount", excepted);
      }
      int soon = s.expiringExceptions().size();
      int lapsed = s.expiredExceptions().size();
      if (soon > 0 || lapsed > 0) {
        // 웹 요약 배지(D-080): 곧 만료·이미 만료돼 다시 보이는 예외 줄
        m.put("exceptionsExpiring", soon);
        m.put("exceptionsLapsed", lapsed);
        m.put("expiringDays", s.exceptions().soonDays());
      }
    }
    if (!s.jarHashes().isEmpty()) {
      m.put("jarHashResolved", s.hashResolvedJars());
    }
    // 소스 문법 > 빌드 대상(D-082): 있을 때만
    s.syntaxAboveTarget().ifPresent(c -> m.put("warnings", List.of(c.message())));
    List<Object> out = new ArrayList<>();
    items.forEach(i -> out.add(item(i, evidenceLimit)));
    m.put("items", out);
    return m;
  }

  /** 분류 → {@code 이름 버전} 목록. */
  static Map<String, Object> summary(List<StackItem> items) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (StackItem i : items) {
      @SuppressWarnings("unchecked")
      List<String> labels =
          (List<String>) m.computeIfAbsent(i.category(), k -> new ArrayList<String>());
      labels.add(i.label());
    }
    return m;
  }

  static Map<String, Object> item(StackItem i, int evidenceLimit) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("category", i.category());
    m.put("name", i.name());
    m.put("versions", i.versions());
    if (!i.eol().isEmpty()) {
      List<Object> eol = new ArrayList<>();
      for (EolStatus e : i.eol()) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("version", e.version());
        o.put("status", e.status());
        o.put("since", e.since());
        o.put("note", e.note());
        eol.add(o);
      }
      m.put("eol", eol);
    }
    if (!i.vulns().isEmpty()) {
      List<Object> vs = new ArrayList<>();
      i.vulns().forEach(v -> vs.add(vuln(v)));
      m.put("vulns", vs);
    }
    List<Object> ev = new ArrayList<>();
    i.evidence().stream().limit(evidenceLimit).forEach(e -> ev.add(evidence(e)));
    m.put("evidence", ev);
    m.put("evidenceTotal", i.evidence().size());
    return m;
  }

  private static Map<String, Object> evidence(StackEvidence e) {
    Map<String, Object> o = new LinkedHashMap<>();
    o.put("version", e.version());
    o.put("location", e.location());
    o.put("basis", e.basis());
    o.put("snippet", e.snippet());
    if (!e.coords().isEmpty()) {
      o.put("coords", e.coords());
    }
    if (!e.sha1().isEmpty()) {
      o.put("sha1", e.sha1());
    }
    return o;
  }

  /** 맞은 취약점 하나(MCP·웹·CLI 같은 모양). */
  public static Map<String, Object> vuln(StackVuln v) {
    Map<String, Object> o = new LinkedHashMap<>();
    Advisory a = v.match().advisory();
    o.put("id", a.primaryId());
    o.put("advisory", a.id());
    o.put("cves", a.cves());
    o.put("severity", a.severity());
    o.put("coord", v.match().coord());
    o.put("version", v.match().version());
    o.put("fixed", v.match().fixed());
    o.put("exact", v.match().exact());
    o.put("summary", a.summary());
    o.put("stack", v.name());
    o.put("location", v.location());
    if (v.exception() != null) {
      o.put("excepted", v.excepted());
      o.put("exception", exception(v.exception()));
    }
    return o;
  }

  /** 붙은 예외 하나(D-070): 상태·만료일·남은 날·승인자·사유·적힌 곳. */
  public static Map<String, Object> exception(VulnExceptions.Applied a) {
    Map<String, Object> o = new LinkedHashMap<>();
    o.put("state", a.state().name());
    o.put("expires", a.entry().expires().toString());
    o.put("daysLeft", a.daysLeft());
    o.put("expiresSoon", a.expiresSoon());
    o.put("approver", a.entry().approver());
    o.put("reason", a.entry().reason());
    o.put("target", a.entry().target());
    if (!a.entry().modules().isEmpty()) {
      o.put("modules", a.entry().modules());
    }
    o.put("id", a.entry().id());
    o.put("source", a.entry().location());
    return o;
  }

  /** 번들 공지 하나(검색 결과용). */
  public static Map<String, Object> advisory(Advisory a) {
    Map<String, Object> o = new LinkedHashMap<>();
    o.put("id", a.primaryId());
    o.put("advisory", a.id());
    o.put("cves", a.cves());
    o.put("severity", a.severity());
    o.put("package", a.ecosystem() + ":" + a.pkg());
    List<String> ranges = new ArrayList<>();
    for (Advisory.Range r : a.ranges()) {
      String from =
          r.introduced().isEmpty() || r.introduced().equals("0") ? "" : ">=" + r.introduced() + " ";
      ranges.add(
          from
              + (!r.fixed().isEmpty()
                  ? "<" + r.fixed()
                  : r.lastAffected().isEmpty() ? "(전부)" : "<=" + r.lastAffected()));
    }
    o.put("affected", ranges.isEmpty() ? a.versions() : ranges);
    o.put("summary", a.summary());
    return o;
  }
}
