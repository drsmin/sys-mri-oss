package io.github.drsmin.sysmri.core.tuning;

import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * SQL 튜닝 소견(D-102) → JSON 지도(MCP {@code sql_tuning}·웹 {@code /api/sql-tuning}·CLI {@code --format
 * json})·표.
 */
public final class SqlTuningMaps {

  private SqlTuningMaps() {}

  /**
   * 걸러서.
   *
   * @param rule 규칙 이름(비면 전부)
   * @param level 중요도 이상(높음·중간·참고, 비면 전부)
   * @param certainty 확인 수준(measured·statement·inferred 또는 한글, 비면 전부)
   * @param text SQL 이름·위치·화면·거래에 든 낱말(비면 전부)
   * @param limit 소견 행 상한
   */
  public static Map<String, Object> answer(
      SqlTuning t, String rule, String level, String certainty, String text, int limit) {
    Predicate<SqlFinding> keep = f -> true;
    if (rule != null && !rule.isBlank()) {
      SqlRule r = SqlRule.of(rule.trim());
      keep = keep.and(f -> f.rule() == r);
    }
    if (level != null && !level.isBlank()) {
      int max = SqlTuning.rank(level.trim());
      if (max >= SqlTuning.LEVELS.size()) {
        throw new IllegalArgumentException("level 은 높음·중간·참고(high·medium·info) 중 하나다: " + level);
      }
      keep = keep.and(f -> SqlTuning.rank(f.level()) <= max);
    }
    if (certainty != null && !certainty.isBlank()) {
      Certainty c = Certainty.of(certainty.trim());
      keep = keep.and(f -> f.certainty() == c);
    }
    if (text != null && !text.isBlank()) {
      String w = text.trim().toUpperCase(Locale.ROOT);
      keep =
          keep.and(
              f ->
                  (f.name()
                          + " "
                          + f.location()
                          + " "
                          + f.site()
                          + " "
                          + String.join(" ", f.entries()))
                      .toUpperCase(Locale.ROOT)
                      .contains(w));
    }
    List<SqlFinding> fs = t.findings().stream().filter(keep).toList();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("queries", t.queries());
    m.put("total", t.findings().size());
    m.put("sqlsWithFindings", t.sqlsWithFindings());
    m.put("byLevel", t.byLevel());
    Map<String, Long> byC = new LinkedHashMap<>();
    t.byCertainty().forEach((k, v) -> byC.put(k.label(), v));
    m.put("byCertainty", byC);
    Map<String, Long> byRule = new LinkedHashMap<>();
    for (SqlRule r : SqlRule.values()) {
      long n = t.findings().stream().filter(f -> f.rule() == r).count();
      if (n > 0) {
        byRule.put(r.id(), n);
      }
    }
    m.put("byRule", byRule);
    m.put("matched", fs.size());
    List<Map<String, Object>> rows = new ArrayList<>();
    fs.stream().limit(Math.max(0, limit)).forEach(f -> rows.add(finding(f)));
    m.put("findings", rows);
    m.put("truncated", fs.size() > rows.size());
    Map<String, Object> stats = new LinkedHashMap<>();
    stats.put("sources", t.stats());
    stats.put("matched", t.matched());
    stats.put("unmatched", t.unmatched().size());
    m.put("measured", stats);
    m.put("ddl", t.ddl());
    m.put(
        "certaintyNote",
        "확정(실측)=운영 실측이 맞음 · 확정(문장)=SQL 원문에 그 모양이 있음(영향은 데이터·인덱스에 달림) · 추정=구조로 미루어 봄(확인 필요)");
    return m;
  }

  static Map<String, Object> finding(SqlFinding f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rule", f.rule().id());
    m.put("title", f.rule().title());
    m.put("level", f.level());
    m.put("certainty", f.certainty().label());
    m.put("sql", f.sql());
    m.put("name", f.name());
    m.put("location", f.location());
    if (!f.site().isEmpty()) {
      m.put("site", f.site());
    }
    m.put("evidence", f.evidence());
    m.put("entries", f.entries());
    if (!f.measured().isEmpty()) {
      m.put("measured", f.measured());
    }
    m.put("why", f.rule().why());
    m.put("advice", f.rule().advice());
    return m;
  }

  /** 내보내기 표(xlsx·md): 소견 전체 · 규칙 설명 · 못 맞춘 실측. */
  public static List<Sheet> sheets(SqlTuning t) {
    List<Sheet> out = new ArrayList<>();
    List<List<String>> rows = new ArrayList<>();
    for (SqlFinding f : t.findings()) {
      rows.add(
          List.of(
              f.level(),
              f.certainty().label(),
              f.rule().title(),
              f.name(),
              f.location(),
              f.site(),
              f.evidence(),
              String.join(", ", f.entries()),
              f.measured()));
    }
    out.add(
        new Sheet(
            "SQL 튜닝 소견",
            "SQL " + t.queries() + "개 · 소견 " + t.findings().size() + "건",
            List.of("중요도", "확인 수준", "규칙", "SQL", "위치", "코드 근거", "근거", "화면·거래", "실측"),
            rows));
    List<List<String>> rules = new ArrayList<>();
    for (SqlRule r : SqlRule.values()) {
      rules.add(
          List.of(
              r.id(),
              r.title(),
              String.valueOf(t.findings().stream().filter(f -> f.rule() == r).count()),
              r.why(),
              r.advice()));
    }
    out.add(new Sheet("SQL 튜닝 규칙", "", List.of("규칙", "이름", "건수", "왜 문제인가", "권고"), rules));
    if (!t.unmatched().isEmpty()) {
      List<List<String>> un = new ArrayList<>();
      for (SqlStats.Row r : t.unmatched()) {
        un.add(
            List.of(
                r.where(),
                r.sql() == null ? "" : r.sql(),
                r.text() == null ? "" : r.text(),
                String.valueOf(r.execs()),
                r.avgMs() < 0 ? "" : String.format(Locale.ROOT, "%.0f", r.avgMs()),
                r.plan()));
      }
      out.add(
          new Sheet("못 맞춘 실측 SQL", "", List.of("출처", "문장 id", "SQL", "실행", "평균(ms)", "계획"), un));
    }
    return out;
  }
}
