package io.github.drsmin.sysmri.core.tuning;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 운영에서 잰 SQL 값(D-102, 선택 입력). 정적 분석은 "느릴 수 있다" 까지만 말한다 — 이 파일이 붙으면 맞은 SQL 의 소견을 "확정(실측)" 으로 올린다. 두
 * 형식을 받는다.
 *
 * <ul>
 *   <li>{@value #FORMAT}: 첫 줄 {@code format = sysmri-sql-stats/1}, {@code source = …}(선택), 다음 탭 구분
 *       머리 행과 값 행. 열 {@code sql}(매퍼 문장 id, 예 {@code hist.jobHist.searchJobHistList})·{@code
 *       text}(SQL 원문) 중 하나는 있어야 하고, {@code execs}·{@code avg_ms}·{@code max_ms}·{@code rows}·{@code
 *       examined}·{@code plan}(실행 계획 요약, 예 {@code TABLE ACCESS FULL TH_JOB_HIST}) 는 선택.
 *       AWR·APM·EXPLAIN 결과를 이 모양으로 옮겨 붙인다. {@code id} 열(선택)은 원래 자료의 위치(변환기가 채운다)
 *   <li>MySQL 슬로우 쿼리 로그 원본({@code # Query_time:} 줄로 알아본다): 같은 지문(리터럴을 ? 로)끼리 묶어 횟수·평균·최대를 낸다
 * </ul>
 *
 * @param source 출처(파일 이름·{@code source} 값)
 * @param rows 행(같은 SQL 이 여러 번이면 그대로 — 맞출 때 합친다)
 */
public record SqlStats(List<String> source, List<Row> rows) {

  /** 형식 이름. */
  public static final String FORMAT = "sysmri-sql-stats/1";

  private static final Pattern QUERY_TIME =
      Pattern.compile(
          "^#\\s*Query_time:\\s*([0-9.]+).*?Rows_sent:\\s*(\\d+)\\s+Rows_examined:\\s*(\\d+)");

  public SqlStats {
    source = List.copyOf(source);
    rows = List.copyOf(rows);
  }

  /**
   * 잰 값 한 줄.
   *
   * @param sql 매퍼 문장 id(없으면 null)
   * @param text SQL 원문(없으면 null)
   * @param execs 실행 횟수(모르면 0)
   * @param avgMs 평균 시간(ms, 모르면 -1)
   * @param maxMs 최대 시간(ms, 모르면 -1)
   * @param rows 돌려준 행(평균, 모르면 -1)
   * @param examined 읽은 행(평균, 모르면 -1)
   * @param plan 실행 계획 요약(없으면 빈 문자열)
   * @param where 출처 파일:줄
   */
  public record Row(
      String sql,
      String text,
      long execs,
      double avgMs,
      double maxMs,
      double rows,
      double examined,
      String plan,
      String where) {}

  /** 없음. */
  public static SqlStats none() {
    return new SqlStats(List.of(), List.of());
  }

  public boolean isEmpty() {
    return rows.isEmpty();
  }

  /** 파일들을 읽어 합친다. 형식을 모르면 파일:줄과 함께 예외. */
  public static SqlStats load(List<Path> files) {
    List<String> src = new ArrayList<>();
    List<Row> rows = new ArrayList<>();
    for (Path p : files) {
      String text;
      try {
        text = Files.readString(p, StandardCharsets.UTF_8);
      } catch (IOException e) {
        throw new UncheckedIOException("SQL 실측 파일을 못 읽었다: " + p, e);
      }
      SqlStats one = parse(text, p.getFileName().toString());
      src.addAll(one.source());
      rows.addAll(one.rows());
    }
    return new SqlStats(src, rows);
  }

  /** 글 하나. 표·슬로우 로그가 아니면 AWR·실행 계획·성능 뷰 CSV 를 알아서 바꾼다(D-103, {@link SqlStatsConvert}). */
  public static SqlStats parse(String text, String name) {
    String[] lines = text.split("\\R", -1);
    if (isSlowLog(text)) {
      return slowLog(lines, name);
    }
    String kind = SqlStatsConvert.detect(text);
    if (kind != null && !kind.equals("sysmri")) {
      return new SqlStats(
          List.of(name + " (" + label(kind) + ")"), SqlStatsConvert.convert(text, name).rows());
    }
    return table(lines, name);
  }

  /** 형식 이름 → 사람이 읽는 이름. */
  static String label(String kind) {
    return switch (kind) {
      case "awr" -> "Oracle AWR";
      case "explain" -> "실행 계획";
      case "csv" -> "성능 뷰 CSV";
      case "slowlog" -> "MySQL 슬로우 로그";
      default -> FORMAT;
    };
  }

  /** MySQL 슬로우 로그인가({@code # Query_time:} 줄). */
  static boolean isSlowLog(String text) {
    for (String l : text.split("\\R", -1)) {
      if (QUERY_TIME.matcher(l.trim()).find()) {
        return true;
      }
    }
    return false;
  }

  private static SqlStats table(String[] lines, String name) {
    String source = name;
    boolean format = false;
    List<String> header = null;
    List<Row> rows = new ArrayList<>();
    for (int i = 0; i < lines.length; i++) {
      String t = lines[i].trim();
      String at = name + ":" + (i + 1);
      if (t.isEmpty() || t.startsWith("#")) {
        continue;
      }
      if (header == null && t.matches("(?i)^(format|source)\\s*=.*")) {
        String v = t.substring(t.indexOf('=') + 1).trim();
        if (t.toLowerCase(Locale.ROOT).startsWith("format")) {
          format = format(v, at);
        } else {
          source = name + " (" + v + ")";
        }
        continue;
      }
      if (!format) {
        throw new IllegalArgumentException(
            at
                + " 첫 줄은 format = "
                + FORMAT
                + " 이거나 MySQL 슬로우 로그·Oracle AWR·실행 계획 출력·성능 뷰 CSV 여야 한다");
      }
      List<String> cells = List.of(lines[i].split("\t", -1));
      if (header == null) {
        header = header(cells, at);
      } else {
        rows.add(row(header, cells, at));
      }
    }
    if (!format) {
      throw new IllegalArgumentException(name + " 에 format = " + FORMAT + " 줄이 없다");
    }
    return new SqlStats(List.of(source), rows);
  }

  private static boolean format(String v, String at) {
    if (!v.equals(FORMAT)) {
      throw new IllegalArgumentException(at + " 형식이 " + FORMAT + " 이 아니다: " + v);
    }
    return true;
  }

  private static List<String> header(List<String> cells, String at) {
    List<String> h = cells.stream().map(c -> c.trim().toLowerCase(Locale.ROOT)).toList();
    if (!h.contains("sql") && !h.contains("text")) {
      throw new IllegalArgumentException(at + " 머리 행에 sql 이나 text 열이 있어야 한다: " + h);
    }
    return h;
  }

  private static Row row(List<String> header, List<String> cells, String where) {
    Map<String, String> v = new LinkedHashMap<>();
    for (int c = 0; c < header.size() && c < cells.size(); c++) {
      v.put(header.get(c), cells.get(c).trim());
    }
    return new Row(
        blank(v.get("sql")),
        blank(v.get("text")),
        (long) num(v.get("execs"), 0, where),
        num(v.get("avg_ms"), -1, where),
        num(v.get("max_ms"), -1, where),
        num(v.get("rows"), -1, where),
        num(v.get("examined"), -1, where),
        v.getOrDefault("plan", ""),
        v.get("id") == null || v.get("id").isBlank() ? where : where + " ← " + v.get("id"));
  }

  /** 슬로우 로그 한 건: 시간(ms)·돌려준 행·읽은 행·SQL·머리 줄. */
  private record Entry(double ms, double sent, double examined, String sql, int line) {}

  /** MySQL 슬로우 로그: 머리 줄 다음 SQL 줄들을 지문으로 묶는다. */
  private static SqlStats slowLog(String[] lines, String name) {
    Map<String, List<Entry>> byFp = new LinkedHashMap<>();
    for (Entry e : entries(lines)) {
      byFp.computeIfAbsent(SqlMatch.fingerprint(e.sql()), k -> new ArrayList<>()).add(e);
    }
    List<Row> rows = new ArrayList<>();
    byFp.forEach(
        (fp, es) -> {
          int n = es.size();
          rows.add(
              new Row(
                  null,
                  es.get(0).sql(),
                  n,
                  es.stream().mapToDouble(Entry::ms).sum() / n,
                  es.stream().mapToDouble(Entry::ms).max().orElse(-1),
                  es.stream().mapToDouble(Entry::sent).sum() / n,
                  es.stream().mapToDouble(Entry::examined).sum() / n,
                  "",
                  name + ":" + es.get(0).line()));
        });
    return new SqlStats(List.of(name + " (MySQL 슬로우 로그)"), rows);
  }

  private static List<Entry> entries(String[] lines) {
    List<Entry> out = new ArrayList<>();
    Matcher head = null;
    int at = 0;
    StringBuilder sql = new StringBuilder();
    for (int i = 0; i <= lines.length; i++) {
      String t = i < lines.length ? lines[i].trim() : "# end";
      if (t.startsWith("#")) {
        if (head != null && sql.length() > 0) {
          out.add(
              new Entry(
                  Double.parseDouble(head.group(1)) * 1000,
                  Double.parseDouble(head.group(2)),
                  Double.parseDouble(head.group(3)),
                  sql.toString().trim().replaceAll(";\\s*$", ""),
                  at));
          head = null;
          sql.setLength(0);
        }
        Matcher m = QUERY_TIME.matcher(t);
        if (m.find()) {
          head = m;
          at = i + 1;
        }
      } else if (head != null
          && !t.isEmpty()
          && !t.matches("(?i)^(SET\\s+timestamp|use\\s+\\w+).*")) {
        sql.append(t).append(' ');
      }
    }
    return out;
  }

  private static String blank(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  private static double num(String s, double none, String where) {
    if (s == null || s.isBlank()) {
      return none;
    }
    try {
      return Double.parseDouble(s.replace(",", "").trim());
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(where + " 숫자가 아니다: " + s, e);
    }
  }
}
