package io.github.drsmin.sysmri.core.tuning;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Oracle AWR 보고서(awrrpt — 텍스트·HTML) → 실측 행(D-103). "SQL ordered by …" 표들(경과 시간·실행 횟수·처리 행)을 SQL Id
 * 로 합치고, SQL 원문은 "Complete List of SQL Text" 에서(없으면 각 표 아래 잘린 원문) 가져온다. 표의 열은 머리 글자로 찾는다 —
 * 판(10g~19c)마다 열 순서가 달라도 견딘다. AWR 에는 문장 id(매퍼)도 실행 계획도 없으므로, 맞추기는 SQL 원문으로 하고 계획 열은 비운다.
 */
final class AwrReport {

  private static final Pattern SQL_ID = Pattern.compile("^[0-9a-z]{13}$");
  private static final Pattern DASHES = Pattern.compile("^\\s*-{2,}(?:\\s+-{2,})+\\s*$");
  private static final Pattern SECTION =
      Pattern.compile(
          "(?i)^\\s*(SQL ordered by .+?|Complete List of SQL Text)\\s*(?:DB/Inst:.*)?$");

  private AwrReport() {}

  /** 표 하나: 머리 이름·행(칸 글자). */
  record Table(String title, List<String> header, List<List<String>> rows) {}

  static boolean looks(String text) {
    return text.contains("WORKLOAD REPOSITORY") || text.contains("SQL ordered by");
  }

  static List<SqlStats.Row> rows(String text, String name) {
    boolean html = text.toLowerCase(Locale.ROOT).contains("<table");
    return merge(html ? Html.tables(text) : textTables(text), name);
  }

  /** SQL Id 로 합친 행들 → 실측 행. */
  private static List<SqlStats.Row> merge(List<Table> tables, String name) {
    Map<String, Map<String, String>> byId = new LinkedHashMap<>();
    Map<String, String> fullText = new LinkedHashMap<>();
    for (Table t : tables) {
      collect(t, byId, fullText);
    }
    List<SqlStats.Row> out = new ArrayList<>();
    int i = 0;
    for (Map.Entry<String, Map<String, String>> e : byId.entrySet()) {
      i++;
      String text = fullText.get(e.getKey());
      if (text != null) { // 원문 없이 SQL Id 만으로는 맞출 수 없다
        out.add(row(e.getValue(), text, name + ":" + i + " (" + e.getKey() + ")"));
      }
    }
    return out;
  }

  /** 표 하나의 행을 SQL Id 별 값·원문에 모은다(Complete List 원문이 잘린 원문을 이긴다). */
  private static void collect(
      Table t, Map<String, Map<String, String>> byId, Map<String, String> fullText) {
    int id = col(t.header(), "sql id");
    int txt = col(t.header(), "sql text");
    boolean complete = t.title().toLowerCase(Locale.ROOT).startsWith("complete");
    for (List<String> r : t.rows()) {
      if (id < 0 || id >= r.size() || !SQL_ID.matcher(r.get(id).trim()).matches()) {
        continue;
      }
      String key = r.get(id).trim();
      Map<String, String> v = byId.computeIfAbsent(key, k -> new LinkedHashMap<>());
      for (int c = 0; c < t.header().size() && c < r.size(); c++) {
        v.putIfAbsent(norm(t.header().get(c)), r.get(c).trim());
      }
      String sql = txt >= 0 && txt < r.size() ? r.get(txt).trim() : "";
      if (!sql.isEmpty() && complete) {
        fullText.put(key, sql);
      } else if (!sql.isEmpty()) {
        fullText.putIfAbsent(key, sql);
      }
    }
  }

  private static SqlStats.Row row(Map<String, String> v, String text, String where) {
    double execs = num(first(v, "executions", "execs"));
    double elapsed = num(first(v, "elapsed time (s)", "elapsed time(s)", "elapsed time"));
    double perExec =
        num(first(v, "elapsed time per exec (s)", "elap per exec (s)", "elapsed per exec (s)"));
    // 합계 ÷ 횟수가 더 정밀하다(회당 값은 소수 둘째 자리에서 잘린다)
    double avgMs = elapsed >= 0 && execs > 0 ? elapsed * 1000 / execs : perExec * 1000;
    double rowsPer = num(first(v, "rows per exec"));
    double rowsAll = num(first(v, "rows processed"));
    double rows = rowsPer >= 0 ? rowsPer : execs > 0 ? rowsAll / execs : -1;
    return new SqlStats.Row(
        null,
        text,
        Math.max(0, (long) execs),
        avgMs < 0 ? -1 : avgMs,
        -1,
        rows < 0 ? -1 : rows,
        -1,
        "",
        where);
  }

