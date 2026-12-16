package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.query.ChangeImpact;
import io.github.drsmin.sysmri.core.query.FlowPath;
import io.github.drsmin.sysmri.core.query.Hop;
import io.github.drsmin.sysmri.core.query.ImpactResult;
import io.github.drsmin.sysmri.core.query.TraceResult;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.List;

/**
 * 질의 결과 → 텍스트(사람). JSON 은 core {@code ResultMaps}(FR-45·63). 신뢰도 낮음은 텍스트에서 {@code [후보]} 로,
 * 표시한다(D-019).
 */
final class Render {

  private Render() {}

  static String impactText(ImpactResult r) {
    StringBuilder out = new StringBuilder();
    out.append(Tr.f("영향: {0} — {1}개", r.target(), r.total()));
    out.append(r.truncated() ? Tr.t(" (상한까지만 보임, --limit 로 늘린다)") : "").append('\n');
    for (ImpactResult.Impacted h : r.hits()) {
      out.append(
          String.format(
              "  %-8s %-11s %s%s%n", h.confidence().label(), h.kind(), h.id(), tag(h.candidate())));
      out.append("           ").append(h.location()).append('\n');
      hopLines(out, h.path(), "           ");
    }
    return out.toString();
  }

  static String traceText(TraceResult r) {
    StringBuilder out = new StringBuilder();
    out.append(Tr.f("추적: {0} — 경로 {1}개", r.entry(), r.paths().size()));
    out.append(r.truncated() ? Tr.t(" (상한까지만)") : "").append('\n');
    out.append(Tr.t("끝점:")).append('\n');
    for (TraceResult.Endpoint e : r.endpoints()) {
      out.append(
          String.format(
              "  %-4s %-8s %s%s%n",
              e.crud(),
              e.confidence().label(),
              e.table(),
              tag(e.confidence().name().equals("LOW"))));
    }
    out.append(Tr.t("경로:")).append('\n');
    for (FlowPath p : r.paths()) {
      out.append("  [")
          .append(p.confidence().label())
          .append("] ")
          .append(pathText(p))
          .append('\n');
    }
    if (!r.sqlWithoutTables().isEmpty()) {
      out.append(Tr.t("테이블 없는 SQL:")).append('\n');
      for (TraceResult.LooseSql q : r.sqlWithoutTables()) {
        out.append(
            String.format(
                "  %-8s %s — %s (%s)%n",
                q.confidence().label(), q.sql(), CliLang.v(q.reason()), q.location()));
      }
    }
    return out.toString();
  }

  static String changeText(ChangeImpact r) {
    StringBuilder out = new StringBuilder();
    out.append(Tr.f("변경: {0}", r.changes().stream().map(c -> c.label()).toList().toString()));
    out.append('\n');
    if (!r.unresolved().isEmpty()) {
      out.append(Tr.f("⚠ 그래프에 없어 추적하지 못한 변경: {0}", r.unresolved().toString())).append('\n');
    }
    section(out, Tr.t("함께 고칠 코드"), r.code());
    section(out, Tr.t("영향 화면"), r.screens());
    section(out, Tr.t("영향 거래"), r.transactions());
    section(out, Tr.t("데이터(테이블·CRUD)"), r.tables());
    return out.toString();
  }

  private static void section(StringBuilder out, String title, List<ChangeImpact.Item> items) {
    out.append(title).append(" (").append(items.size()).append(")\n");
    for (ChangeImpact.Item i : items) {
      String name = i.id().endsWith(i.name()) ? "" : " → " + i.name();
      out.append(
          String.format(
              "  %-4s %-8s %s%s%s%n",
              i.crud().isEmpty() ? "-" : i.crud(),
              i.confidence().label(),
              i.id(),
              name,
              tag(i.candidate())));
      out.append("                ").append(i.location()).append('\n');
    }
  }

  private static String tag(boolean candidate) {
    return candidate ? "  " + Tr.t("[후보 — 주입 근거 없이 이은 구현, 확인 필요]") : "";
  }

  /** 홉마다 한 줄: 종류(거래코드) → 도착 노드 @ 근거 위치. 후보 홉은 {@code ?}. */
  static void hopLines(StringBuilder out, FlowPath p, String indent) {
    if (p.hops().isEmpty()) {
      return;
    }
    out.append(indent).append(p.hops().get(0).from()).append('\n');
    for (Hop h : p.hops()) {
      String tx = h.transactionCode() == null ? "" : "(" + h.transactionCode() + ")";
      String low = h.confidence().name().equals("LOW") ? "?" : "";
      out.append(indent).append("  -").append(h.kind()).append(tx).append(low).append("-> ");
      out.append(h.to()).append("  @ ").append(h.location()).append('\n');
    }
  }

  static String pathText(FlowPath p) {
    if (p.hops().isEmpty()) {
      return Tr.t("(대상 자신)");
    }
    StringBuilder out = new StringBuilder(p.hops().get(0).from());
    for (Hop h : p.hops()) {
      out.append(" -").append(h.kind());
      String tx = h.transactionCode();
      if (tx != null) {
        out.append('(').append(tx).append(')');
      }
      if (h.confidence().name().equals("LOW")) {
        out.append("?");
      }
      out.append("-> ").append(h.to());
    }
    return out.toString();
  }
}
