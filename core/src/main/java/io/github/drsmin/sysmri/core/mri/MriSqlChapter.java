package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import io.github.drsmin.sysmri.core.tuning.SqlFinding;
import io.github.drsmin.sysmri.core.tuning.SqlRule;
import io.github.drsmin.sysmri.core.tuning.SqlStats;
import io.github.drsmin.sysmri.core.tuning.SqlTuning;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** 결과서 "SQL 튜닝 포인트" 장과 종합 소견 한 줄(D-102). {@code --sql-tuning} 일 때만 싣는다. */
final class MriSqlChapter {

  /** 장 제목. */
  static final String TITLE = "SQL 튜닝 포인트";

  /** 종합 소견 규칙 이름. */
  static final String FINDING = "sql.tuning";

  private MriSqlChapter() {}

  /** 종합 소견. 소견이 없거나 기준에서 껐으면 null. */
  static Finding finding(SqlTuning t, MriCriteria k) {
    if (t.findings().isEmpty()) {
      return null;
    }
    long high = t.byLevel().getOrDefault("높음", 0L);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("count", String.valueOf(t.findings().size()));
    v.put("sqls", String.valueOf(t.sqlsWithFindings()));
    v.put("total", String.valueOf(t.queries()));
    v.put("high", String.valueOf(high));
    v.put("certainty", certainty(t));
    v.put("rules", topRules(t, 3));
    v.put(
        "measured",
        t.stats().isEmpty()
            ? ""
            : f(" 실측 {0}행 중 {1}행을 SQL 에 맞췄다.", t.matched() + t.unmatched().size(), t.matched()));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  /** "확정(실측) 2·확정(문장) 30·추정 12"(0 은 뺀다). */
  static String certainty(SqlTuning t) {
    return t.byCertainty().entrySet().stream()
        .filter(e -> e.getValue() > 0)
        .map(e -> t(e.getKey().label()) + " " + e.getValue())
        .collect(Collectors.joining("·"));
  }

  /** 많은 규칙 순 이름·수. */
  static String topRules(SqlTuning t, int max) {
    Map<SqlRule, Long> n = byRule(t);
    String s =
        n.entrySet().stream()
            .sorted(
                Map.Entry.<SqlRule, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .limit(max)
            .map(e -> e.getKey().title() + " " + e.getValue())
            .collect(Collectors.joining(", "));
    return n.size() > max ? f("{0} 외 {1}종", s, n.size() - max) : s;
  }

  private static Map<SqlRule, Long> byRule(SqlTuning t) {
    Map<SqlRule, Long> n = new LinkedHashMap<>();
    t.findings().forEach(f -> n.merge(f.rule(), 1L, Long::sum));
    return n;
  }

  static Chapter of(SqlTuning t, int limit, MriCriteria k, int top) {
    List<Block> b = new ArrayList<>();
    MriChapters.text(
        b,
        k.text(
            "sql.intro",
            Map.of(
                "total", String.valueOf(t.queries()),
                "count", String.valueOf(t.findings().size()),
                "sqls", String.valueOf(t.sqlsWithFindings()))));
    MriChapters.text(b, k.text("sql.certainty"));
    b.add(cards(t));
    if (t.findings().isEmpty()) {
      MriChapters.text(b, k.text("sql.none"));
    } else {
      findingBlocks(t, limit, top, f("{0}·거래", t(k.voice().term("screen"))), b);
    }
    statsBlocks(t, limit, k, b);
    return new Chapter(TITLE, b);
  }

  private static Cards cards(SqlTuning t) {
    Map<String, Long> lv = t.byLevel();
    Map<Certainty, Long> cs = t.byCertainty();
    return new Cards(
        List.of(
            new Metric(
                "튜닝 소견",
                f("{0}건", t.findings().size()),
                f("SQL {0}개", t.sqlsWithFindings()),
                "base"),
            new Metric("높음", f("{0}건", lv.get("높음")), "먼저 고칠 것", lv.get("높음") > 0 ? "high" : "low"),
            new Metric("중간", f("{0}건", lv.get("중간")), "현대화 때 함께", lv.get("중간") > 0 ? "mid" : "low"),
            new Metric(
                Certainty.MEASURED.label(), f("{0}건", cs.get(Certainty.MEASURED)), "실측 근거", "base"),
            new Metric(
                Certainty.STATEMENT.label(),
                f("{0}건", cs.get(Certainty.STATEMENT)),
                "원문에 있음",
                "base"),
            new Metric(
                Certainty.INFERRED.label(),
                f("{0}건", cs.get(Certainty.INFERRED)),
                "확인 필요",
                "base")));
  }

  private static void findingBlocks(SqlTuning t, int limit, int top, String who, List<Block> b) {
    {
      b.add(new Heading("규칙별 소견"));
      b.add(
          MriChapters.table(
              "규칙별 소견",
              "중요도는 결과서 기준 파일 sql.<규칙>.level 로 바꾼다.",
              List.of("규칙", "중요도", "건수", "확인 수준", "왜 문제인가", "권고"),
              ruleRows(t),
              Integer.MAX_VALUE,
              1));
      b.add(new Heading("소견이 많은 SQL"));
      b.add(
          MriChapters.table(
              "소견이 많은 SQL",
              "",
              List.of("SQL", "위치", "소견", "규칙", who),
              sqlRows(t),
              Math.min(limit, 20),
              -1));
      b.add(new Heading("SQL 튜닝 소견"));
      List<List<String>> rows = findingRows(t);
      List<String> header = List.of("중요도", "확인 수준", "규칙", "SQL", "위치", "근거", who, "실측");
      String note = "근거는 SQL 모양(대문자·리터럴 'S'·바인드 ?·치환 __DYN__)의 조각이다. 원문은 위치(파일:줄)로 본다.";
      if (top > 0) {
        b.addAll(MriChapters.brief("SQL 튜닝 소견", note, header, rows, top, 0));
      } else {
        b.add(MriChapters.table("SQL 튜닝 소견", note, header, rows, limit, 0));
      }
    }
  }

  private static void statsBlocks(SqlTuning t, int limit, MriCriteria k, List<Block> b) {
    b.add(new Heading("실측 자료"));
    if (!t.ddl().isEmpty()) {
      long n = t.findings().stream().filter(f -> f.rule() == SqlRule.INDEX_MISSING).count();
      MriChapters.text(b, k.text("sql.ddl", Map.of("ddl", t.ddl(), "count", String.valueOf(n))));
    }
    if (t.stats().isEmpty()) {
      MriChapters.text(b, k.text("sql.nostats"));
    } else {
      MriChapters.text(
          b,
          k.text(
              "sql.stats",
              Map.of(
                  "sources", String.join(", ", t.stats()),
                  "rows", String.valueOf(t.matched() + t.unmatched().size()),
                  "matched", String.valueOf(t.matched()),
                  "unmatched", String.valueOf(t.unmatched().size()))));
      if (!t.unmatched().isEmpty()) {
        b.add(
            MriChapters.table(
                "못 맞춘 실측 SQL",
                "문장 id 를 넣거나 원문이 분석 범위(매퍼 XML) 밖인지 확인한다.",
                List.of("출처", "문장 id·SQL", "실행", "평균(ms)", "계획"),
                unmatchedRows(t.unmatched()),
                limit,
                -1));
      }
    }
  }

  private static List<List<String>> ruleRows(SqlTuning t) {
    Map<String, List<SqlFinding>> g = new LinkedHashMap<>();
    for (SqlFinding f : t.findings()) {
      g.computeIfAbsent(f.rule().id() + "|" + f.level(), x -> new ArrayList<>()).add(f);
    }
    List<List<String>> rows = new ArrayList<>();
    g.values().stream()
        .sorted(
            (a, c) -> {
              int r = Integer.compare(rank(a.get(0).level()), rank(c.get(0).level()));
              return r != 0 ? r : Integer.compare(c.size(), a.size());
            })
        .forEach(
            fs -> {
              SqlRule r = fs.get(0).rule();
              Map<Certainty, Long> by = new LinkedHashMap<>();
              fs.forEach(f -> by.merge(f.certainty(), 1L, Long::sum));
              String c =
                  by.entrySet().stream()
                      .sorted(Map.Entry.comparingByKey())
                      .map(e -> t(e.getKey().label()) + " " + e.getValue())
                      .collect(Collectors.joining("·"));
              rows.add(
                  List.of(
                      r.title(),
                      fs.get(0).level(),
                      String.valueOf(fs.size()),
                      c,
                      r.why(),
                      r.advice()));
            });
    return rows;
  }

  private static int rank(String level) {
    int i = MriCriteria.LEVELS.indexOf(level);
    return i < 0 ? 9 : i;
  }

  private static List<List<String>> sqlRows(SqlTuning t) {
    Map<String, List<SqlFinding>> g = new LinkedHashMap<>();
    t.findings().forEach(f -> g.computeIfAbsent(f.sql(), x -> new ArrayList<>()).add(f));
    return g.values().stream()
        .sorted(
            (a, c) -> {
              int r = Long.compare(weight(c), weight(a));
              return r != 0 ? r : a.get(0).name().compareTo(c.get(0).name());
            })
        .map(
            fs ->
                List.of(
                    fs.get(0).name(),
                    fs.get(0).location(),
                    String.valueOf(fs.size()),
                    fs.stream()
                        .map(f -> f.rule().title())
                        .distinct()
                        .collect(Collectors.joining(", ")),
                    entries(fs.get(0).entries())))
        .toList();
  }

  /** SQL 무게: 높음 100·중간 10·참고 1 의 합. */
  private static long weight(List<SqlFinding> fs) {
    return fs.stream().mapToLong(f -> (long) Math.pow(10, 2 - Math.min(2, rank(f.level())))).sum();
  }

  private static List<List<String>> findingRows(SqlTuning t) {
    return t.findings().stream()
        .map(
            f ->
                List.of(
                    f.level(),
                    f.certainty().label(),
                    f.rule().title(),
                    f.name(),
                    f.site().isEmpty() ? f.location() : f.location() + " ← " + f.site(),
                    f.evidence(),
                    entries(f.entries()),
                    f.measured()))
        .toList();
  }

  static String entries(List<String> es) {
    if (es.isEmpty()) {
      return "";
    }
    String s = es.stream().limit(3).collect(Collectors.joining(", "));
    return es.size() > 3 ? f("{0} 외 {1}", s, es.size() - 3) : s;
  }

  private static List<List<String>> unmatchedRows(List<SqlStats.Row> rs) {
    return rs.stream()
        .map(
            r ->
                List.of(
                    r.where(),
                    r.sql() != null ? r.sql() : cut(r.text()),
                    String.valueOf(r.execs()),
                    r.avgMs() < 0 ? "" : String.format(Locale.ROOT, "%,.0f", r.avgMs()),
                    r.plan()))
        .toList();
  }

  private static String cut(String s) {
    String t = s == null ? "" : s.replaceAll("\\s+", " ").trim();
    return t.length() > 80 ? t.substring(0, 80) + "…" : t;
  }
}
