package io.github.drsmin.sysmri.agent.sqlfix;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 원래 SQL 과 개선 SQL 을 같은 시험 DB(H2 메모리, Oracle 모드)에서 같은 바인드 값으로 돌려 결과를 견준다(D-104).
 *
 * <p>시험 DB = 사용자가 준 DDL·시드 스크립트 + 테이블마다 지어낸 행(같은 이름 컬럼은 값을 나눠 써 조인이 맞게). 바인드 값은 자리표시 {@code :pN} 앞뒤
 * 모양으로 고른다 — 비교 대상 컬럼에 실제로 든 값, {@code TO_DATE(:pN, …)} 은 넓은 날짜 범위. 조회는 결과 행을(원래 SQL 에 ORDER BY 가
 * 있으면 순서까지), 변경문은 바뀐 행 수와 언급한 테이블의 내용을 견주고 되돌린다.
 *
 * <p>H2 드라이버는 실행 때 클래스패스에 있어야 한다(app 이 싣는다). 없으면 {@link SqlCheck.Status#SKIPPED}.
 */
public final class SqlEquivalence implements AutoCloseable {

  /** 자리표시 {@code :p1}(따옴표 밖). */
  static final Pattern PLACEHOLDER = Pattern.compile(":(p\\d+)\\b");

  private static final AtomicInteger SEQ = new AtomicInteger();
  private static final Pattern TO_DATE =
      Pattern.compile("(?i)(<=|>=|<|>|=)?\\s*TO_DATE\\s*\\(\\s*:(p\\d+)\\s*,\\s*'([^']*)'");
  private static final Pattern COL_BEFORE =
      Pattern.compile(
          "(?i)([A-Za-z_][\\w$#]*)\\s*(=|<>|!=|>=|<=|<|>|\\bLIKE\\b|\\bIN\\s*\\(\\s*)\\s*:(p\\d+)\\b");
  private static final Pattern COL_AFTER =
      Pattern.compile(
          "(?i):(p\\d+)\\s*(?:=|<>|!=|>=|<=|<|>|\\bBETWEEN\\b)\\s*(?:[A-Za-z_][\\w$#]*\\.)?([A-Za-z_][\\w$#]*)");
  private static final Pattern WORD = Pattern.compile("[A-Za-z_][\\w$#]*");

  private final List<Path> scripts;
  private final int synthRows;
  private final int runs;
  private Connection db;
  private String setupNote = "";
  private Map<String, List<String>> tableColumns = Map.of();

  /**
   * @param scripts DDL·시드 스크립트(Oracle 문법 그대로 — H2 Oracle 모드가 못 받는 문은 건너뛰고 수만 적는다)
   * @param synthRows 테이블마다 지어낼 행 수
   * @param runs 바인드 값 묶음 수(회차)
   */
  public SqlEquivalence(List<Path> scripts, int synthRows, int runs) {
    this.scripts = List.copyOf(scripts);
    this.synthRows = synthRows;
    this.runs = Math.max(1, runs);
  }

  /** 시험 DB 를 만든 요약(테이블 수·못 돌린 문). 아직 안 만들었으면 빈 문자열. */
  public String setupNote() {
    return setupNote;
  }

  /**
   * @param original 원래 SQL({@code :pN} 자리표시)
   * @param rewritten 개선 SQL(같은 자리표시만 쓴다)
   */
  public SqlCheck check(String original, String rewritten) {
    SqlCheck pre = precheck(original, rewritten);
    if (pre != null) {
      return pre;
    }
    Connection c;
    try {
      c = open();
    } catch (SQLException e) {
      return SqlCheck.skipped("시험 DB(H2)를 못 열었다: " + oneLine(e));
    }
    boolean write = isWrite(original);
    Map<String, List<Object>> values = values(c, original);
    long rows = 0;
    for (int r = 0; r < runs; r++) {
      Map<String, Object> bind = new LinkedHashMap<>();
      for (var e : values.entrySet()) {
        bind.put(e.getKey(), e.getValue().get(r % e.getValue().size()));
      }
      Outcome a;
      try {
        a = run(c, original, bind, write);
      } catch (SQLException e) {
        return SqlCheck.skipped("원래 SQL 이 시험 DB 에서 안 돈다(방언·스키마 차이): " + oneLine(e));
      }
      Outcome b;
      try {
        b = run(c, rewritten, bind, write);
      } catch (SQLException e) {
        return new SqlCheck(SqlCheck.Status.FAILED, (r + 1) + "회차: " + oneLine(e), r + 1, rows);
      }
      rows += a.rows;
      boolean ordered = !write && orderedTop(original);
      String diff = a.diff(b, ordered);
      if (diff != null) {
        return new SqlCheck(
            SqlCheck.Status.DIFFERENT, (r + 1) + "회차 " + describe(bind) + ": " + diff, r + 1, rows);
      }
    }
    String note = runs + "회 · 원래 결과 " + rows + "행" + (write ? "(바뀐 행)" : "");
    return new SqlCheck(rows == 0 ? SqlCheck.Status.WEAK : SqlCheck.Status.SAME, note, runs, rows);
  }

  /** 돌리기 전에 걸러 낼 것: 문자열 치환·원문에 없는 자리표시. 없으면 null. */
  private static SqlCheck precheck(String original, String rewritten) {
    if (original.contains("__DYN__") || rewritten.contains("__DYN__")) {
      return SqlCheck.skipped("문자열 치환(${}) 이 있어 돌릴 수 없다");
    }
    Set<String> known = names(original);
    for (String n : names(rewritten)) {
      if (!known.contains(n)) {
        return new SqlCheck(SqlCheck.Status.FAILED, "원래 SQL 에 없는 자리표시 :" + n, 0, 0);
      }
    }
    return null;
  }

  @Override
  public void close() {
    if (db != null) {
      try {
        db.close();
      } catch (SQLException ignored) {
        // 메모리 DB — 닫기 실패는 무시
      }
    }
  }

  // ── 시험 DB ──────────────────────────────────────────────────────────

  private Connection open() throws SQLException {
    if (db != null) {
      return db;
    }
    db =
        DriverManager.getConnection(
            "jdbc:h2:mem:sysmri_sqlfix_" + SEQ.incrementAndGet() + ";MODE=Oracle;DB_CLOSE_DELAY=0");
    int ok = 0;
    List<String> failed = new ArrayList<>();
    for (Path p : scripts) {
      String text;
      try {
        text = Files.readString(p, StandardCharsets.UTF_8);
      } catch (IOException e) {
        failed.add(p.getFileName() + ": 읽기 실패");
        continue;
      }
      for (String s : statements(text)) {
        try (Statement st = db.createStatement()) {
          st.execute(s);
          ok++;
        } catch (SQLException e) {
          failed.add(s.length() > 40 ? s.substring(0, 40) + "…" : s);
        }
      }
    }
    tableColumns = columns(db);
    int made = synth(db);
    db.setAutoCommit(false);
    setupNote =
        "시험 DB(H2 Oracle 모드): 스크립트 문 "
            + ok
            + "개"
            + (failed.isEmpty() ? "" : "(못 돌린 " + failed.size() + "개)")
            + " · 테이블 "
            + tableColumns.size()
            + "개 · 지어낸 행 "
            + made
            + "개";
    return db;
  }

  /** 스크립트 → 문(따옴표 밖 {@code ;}, 줄 주석 제거, {@code /} 만 있는 줄도 끝). */
  static List<String> statements(String text) {
    List<String> out = new ArrayList<>();
    StringBuilder cur = new StringBuilder();
    boolean quoted = false;
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (!quoted && ch == '-' && i + 1 < text.length() && text.charAt(i + 1) == '-') {
        while (i < text.length() && text.charAt(i) != '\n') {
          i++;
        }
        cur.append('\n');
        continue;
      }
      if (ch == '\'') {
        quoted = !quoted;
      }
      if (!quoted && ch == ';') {
        add(out, cur);
        continue;
      }
      cur.append(ch);
    }
    add(out, cur);
    return out;
  }

  private static void add(List<String> out, StringBuilder cur) {
    String s = cur.toString().replaceAll("(?m)^\\s*/\\s*$", "").strip();
    if (!s.isEmpty()) {
      out.add(s);
    }
    cur.setLength(0);
  }

  private static Map<String, List<String>> columns(Connection c) throws SQLException {
    Map<String, List<String>> out = new TreeMap<>();
    DatabaseMetaData md = c.getMetaData();
    try (ResultSet rs = md.getColumns(null, "PUBLIC", "%", "%")) {
      while (rs.next()) {
        out.computeIfAbsent(rs.getString("TABLE_NAME"), k -> new ArrayList<>())
            .add(rs.getString("COLUMN_NAME"));
      }
    }
    return out;
  }

  /** 테이블마다 행을 지어 넣는다. 부모 테이블이 먼저 차도록 몇 번 돈다(실패한 행은 버린다). */
  private int synth(Connection c) throws SQLException {
    if (synthRows <= 0) {
      return 0;
    }
    record Col(String name, int type, int size, boolean nullable) {}
    Map<String, List<Col>> cols = new TreeMap<>();
    try (ResultSet rs = c.getMetaData().getColumns(null, "PUBLIC", "%", "%")) {
      while (rs.next()) {
        cols.computeIfAbsent(rs.getString("TABLE_NAME"), k -> new ArrayList<>())
            .add(
                new Col(
                    rs.getString("COLUMN_NAME"),
                    rs.getInt("DATA_TYPE"),
                    rs.getInt("COLUMN_SIZE"),
                    rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls));
      }
    }
    int made = 0;
    Set<String> done = new LinkedHashSet<>();
    for (int pass = 0; pass < 3; pass++) {
      for (var t : cols.entrySet()) {
        for (int i = 0; i < synthRows; i++) {
          String key = t.getKey() + "#" + i;
          if (done.contains(key)) {
            continue;
          }
          List<Col> cs = t.getValue();
          StringBuilder sql = new StringBuilder("INSERT INTO \"" + t.getKey() + "\" (");
          List<Object> vals = new ArrayList<>();
          for (Col col : cs) {
            vals.add(
                value(c, t.getKey(), col.name(), col.type(), col.size(), i + pass * synthRows));
          }
          sql.append(String.join(", ", cs.stream().map(x -> "\"" + x.name() + "\"").toList()));
          sql.append(") VALUES (").append(String.join(", ", Collections.nCopies(cs.size(), "?")));
          sql.append(")");
          try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int k = 0; k < vals.size(); k++) {
              ps.setObject(k + 1, vals.get(k));
            }
            ps.executeUpdate();
            done.add(key);
            made++;
          } catch (SQLException ignored) {
            // 키 중복·외래 키 — 다음 회에 부모가 차면 들어갈 수 있다
          }
        }
      }
    }
    return made;
  }

  /** 지어낼 값: 짝수 행은 다른 테이블의 같은(끝이 같은) 이름 컬럼에 이미 든 값을 빌려 조인이 맞게, 홀수 행은 새 값. */
  private Object value(Connection c, String table, String col, int type, int size, int i) {
    if (i % 2 == 0) {
      List<Object> pool = existing(c, col, 8, table);
      if (!pool.isEmpty()) {
        // 컬럼마다 다른 자리에서 시작해 FROM_ACCT_NO 와 TO_ACCT_NO 처럼 같은 값 묶음을 빌리는 두 컬럼이 늘 같은 값이 되지 않게
        return pool.get((i / 2 + Math.floorMod(col.hashCode(), pool.size())) % pool.size());
      }
    }
    String up = col.toUpperCase(Locale.ROOT);
    return switch (type) {
      case Types.DATE -> java.sql.Date.valueOf(LocalDate.of(2026, 1, 1).plusDays(i * 3L));
      case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE ->
          java.sql.Timestamp.valueOf(LocalDate.of(2026, 1, 1).plusDays(i * 3L).atTime(9, i % 60));
      case Types.NUMERIC,
          Types.DECIMAL,
          Types.INTEGER,
          Types.BIGINT,
          Types.SMALLINT,
          Types.TINYINT,
          Types.DOUBLE,
          Types.FLOAT,
          Types.REAL ->
          BigDecimal.valueOf(size > 0 && size <= 2 ? i % 10 : (long) (i % 7 + 1) * 1000 + i);
      case Types.CHAR, Types.VARCHAR, Types.NVARCHAR, Types.NCHAR, Types.LONGVARCHAR, Types.CLOB ->
          text(up, size, i);
      default -> null;
    };
  }

  private static String text(String col, int size, int i) {
    if (size >= 8 && col.matches(".*(_DT|_YMD|DATE|_DAY|_YMD8)$")) {
      return LocalDate.of(2026, 1, 1).plusDays(i * 3L).toString().replace("-", "");
    }
    if (size == 1) {
      return i % 3 == 2 ? "N" : "Y";
    }
    if (size == 2) {
      return "0" + (i % 3 + 1);
    }
    String s =
        col.replaceAll("[^A-Z]", "")
                .substring(0, Math.min(2, col.replaceAll("[^A-Z]", "").length()))
            + (1000 + i);
    return size > 0 && s.length() > size ? s.substring(s.length() - size) : s;
  }

  /** 같은 이름 컬럼(없으면 끝 두 낱말이 같은 컬럼, 예 FROM_ACCT_NO ↔ ACCT_NO)에 든 값. */
  private List<Object> existing(Connection c, String col, int max, String skipTable) {
    String up = col.toUpperCase(Locale.ROOT);
    List<Object> out = new ArrayList<>();
    for (String pass : List.of("exact", "suffix")) {
      for (var t : tableColumns.entrySet()) {
        if (t.getKey().equals(skipTable)) {
          continue; // 같은 테이블(자기 키)에서 빌리면 키가 겹친다
        }
        for (String name : t.getValue()) {
          boolean hit =
              pass.equals("exact")
                  ? name.equalsIgnoreCase(up)
                  : !name.equalsIgnoreCase(up) && sameTail(name, up);
          if (!hit) {
            continue;
          }
          try (Statement st = c.createStatement();
              ResultSet rs =
                  st.executeQuery(
                      "SELECT DISTINCT \""
                          + name
                          + "\" FROM \""
                          + t.getKey()
                          + "\" WHERE \""
                          + name
                          + "\" IS NOT NULL ORDER BY 1 FETCH FIRST "
                          + max
                          + " ROWS ONLY")) {
            while (rs.next()) {
              out.add(rs.getObject(1));
            }
          } catch (SQLException ignored) {
            // 없는 테이블 등
          }
        }
      }
      if (!out.isEmpty()) {
        return out;
      }
    }
    return out;
  }

  private static boolean sameTail(String a, String b) {
    String[] x = a.toUpperCase(Locale.ROOT).split("_");
    String[] y = b.toUpperCase(Locale.ROOT).split("_");
    return x.length >= 2
        && y.length >= 2
        && x[x.length - 1].equals(y[y.length - 1])
        && x[x.length - 2].equals(y[y.length - 2]);
  }

  // ── 바인드 값 ────────────────────────────────────────────────────────

  /** 자리표시마다 회차별 값 후보. */
  private Map<String, List<Object>> values(Connection c, String sql) {
    Map<String, List<Object>> out = new TreeMap<>();
    Matcher d = TO_DATE.matcher(sql);
    while (d.find()) {
      String op = d.group(1) == null ? "" : d.group(1);
      String fmt = d.group(3).toUpperCase(Locale.ROOT);
      String lo = fmt.startsWith("YYYY-MM-DD") ? "1900-01-01" : "19000101";
      String hi = fmt.startsWith("YYYY-MM-DD") ? "2999-12-31" : "29991231";
      String mid = fmt.startsWith("YYYY-MM-DD") ? "2026-02-01" : "20260201";
      out.putIfAbsent(d.group(2), op.startsWith("<") ? List.of(hi, mid) : List.of(lo, mid));
    }
    Matcher b = COL_BEFORE.matcher(sql);
    while (b.find()) {
      pool(c, out, b.group(3), b.group(1), b.group(2).toUpperCase(Locale.ROOT).contains("LIKE"));
    }
    Matcher a = COL_AFTER.matcher(sql);
    while (a.find()) {
      pool(c, out, a.group(1), a.group(2), false);
    }
    for (String n : names(sql)) {
      out.putIfAbsent(n, List.of("1", "2")); // 숫자·문자 어느 쪽에도 들어가는 값
    }
    return out;
  }

  private void pool(
      Connection c, Map<String, List<Object>> out, String p, String col, boolean like) {
    if (out.containsKey(p) || WORD.matcher(col).matches() && isKeyword(col)) {
      return;
    }
    List<Object> vs = existing(c, col, 8, null);
    if (vs.isEmpty()) {
      return;
    }
    if (like) {
      vs = vs.stream().map(v -> (Object) (v + "%")).toList();
    }
    out.put(p, vs);
  }

  private static boolean isKeyword(String w) {
    return Set.of("AND", "OR", "NOT", "WHERE", "ON", "THEN", "WHEN", "ELSE", "SET", "SELECT")
        .contains(w.toUpperCase(Locale.ROOT));
  }

  /** {@code :pN} 이름(나온 순서, 따옴표 밖). */
  static Set<String> names(String sql) {
    Set<String> out = new LinkedHashSet<>();
    Matcher m = PLACEHOLDER.matcher(unquoted(sql));
    while (m.find()) {
      out.add(m.group(1));
    }
    return out;
  }

  /** 따옴표 안을 빈칸으로(길이는 그대로). */
  static String unquoted(String sql) {
    StringBuilder sb = new StringBuilder(sql);
    boolean q = false;
    for (int i = 0; i < sb.length(); i++) {
      if (sb.charAt(i) == '\'') {
        q = !q;
      } else if (q) {
        sb.setCharAt(i, ' ');
      }
    }
    return sb.toString();
  }

  private static String describe(Map<String, Object> bind) {
    List<String> parts = new ArrayList<>();
    bind.forEach((k, v) -> parts.add(":" + k + "=" + v));
    String s = String.join(" ", parts);
    return s.isEmpty() ? "" : "(" + (s.length() > 120 ? s.substring(0, 120) + "…" : s) + ")";
  }

  // ── 실행·비교 ───────────────────────────────────────────────────────

  static boolean isWrite(String sql) {
    String s = sql.stripLeading().toUpperCase(Locale.ROOT);
    return Stream.of("INSERT", "UPDATE", "DELETE", "MERGE").anyMatch(s::startsWith);
  }

  /** 바깥(괄호 깊이 0) ORDER BY 가 있나. */
  static boolean orderedTop(String sql) {
    String s = unquoted(sql).toUpperCase(Locale.ROOT);
    int depth = 0;
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == '(') {
        depth++;
      } else if (ch == ')') {
        depth--;
      } else if (depth == 0
          && s.startsWith("ORDER", i)
          && s.substring(i).matches("(?s)ORDER\\s+BY.*")) {
        return true;
      }
    }
    return false;
  }

  private record Outcome(long rows, List<String> lines, List<String> dump) {

    String diff(Outcome o, boolean ordered) {
      if (rows != o.rows && dump != null) {
        return "바뀐 행 수 " + rows + " ↔ " + o.rows;
      }
      List<String> x = dump != null ? dump : lines;
      List<String> y = o.dump != null ? o.dump : o.lines;
      if (dump == null && !ordered) {
        x = sorted(x);
        y = sorted(y);
      }
      if (x.equals(y)) {
        return null;
      }
      if (x.size() != y.size()) {
        return (dump != null ? "변경 뒤 테이블 행 " : "결과 행 ") + x.size() + " ↔ " + y.size();
      }
      return firstDiff(x, y, ordered);
    }

    private static String firstDiff(List<String> x, List<String> y, boolean ordered) {
      for (int i = 0; i < x.size(); i++) {
        if (!x.get(i).equals(y.get(i))) {
          if (ordered && sorted(x).equals(sorted(y))) {
            return "행은 같고 순서가 다르다(" + (i + 1) + "번째)";
          }
          return (i + 1) + "번째 행 [" + cut(x.get(i)) + "] ↔ [" + cut(y.get(i)) + "]";
        }
      }
      return "다름";
    }

    private static List<String> sorted(List<String> l) {
      List<String> s = new ArrayList<>(l);
      Collections.sort(s);
      return s;
    }

    private static String cut(String s) {
      return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }
  }

  private Outcome run(Connection c, String sql, Map<String, Object> bind, boolean write)
      throws SQLException {
    List<String> order = new ArrayList<>();
    String jdbc = toJdbc(sql, order);
    var save = c.setSavepoint();
    try (PreparedStatement ps = c.prepareStatement(jdbc)) {
      for (int i = 0; i < order.size(); i++) {
        ps.setObject(i + 1, bind.get(order.get(i)));
      }
      if (write) {
        long n = ps.executeLargeUpdate();
        return new Outcome(n, List.of(), dump(c, sql));
      }
      List<String> lines = new ArrayList<>();
      try (ResultSet rs = ps.executeQuery()) {
        ResultSetMetaData md = rs.getMetaData();
        while (rs.next()) {
          List<String> row = new ArrayList<>();
          for (int k = 1; k <= md.getColumnCount(); k++) {
            row.add(norm(rs.getObject(k)));
          }
          lines.add(String.join(" | ", row));
        }
      }
      return new Outcome(lines.size(), lines, null);
    } finally {
      c.rollback(save);
    }
  }

  /** {@code :pN} → {@code ?}(따옴표 밖), 자리 순서의 이름을 {@code order} 에. */
  static String toJdbc(String sql, List<String> order) {
    String masked = unquoted(sql);
    StringBuilder out = new StringBuilder();
    Matcher m = PLACEHOLDER.matcher(masked);
    int pos = 0;
    while (m.find()) {
      out.append(sql, pos, m.start()).append('?');
      order.add(m.group(1));
      pos = m.end();
    }
    return out.append(sql.substring(pos)).toString().strip().replaceAll(";\\s*$", "");
  }

  /** 변경문이 언급한 테이블의 내용(정렬). */
  private List<String> dump(Connection c, String sql) throws SQLException {
    Set<String> words = new LinkedHashSet<>();
    Matcher w = WORD.matcher(unquoted(sql).toUpperCase(Locale.ROOT));
    while (w.find()) {
      words.add(w.group());
    }
    List<String> out = new ArrayList<>();
    for (String t : tableColumns.keySet()) {
      if (!words.contains(t.toUpperCase(Locale.ROOT))) {
        continue;
      }
      try (Statement st = c.createStatement();
          ResultSet rs = st.executeQuery("SELECT * FROM \"" + t + "\"")) {
        int n = rs.getMetaData().getColumnCount();
        while (rs.next()) {
          List<String> row = new ArrayList<>();
          for (int k = 1; k <= n; k++) {
            row.add(norm(rs.getObject(k)));
          }
          out.add(t + ": " + String.join(" | ", row));
        }
      }
    }
    Collections.sort(out);
    return out;
  }

  private static String norm(Object v) {
    if (v == null) {
      return "NULL";
    }
    if (v instanceof BigDecimal d) {
      return d.signum() == 0 ? "0" : d.stripTrailingZeros().toPlainString();
    }
    if (v instanceof Number n) {
      return new BigDecimal(n.toString()).stripTrailingZeros().toPlainString();
    }
    return v.toString();
  }

  private static String oneLine(SQLException e) {
    String m = String.valueOf(e.getMessage()).lines().findFirst().orElse("");
    return m.length() > 160 ? m.substring(0, 160) + "…" : m;
  }
}
