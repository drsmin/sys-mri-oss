package io.github.drsmin.sysmri.core.tuning;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 운영 DB 가 내놓는 성능 자료 → {@code sysmri-sql-stats/1}(D-103). {@code --sql-stats} 는 아래를 그대로 받고(알아서 바꾼다),
 * {@code sysmri sql-stats} 명령은 바꾼 표를 파일로 남겨 사람이 문장 id 를 채우거나 고칠 수 있게 한다.
 *
 * <ul>
 *   <li>{@code awr}: Oracle AWR 보고서(awrrpt 텍스트·HTML) — {@link AwrReport}
 *   <li>{@code explain}: 실행 계획 출력 모음(Oracle DBMS_XPLAN·MySQL·PostgreSQL) — {@link ExplainPlans}
 *   <li>{@code csv}: 성능 뷰를 조회해 내려받은 CSV·TSV — Oracle {@code V$SQL}·{@code V$SQLAREA}·{@code
 *       DBA_HIST_SQLSTAT}, PostgreSQL {@code pg_stat_statements}, MySQL {@code
 *       performance_schema.events_statements_summary_by_digest}. 열 이름으로 알아보고 단위(µs·ps·ms·합계/평균)를
 *       맞춘다
 *   <li>{@code slowlog}: MySQL 슬로우 로그(원래 받던 것)
 *   <li>{@code sysmri}: 이미 {@code sysmri-sql-stats/1}
 * </ul>
 */
public final class SqlStatsConvert {

  private SqlStatsConvert() {}

  /**
   * 바꾼 결과.
   *
   * @param kind 알아본 형식(위 목록)
   * @param rows 실측 행
   */
  public record Result(String kind, List<SqlStats.Row> rows) {}

  /** 형식을 알아본다. 모르면 null. */
  public static String detect(String text) {
    String head = firstLine(text);
    if (head.matches("(?i)^format\\s*=.*") || head.matches("(?i)^source\\s*=.*")) {
      return "sysmri";
    }
    if (SqlStats.isSlowLog(text)) {
      return "slowlog";
    }
    if (AwrReport.looks(text)) {
      return "awr";
    }
    if (Csv.looks(head)) {
      return "csv";
    }
    if (ExplainPlans.looks(text)) {
      return "explain";
    }
    return null;
  }

  /** 알아본 형식으로 읽는다. 모르는 형식이면 예외(파일 이름과 함께). */
  public static Result convert(String text, String name) {
    String kind = detect(text);
    if (kind == null) {
      throw new IllegalArgumentException(
          name
              + " 형식을 모른다: "
              + SqlStats.FORMAT
              + "·MySQL 슬로우 로그·Oracle AWR(텍스트·HTML)·실행 계획 출력(EXPLAIN)·성능 뷰 CSV(V$SQL·pg_stat_statements·"
              + "events_statements_summary_by_digest) 중 하나여야 한다");
    }
    List<SqlStats.Row> rows =
        switch (kind) {
          case "awr" -> AwrReport.rows(text, name);
          case "explain" -> ExplainPlans.rows(text, name);
          case "csv" -> Csv.rows(text, name);
          default -> SqlStats.parse(text, name).rows();
        };
    return new Result(kind, rows);
  }

  /**
   * 그래프의 SQL 에 맞춰 문장 id({@code sql} 열)를 채운다 — 원문으로 확정 맞춘 행만(낱말로 짐작한 것은 비워 둔다). 사람이 고칠 표를 만들 때.
   *
   * @return 채운 행(순서 그대로)
   */
  public static List<SqlStats.Row> fillKeys(
      List<SqlStats.Row> rows, io.github.drsmin.sysmri.core.model.CodeGraph graph) {
    List<io.github.drsmin.sysmri.core.model.CodeNode> queries =
        new java.util.TreeMap<>(graph.nodes())
            .values().stream()
                .filter(n -> n.kind() == io.github.drsmin.sysmri.core.model.NodeKind.QUERY)
                .toList();
    List<SqlStats.Row> out = new ArrayList<>();
    for (SqlStats.Row r : rows) {
      SqlMatch.Result m = r.sql() == null ? SqlMatch.match(r, queries) : null;
      if (m != null && m.node() != null && m.method().equals("text")) {
        String key = m.node().attributes().getOrDefault("sql.key", m.node().id());
        out.add(
            new SqlStats.Row(
                key,
                r.text(),
                r.execs(),
                r.avgMs(),
                r.maxMs(),
                r.rows(),
                r.examined(),
                r.plan(),
                r.where()));
      } else {
        out.add(r);
      }
    }
    return out;
  }