  private static String first(Map<String, String> v, String... keys) {
    for (String k : keys) {
      if (v.containsKey(k)) {
        return v.get(k);
      }
    }
    return null;
  }

  private static String norm(String h) {
    return h.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
  }

  private static int col(List<String> header, String name) {
    for (int i = 0; i < header.size(); i++) {
      if (norm(header.get(i)).equals(name)) {
        return i;
      }
    }
    return -1;
  }

  static double num(String s) {
    if (s == null) {
      return -1;
    }
    String t = s.replace(",", "").trim();
    try {
      return Double.parseDouble(t);
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  /** 텍스트 보고서: 대시 줄 위 머리(열 폭은 대시 묶음), 아래 값 줄. 값 줄 뒤 잘린 원문 줄들은 SQL Text 칸으로. */
  static List<Table> textTables(String text) {
    String[] lines = text.split("\\R", -1);
    List<Table> out = new ArrayList<>();
    String title = "";
    for (int i = 0; i < lines.length; i++) {
      Matcher s = SECTION.matcher(lines[i]);
      if (s.find()) {
        title = s.group(1).trim();
        continue;
      }
      if (!DASHES.matcher(lines[i]).matches() || title.isEmpty()) {
        continue;
      }
      List<int[]> spans = spans(lines[i]);
      List<String> header = header(lines, i, spans);
      if (!header.stream().map(AwrReport::norm).toList().contains("sql id")) {
        continue;
      }
      boolean complete = title.toLowerCase(Locale.ROOT).startsWith("complete");
      out.add(
          new Table(
              title,
              withText(header),
              complete ? completeRows(lines, i + 1) : valueRows(lines, i + 1, header.size())));
      title = "";
    }
    return out;
  }

  private static List<String> withText(List<String> header) {
    if (header.stream().map(AwrReport::norm).toList().contains("sql text")) {
      return header;
    }
    List<String> h = new ArrayList<>(header);
    h.add("SQL Text");
    return h;
  }

  private static List<int[]> spans(String dashes) {
    List<int[]> out = new ArrayList<>();
    Matcher m = Pattern.compile("-+").matcher(dashes);
    while (m.find()) {
      out.add(new int[] {m.start(), m.end()});
    }
    return out;
  }

  /** 대시 줄 바로 위 머리 줄들(빈 줄 전까지, 많아야 3줄)을 열 폭으로 잘라 붙인다. */
  private static List<String> header(String[] lines, int dash, List<int[]> spans) {
    List<StringBuilder> h = new ArrayList<>();
    spans.forEach(x -> h.add(new StringBuilder()));
    int top = dash;
    while (top > 0
        && dash - top < 3
        && !lines[top - 1].isBlank()
        && !SECTION.matcher(lines[top - 1]).find()) {
      top--;
    }
    for (int l = top; l < dash; l++) {
      String line = lines[l];
      for (int c = 0; c < spans.size(); c++) {
        int a = c == 0 ? 0 : spans.get(c - 1)[1];
        int b = c == spans.size() - 1 ? line.length() : spans.get(c)[1];
        if (a < line.length()) {
          String part = line.substring(a, Math.min(b, line.length())).trim();
          if (!part.isEmpty()) {
            h.get(c).append(h.get(c).length() > 0 ? " " : "").append(part);
          }
        }
      }
    }
    return h.stream().map(StringBuilder::toString).toList();
  }

  /** 값 줄(낱말 수 = 열 수, 끝이 SQL Id) 과 그 아래 잘린 원문(Module: 등 머리 줄 뺀, 빈 줄 전까지). */
  private static List<List<String>> valueRows(String[] lines, int from, int cols) {
    List<List<String>> rows = new ArrayList<>();
    List<String> cur = null;
    StringBuilder sql = new StringBuilder();
    for (int i = from; i < lines.length; i++) {
      String t = lines[i].trim();
      if (SECTION.matcher(lines[i]).find() || t.matches("-{20,}")) {
        break;
      }
      String[] tok = t.split("\\s+");
      if (tok.length == cols && SQL_ID.matcher(tok[cols - 1]).matches()) {
        close(rows, cur, sql);
        cur = new ArrayList<>(List.of(tok));
        sql.setLength(0);
      } else if (cur != null
          && !t.isEmpty()
          && !t.matches("(?i)^(Module|Action|PDB|Container):.*")) {
        sql.append(t).append(' ');
      } else if (t.isEmpty() && cur != null && sql.length() > 0) {
        close(rows, cur, sql);
        cur = null;
      }
    }
    close(rows, cur, sql);
    return rows;
  }

  private static void close(List<List<String>> rows, List<String> cur, StringBuilder sql) {
    if (cur != null) {
      cur.add(sql.toString().trim());
      rows.add(cur);
      sql.setLength(0);
    }
  }

  /** Complete List: "아이디 원문" 다음 들여쓴 이어지는 줄. */
  private static List<List<String>> completeRows(String[] lines, int from) {
    List<List<String>> rows = new ArrayList<>();
    String id = null;
    StringBuilder sql = new StringBuilder();
    for (int i = from; i < lines.length; i++) {
      String raw = lines[i];
      String t = raw.trim();
      if (SECTION.matcher(raw).find() || t.matches("-{20,}") || t.startsWith("Back to")) {
        break;
      }
      String[] tok = t.split("\\s+", 2);
      if (!raw.startsWith(" ") && SQL_ID.matcher(tok[0]).matches()) {
        if (id != null) {
          rows.add(List.of(id, sql.toString().trim()));
        }
        id = tok[0];
        sql.setLength(0);
        if (tok.length > 1) {
          sql.append(tok[1]).append(' ');
        }
      } else if (id != null && !t.isEmpty()) {
        sql.append(t).append(' ');
      }
    }
    if (id != null) {
      rows.add(List.of(id, sql.toString().trim()));
    }
    return rows;
  }

  /** HTML 표 읽기(AWR·그 밖의 보고서 공용). */
  static final class Html {
    private static final Pattern TABLE = Pattern.compile("(?is)<table\\b(.*?)>(.*?)</table>");
    private static final Pattern TR = Pattern.compile("(?is)<tr\\b[^>]*>(.*?)</tr>");
    private static final Pattern CELL = Pattern.compile("(?is)<(t[hd])\\b[^>]*>(.*?)</t[hd]>");
    private static final Pattern SUMMARY = Pattern.compile("(?is)summary\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern HEADING =
        Pattern.compile("(?is)<(?:h[1-4]|p)\\b[^>]*>(.*?)</(?:h[1-4]|p)>");

    private Html() {}

    static List<Table> tables(String html) {
      List<Table> out = new ArrayList<>();
      Matcher t = TABLE.matcher(html);
      int last = 0;
      while (t.find()) {
        String title = title(html.substring(last, t.start()), t.group(1));
        last = t.end();
        List<String> header = null;
        List<List<String>> rows = new ArrayList<>();
        Matcher r = TR.matcher(t.group(2));
        while (r.find()) {
          List<String> cells = new ArrayList<>();
          boolean th = false;
          Matcher c = CELL.matcher(r.group(1));
          while (c.find()) {
            th |= c.group(1).equalsIgnoreCase("th");
            cells.add(text(c.group(2)));
          }
          if (th && header == null) {
            header = cells;
          } else if (!cells.isEmpty()) {
            rows.add(cells);
          }
        }
        if (header != null) {
          out.add(new Table(title, header, rows));
        }
      }
      return out;
    }

    private static String title(String before, String attrs) {
      Matcher h = HEADING.matcher(before);
      String last = "";
      while (h.find()) {
        last = text(h.group(1));
      }
      Matcher s = SUMMARY.matcher(attrs);
      String sum = s.find() ? s.group(1) : "";
      if (sum.toLowerCase(Locale.ROOT).contains("complete list")
          || last.toLowerCase(Locale.ROOT).startsWith("complete list")) {
        return "Complete List of SQL Text";
      }
      return last.isEmpty() ? sum : last;
    }

    static String text(String cell) {
      String s = cell.replaceAll("(?is)<br\\s*/?>", " ").replaceAll("(?s)<[^>]*>", "");
      s =
          s.replace("&lt;", "<")
              .replace("&gt;", ">")
              .replace("&quot;", "\"")
              .replace("&#39;", "'")
              .replace("&apos;", "'")
              .replace("&nbsp;", " ")
              .replace("&amp;", "&");
      return s.replaceAll("\\s+", " ").trim();
    }
  }
}
