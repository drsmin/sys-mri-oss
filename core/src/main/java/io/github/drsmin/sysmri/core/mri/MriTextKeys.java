package io.github.drsmin.sysmri.core.mri;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 장 문장 키({@code text.<id>})와 그 자리 이름(D-083·D-086·D-087). {@link MriCriteria} 에서 갈라 냈다. */
final class MriTextKeys {

  private MriTextKeys() {}

  static Map<String, Set<String>> textVars() {
    Map<String, Set<String>> m = new LinkedHashMap<>();
    Set<String> pair = Set.of("previous", "current");
    m.put("diff.intro.graph", pair);
    m.put("diff.intro.digest", pair);
    m.put("diff.intro.rules", pair);
    m.put("diff.rules", Set.of("areas"));
    m.put("diff.rules.note", Set.of());
    m.put("diff.same", Set.of());
    m.put("diff.areas.note", Set.of());
    Set<String> intro = Set.of("past", "rounds", "period");
    m.put("trend.intro", intro);
    m.put("trend.intro.current", intro);
    m.put("trend.intro.same", Set.of());
    m.put("trend.intro.breaks", Set.of("breaks"));
    m.put("trend.rounds.note", Set.of());
    m.put("trend.figure.note", Set.of());
    m.put("trend.figure.left", Set.of("left"));
    m.put("trend.metrics.note", Set.of());
    m.put("trend.rules", Set.of());
    m.put("trend.rules.note", Set.of());
    m.put("trend.steps.note", Set.of());
    m.put("trend.modules.note", Set.of());
    m.put("trend.transactions.note", Set.of());
    chapterVars(m);
    vulnVars(m);
    m.put("sql.intro", Set.of("total", "count", "sqls"));
    m.put(
        "agent.intro",
        Set.of("agents", "graphs", "prebuilt", "tools", "models", "prompts", "count"));
    m.put("agent.certainty", Set.of());
    m.put("agent.none", Set.of());
    m.put("agent.guard", Set.of("count", "high"));
    m.put("agent.rag", Set.of("parts", "retrievers", "rerankers", "count"));
    m.put("agent.trace", Set.of());
    m.put("agent.certainty.measured", Set.of());
    m.put("agent.measured", Set.of("sources", "spans", "runs", "unmatched", "measured"));
    m.put("agent.cost", Set.of("summary", "date"));
    m.put("sql.certainty", Set.of());
    m.put("sql.none", Set.of());
    m.put("sql.stats", Set.of("sources", "rows", "matched", "unmatched"));
    m.put("sql.nostats", Set.of());
    m.put("sql.ddl", Set.of("ddl", "count"));
    m.put("sast.intro", Set.of("files", "languages", "count"));
    m.put("sast.certainty", Set.of());
    m.put("sast.limits", Set.of());
    m.put("sast.none", Set.of());
    m.put("sast.tools", Set.of("tools", "overlap", "only"));
    m.put("sast.old", Set.of());
    m.put("privacy.intro", Set.of("columns", "kinds", "count", "entries", "files"));
    m.put("privacy.certainty", Set.of());
    m.put("privacy.limits", Set.of());
    m.put("privacy.none", Set.of());
    m.put("privacy.old", Set.of());
    m.put("privacy.logs", Set.of("count"));
    m.put("batch.intro", Set.of("jobs", "scheduled", "tables", "links", "count", "online"));
    m.put("batch.certainty", Set.of());
    m.put("batch.limits", Set.of());
    m.put("batch.none", Set.of());
    m.put("batch.history", Set.of("runs", "unmatched"));
    m.put("infra.intro", Set.of("containers", "pools", "settings", "count"));
    m.put("infra.certainty", Set.of());
    m.put("infra.limits", Set.of());
    m.put("infra.none", Set.of());
    m.put("quality.intro", Set.of("files", "tests", "loc", "functions", "transactions", "count"));
    m.put("quality.certainty", Set.of());
    m.put("quality.limits", Set.of());
    m.put("quality.none", Set.of());
    m.put(
        "contrib.intro",
        Set.of("commits", "people", "active", "files", "lines", "from", "to", "count"));
    m.put("contrib.certainty", Set.of());
    m.put("contrib.limits", Set.of());
    m.put("contrib.none", Set.of());
    m.put("size.intro", Set.of("files", "code", "comment", "fp", "units", "tables"));
    m.put("size.fp", Set.of());
    m.put("size.certainty", Set.of());
    m.put("size.limits", Set.of());
    return Collections.unmodifiableMap(m);
  }

  /** 본 장(개요·종합 소견·스택·구조·흐름·패턴·CRUD·난이도·부록) 문장(D-086). */
  private static void chapterVars(Map<String, Set<String>> m) {
    m.put("overview.purpose", Set.of());
    m.put("overview.method", Set.of());
    m.put("summary.none", Set.of());
    m.put("stack.intro", Set.of("items", "flagged", "asOf"));
    m.put("stack.table.note", Set.of());
    m.put("structure.intro", Set.of());
    m.put("structure.modules.note", Set.of());
    m.put("structure.confidence", Set.of());
    m.put("flows.intro", Set.of("transactions"));
    m.put("flows.table.note", Set.of());
    m.put("patterns.intro", Set.of("irregular", "review"));
    m.put("patterns.table.note", Set.of());
    m.put("patterns.review.note", Set.of());
    m.put("data.intro", Set.of("tables", "screens", "transactions"));
    m.put("data.tables.note", Set.of());
    m.put("difficulty.intro", Set.of("score", "grade"));
    m.put("difficulty.evidence.note", Set.of());
    m.put("appendix.patterns", Set.of("floor", "threshold"));
  }

  /** 취약점 절·부록 등급 문장(D-087). */
  private static void vulnVars(Map<String, Set<String>> m) {
    m.put("vuln.none", Set.of());
    m.put("vuln.intro", Set.of("source", "advisories", "locations"));
    m.put("vuln.intro.excepted", Set.of());
    m.put("vuln.hashes", Set.of("count"));
    m.put("vuln.guessed", Set.of("count"));
    m.put("vuln.table.note", Set.of());
    m.put("vuln.excepted.intro", Set.of("entries", "today", "count"));
    m.put("vuln.excepted.expired", Set.of("count"));
    m.put("vuln.excepted.unused", Set.of("count", "list"));
    m.put("vuln.excepted.table.note", Set.of("days"));
    m.put(
        "vuln.changes.intro",
        Set.of("previous", "current", "new", "changed", "resolved", "unchanged"));
    m.put("vuln.changes.reversed", Set.of());
    m.put("vuln.changes.same", Set.of());
    m.put("vuln.changes.table.note", Set.of());
    m.put("appendix.grades", Set.of("low", "upto", "high", "grade1", "grade2", "grade3"));
    m.put("appendix.quick", Set.of("score", "dependency"));
  }

  /** 기본과 같으면 해시에 넣지 않는 키 접두(D-079 뒤에 더한 분야, {@link MriCriteria#later}). */
  static final java.util.List<String> LATER =
      java.util.List.of(
          "metric.",
          "text.",
          "finding.diff.",
          "finding.trend.",
          "vuln.expiring.",
          "sql.",
          "finding.sql.",
          "sast.",
          "finding.sast.",
          "privacy.",
          "finding.privacy.",
          "batch.",
          "finding.batch.",
          "infra.",
          "finding.infra.",
          "quality.",
          "finding.quality.",
          "contrib.",
          "finding.contrib.",
          "size.",
          "agent.",
          "finding.agent.",
          "finding.front.",
          "finding.vuln.expiring.");
}
