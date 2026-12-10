package io.github.drsmin.sysmri.agent.sqlfix;

import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** LLM 개선 SQL 제안(D-104) → JSON 지도·내보내기 표. */
public final class SqlSuggestionMaps {

  private SqlSuggestionMaps() {}

  /** 비교 결과별 건수. */
  public static Map<String, Long> byCheck(List<SqlSuggestion> ss) {
    Map<String, Long> out = new LinkedHashMap<>();
    for (SqlCheck.Status s : SqlCheck.Status.values()) {
      long n = ss.stream().filter(x -> x.check().status() == s && x.error().isEmpty()).count();
      if (n > 0) {
        out.put(s.label(), n);
      }
    }
    long err = ss.stream().filter(x -> !x.error().isEmpty()).count();
    if (err > 0) {
      out.put("제안 못 받음", err);
    }
    return out;
  }

  /** JSON {@code llm} 절. */
  public static Map<String, Object> answer(List<SqlSuggestion> ss, String model, String setup) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("label", SqlSuggestion.LABEL);
    m.put("model", model);
    m.put("verifyDb", setup);
    m.put("byCheck", byCheck(ss));
    List<Map<String, Object>> rows = new ArrayList<>();
    for (SqlSuggestion s : ss) {
      Map<String, Object> r = new LinkedHashMap<>();
      r.put("sql", s.sql());
      r.put("name", s.name());
      r.put("location", s.location());
      r.put("rules", s.rules());
      r.put("label", SqlSuggestion.LABEL);
      r.put("original", s.original());
      r.put("rewritten", s.rewritten());
      r.put("unchanged", !s.rewritten().isEmpty() && s.unchanged());
      r.put("explanation", s.explanation());
      r.put("ddl", s.ddl());
      Map<String, Object> c = new LinkedHashMap<>();
      c.put("status", s.check().status().name().toLowerCase(java.util.Locale.ROOT));
      c.put("label", s.check().label());
      c.put("runs", s.check().runs());
      c.put("rows", s.check().rows());
      r.put("check", c);
      r.put("model", s.model());
      r.put("attempts", s.attempts());
      if (!s.error().isEmpty()) {
        r.put("error", s.error());
      }
      rows.add(r);
    }
    m.put("suggestions", rows);
    m.put(
        "note",
        "LLM 이 고쳐 쓴 SQL 은 모두 제안(검증 전)이다. 규칙 소견의 확인 수준은 바꾸지 않는다. 결과 비교는 시험 DB(DDL·시드·지어낸 행)에서 같은 바인드 값으로 돌린 것이라"
            + " '같음'도 증명이 아니다 — 운영 데이터·실행 계획으로 확인한 뒤 반영한다. :p1… 은 원래 바인드 변수 순서다.");
    return m;
  }

  /** 내보내기 표. */
  public static Sheet sheet(List<SqlSuggestion> ss, String model, String setup) {
    List<List<String>> rows = new ArrayList<>();
    for (SqlSuggestion s : ss) {
      rows.add(
          List.of(
              s.name(),
              s.location(),
              String.join(", ", s.rules()),
              s.original(),
              s.error().isEmpty()
                  ? (s.unchanged() ? "(SQL 그대로 — 인덱스 제안만)" : s.rewritten())
                  : "(" + s.error() + ")",
              String.join("\n", s.ddl()),
              s.error().isEmpty() ? s.check().label() : "",
              s.explanation()));
    }
    return new Sheet(
        "LLM 개선 SQL",
        SqlSuggestion.LABEL
            + " · 모델 "
            + model
            + " · "
            + ss.size()
            + "건 "
            + byCheck(ss)
            + (setup.isEmpty() ? "" : " · " + setup)
            + " — 규칙 소견의 확인 수준과 별개이고, 결과 비교 '같음'도 시험 DB 기준이다",
        List.of("SQL", "위치", "소견 규칙", "원래 SQL", "개선 SQL", "인덱스 제안", "시험 DB 결과 비교", "설명"),
        rows);
  }
}