  /** {@code sysmri-sql-stats/1} 글로 쓴다(탭·줄바꿈은 빈칸으로). {@code id} 열은 출처 위치. */
  public static String write(List<SqlStats.Row> rows, String source) {
    StringBuilder sb = new StringBuilder();
    sb.append("format = ").append(SqlStats.FORMAT).append('\n');
    if (source != null && !source.isBlank()) {
      sb.append("source = ").append(cell(source)).append('\n');
    }
    sb.append(
            String.join(
                "\t",
                List.of(
                    "sql", "text", "execs", "avg_ms", "max_ms", "rows", "examined", "plan", "id")))
        .append('\n');
    for (SqlStats.Row r : rows) {
      sb.append(
              String.join(
                  "\t",
                  List.of(
                      r.sql() == null ? "" : cell(r.sql()),
                      r.text() == null ? "" : cell(r.text()),
                      r.execs() > 0 ? String.valueOf(r.execs()) : "",
                      num(r.avgMs()),
                      num(r.maxMs()),
                      num(r.rows()),
                      num(r.examined()),
                      cell(r.plan()),
                      cell(r.where()))))
          .append('\n');
    }
    return sb.toString();
  }

  private static String num(double v) {
    if (v < 0) {
      return "";
    }
    if (v == Math.rint(v)) {
      return String.valueOf((long) v);
    }
    return String.format(Locale.ROOT, "%.3f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
  }

  private static String cell(String s) {
    return s.replaceAll("[\\t\\r\\n]+", " ").trim();
  }

  private static String firstLine(String text) {
    for (String l : text.split("\\R")) {
      String t = l.trim();
      if (!t.isEmpty() && !t.startsWith("#")) {
        return t.startsWith("﻿") ? t.substring(1) : t;
      }
    }
    return "";
  }

  /** 성능 뷰 CSV·TSV. */
  static final class Csv {
    private static final List<String> TEXT =
        List.of("sql_fulltext", "sql_text", "query", "query_sample_text", "digest_text", "text");
    private static final List<String> KEY = List.of("sql", "sql_key", "statement_id", "stmt_id");
    private static final List<String> ID = List.of("sql_id", "queryid", "digest", "id");

    private Csv() {}

    static boolean looks(String head) {
      char d = delimiter(head);
      List<String> h = header(parse(head, d).get(0));
      // 우리 표 이름(sql·text·avg_ms·execs)만 있는 것은 format 줄을 빠뜨린 sysmri 표다 — 여기서 받지 않는다(파일:줄 오류로)
      boolean text = h.stream().anyMatch(x -> TEXT.contains(x) && !x.equals("text"));
      boolean measure =
          h.stream()
              .anyMatch(
                  x ->
                      x.matches(
                          "executions(_delta|_total)?|calls|count_star|exec_count|elapsed_time(_delta|_total)?|total_(exec_)?time|mean_(exec_)?time|sum_timer_wait|avg_timer_wait"));
      return text && measure && !head.toLowerCase(Locale.ROOT).startsWith("format");
    }

    static char delimiter(String head) {
      if (head.indexOf('\t') >= 0) {
        return '\t';
      }
      if (head.indexOf(';') >= 0 && head.indexOf(',') < 0) {
        return ';';
      }
      return ',';
    }

    private static List<String> header(List<String> raw) {
      return raw.stream()
          .map(x -> x.trim().replace("﻿", "").replace("\"", "").toLowerCase(Locale.ROOT))
          .toList();
    }

    static List<SqlStats.Row> rows(String text, String name) {
      String body = text.startsWith("﻿") ? text.substring(1) : text;
      String head = firstLine(body);
      List<List<String>> recs = parse(body.substring(body.indexOf(head)), delimiter(head));
      List<String> h = header(recs.get(0));
      List<SqlStats.Row> out = new ArrayList<>();
      for (int i = 1; i < recs.size(); i++) {
        List<String> r = recs.get(i);
        if (r.size() == 1 && r.get(0).isBlank()) {
          continue;
        }
        Map<String, String> v = new LinkedHashMap<>();
        for (int c = 0; c < h.size() && c < r.size(); c++) {
          v.put(h.get(c), r.get(c).trim());
        }
        out.add(row(v, name + ":" + (i + 1)));
      }
      return out;
    }

    private static SqlStats.Row row(Map<String, String> v, String where) {
      String text = pick(v, TEXT);
      double execs =
          n(
              v,
              "executions",
              "executions_delta",
              "executions_total",
              "calls",
              "count_star",
              "exec_count",
              "execs");
      double per = Math.max(1, execs);
      // 평균이 있으면 그대로, 없으면 합계 ÷ 횟수. Oracle µs · PostgreSQL ms · MySQL ps
      double avg =
          firstOf(
              n(v, "avg_ms"),
              n(v, "mean_exec_time", "mean_time"),
              over(n(v, "avg_timer_wait"), 1e9),
              over(n(v, "elapsed_time", "elapsed_time_delta", "elapsed_time_total"), 1e3 * per),
              over(n(v, "total_exec_time", "total_time"), per),
              over(n(v, "sum_timer_wait"), 1e9 * per));
      double max =
          firstOf(
              n(v, "max_ms"), n(v, "max_exec_time", "max_time"), over(n(v, "max_timer_wait"), 1e9));
      // pg_stat_statements rows 는 합계(우리 표 rows 는 평균)
      boolean rowsTotal = !v.containsKey("rows_per_exec") && !v.containsKey("avg_ms");
      double rows =
          firstOf(
              n(v, "rows_per_exec"),
              rowsTotal ? over(n(v, "rows"), per) : n(v, "rows"),
              over(
                  n(
                      v,
                      "rows_processed",
                      "rows_processed_delta",
                      "rows_processed_total",
                      "sum_rows_sent"),
                  per));
      double exam = firstOf(n(v, "examined"), over(n(v, "sum_rows_examined"), per));
      String id = pick(v, ID);
      return new SqlStats.Row(
          pick(v, KEY),
          text == null ? null : digest(text),
          Math.max(0, (long) execs),
          avg,
          max,
          rows,
          exam,
          v.getOrDefault("plan", ""),
          where + (id == null ? "" : " (" + id + ")"));
    }

    /** MySQL 다이제스트 모양을 원문 모양으로: `이름`·{@code IN (...)}·{@code R . COL}. */
    private static String digest(String text) {
      return text.replace("`", "").replace("(...)", "(?)").replaceAll("\\s+\\.\\s+", ".");
    }

    /** 처음으로 0 이상인 값(없으면 -1). */
    private static double firstOf(double... xs) {
      for (double x : xs) {
        if (x >= 0) {
          return x;
        }
      }
      return -1;
    }

    private static double over(double x, double d) {
      return x < 0 ? -1 : x / d;
    }

    private static String pick(Map<String, String> v, List<String> keys) {
      for (String k : keys) {
        String s = v.get(k);
        if (s != null && !s.isBlank()) {
          return s;
        }
      }
      return null;
    }

    private static double n(Map<String, String> v, String... keys) {
      for (String k : keys) {
        if (v.containsKey(k)) {
          double d = AwrReport.num(v.get(k));
          if (d >= 0) {
            return d;
          }
        }
      }
      return -1;
    }

    /** RFC 4180 비슷하게: 큰따옴표 칸 안의 구분자·줄바꿈·"" 를 그대로. */
    static List<List<String>> parse(String text, char d) {
      List<List<String>> out = new ArrayList<>();
      List<String> rec = new ArrayList<>();
      StringBuilder cell = new StringBuilder();
      int i = 0;
      while (i < text.length()) {
        char c = text.charAt(i);
        if (c == '"' && cell.toString().isBlank()) {
          cell.setLength(0);
          i = quoted(text, i + 1, cell);
        } else if (c == d || c == '\n' || c == '\r') {
          rec.add(cell.toString());
          cell.setLength(0);
          i += newline(text, i);
          if (c != d) {
            out.add(rec);
            rec = new ArrayList<>();
          }
        } else {
          cell.append(c);
          i++;
        }
      }
      if (cell.length() > 0 || !rec.isEmpty()) {
        rec.add(cell.toString());
        out.add(rec);
      }
      return out;
    }

    /** CRLF 면 2, 아니면 1. */
    private static int newline(String text, int i) {
      return text.startsWith("\r\n", i) ? 2 : 1;
    }

    /** 큰따옴표 칸 안({@code ""} = 따옴표 하나). 닫는 따옴표 다음 위치. */
    private static int quoted(String text, int from, StringBuilder cell) {
      int i = from;
      while (i < text.length()) {
        if (text.startsWith("\"\"", i)) {
          cell.append('"');
          i += 2;
        } else if (text.charAt(i) == '"') {
          return i + 1;
        } else {
          cell.append(text.charAt(i++));
        }
      }
      return i;
    }
  }
}
