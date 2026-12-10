package io.github.drsmin.sysmri.core.tuning;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * DDL 에서 읽은 테이블·인덱스(D-103, 선택 입력 {@code --ddl}). 정적 규칙은 "인덱스를 못 탈 수 있다" 까지만 말한다 — DDL 이 붙으면 조건 컬럼에
 * 실제로 인덱스가 있는지를 본다. 파서가 아니라 문장 단위 정규식이라 Oracle·MySQL·PostgreSQL·H2 DDL 과 덤프(스키마 이름·따옴표·저장 옵션)에 견딘다.
 * 읽는 것:
 *
 * <ul>
 *   <li>{@code CREATE TABLE t (col …, [CONSTRAINT x] PRIMARY KEY (a, b), UNIQUE (…), KEY|INDEX ix
 *       (…))} — 컬럼 정의 뒤 {@code PRIMARY KEY}·{@code UNIQUE} 도
 *   <li>{@code CREATE [UNIQUE|BITMAP] INDEX ix ON t (a, UPPER(b) DESC, …)} — 식은 함수 기반으로 남긴다
 *   <li>{@code ALTER TABLE t ADD [CONSTRAINT x] PRIMARY KEY|UNIQUE (…)}·{@code ADD INDEX ix (…)}
 * </ul>
 *
 * @param source 읽은 파일
 * @param tables 테이블 이름(대문자, 스키마 뗌) → 테이블
 */
public record SqlSchema(List<String> source, Map<String, Table> tables) {

  public SqlSchema {
    source = List.copyOf(source);
    tables = Map.copyOf(new TreeMap<>(tables));
  }

  /**
   * 테이블 하나.
   *
   * @param name 이름(대문자)
   * @param columns 컬럼(정의 순, 대문자). {@code CREATE INDEX} 로만 알게 된 테이블은 비었다
   * @param indexes 인덱스(정의 순)
   * @param where 처음 나온 파일:줄
   */
  public record Table(String name, List<String> columns, List<Index> indexes, String where) {
    public Table {
      columns = List.copyOf(columns);
      indexes = List.copyOf(indexes);
    }

    /** 컬럼 정의를 읽었나(CREATE TABLE 이 있었나). */
    public boolean defined() {
      return !columns.isEmpty();
    }
  }

  /**
   * 인덱스 하나.
   *
   * @param name 이름(이름 없는 PK·UNIQUE 는 {@code PK}·{@code UK})
   * @param columns 키 컬럼(순서대로, 대문자). 식이면 식 그대로(예 {@code UPPER(NM)})
   * @param kind PK·UNIQUE·INDEX
   * @param where 파일:줄
   */
  public record Index(String name, List<String> columns, String kind, String where) {
    public Index {
      columns = List.copyOf(columns);
    }

    /** {@code IX_A(A, B)}. */
    public String label() {
      return name + "(" + String.join(", ", columns) + ")";
    }

    /** {@code col} 이 몇 번째 키인가(1부터, 없으면 0). */
    public int position(String col) {
      return columns.indexOf(col) + 1;
    }
  }

  private static final String NAME = "(?:\"[^\"]+\"|`[^`]+`|\\[[^\\]]+\\]|[A-Za-z_][\\w$#]*)";
  private static final String QNAME = NAME + "(?:\\s*\\.\\s*" + NAME + ")*";
  private static final Pattern CREATE_TABLE =
      Pattern.compile(
          "(?is)^CREATE\\s+(?:OR\\s+REPLACE\\s+)?(?:(?:GLOBAL\\s+|LOCAL\\s+)?TEMP(?:ORARY)?\\s+|UNLOGGED\\s+|MEMORY\\s+|CACHED\\s+)?TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?("
              + QNAME
              + ")\\s*\\(");
  private static final Pattern CREATE_INDEX =
      Pattern.compile(
          "(?is)^CREATE\\s+(?:OR\\s+REPLACE\\s+)?(UNIQUE\\s+|BITMAP\\s+|FULLTEXT\\s+|SPATIAL\\s+)?INDEX\\s+(?:CONCURRENTLY\\s+)?(?:IF\\s+NOT\\s+EXISTS\\s+)?("
              + QNAME
              + ")\\s+ON\\s+(?:ONLY\\s+)?("
              + QNAME
              + ")\\s*(?:USING\\s+\\w+\\s*)?\\(");
  private static final Pattern ALTER_ADD =
      Pattern.compile(
          "(?is)^ALTER\\s+TABLE\\s+(?:ONLY\\s+)?(?:IF\\s+EXISTS\\s+)?("
              + QNAME
              + ")\\s+ADD\\s+(.*)$");
  private static final Pattern KEY_DEF =
      Pattern.compile(
          "(?is)^(?:CONSTRAINT\\s+("
              + NAME
              + ")\\s+)?(PRIMARY\\s+KEY|UNIQUE(?:\\s+(?:KEY|INDEX))?|(?:FULLTEXT\\s+|SPATIAL\\s+)?(?:KEY|INDEX))\\s*("
              + NAME
              + ")?\\s*(?:USING\\s+\\w+\\s*)?\\(");
  private static final Pattern INLINE_PK = Pattern.compile("(?i)\\bPRIMARY\\s+KEY\\b");
  private static final Pattern INLINE_UK = Pattern.compile("(?i)\\bUNIQUE\\b");
  private static final Pattern NOT_COLUMN =
      Pattern.compile("(?i)^(?:CONSTRAINT|FOREIGN|CHECK|EXCLUDE|PERIOD|LIKE|FULLTEXT|SPATIAL)\\b");
  private static final Pattern SORT =
      Pattern.compile("(?i)\\s+(?:ASC|DESC|NULLS\\s+(?:FIRST|LAST))\\b.*$");
  private static final Pattern PREFIX_LEN = Pattern.compile("^(\\S+)\\s*\\(\\s*\\d+\\s*\\)$");

  /** 없음. */
  public static SqlSchema none() {
    return new SqlSchema(List.of(), Map.of());
  }

  public boolean isEmpty() {
    return tables.isEmpty();
  }

  /** 테이블(대문자·스키마 뗀 이름). 없으면 null. */
  public Table table(String name) {
    return tables.get(bare(name));
  }

  /** 인덱스 수(PK 포함). */
  public int indexCount() {
    return tables.values().stream().mapToInt(t -> t.indexes().size()).sum();
  }

  /** 파일·폴더(안의 *.sql·*.ddl)를 읽어 합친다. */
  public static SqlSchema load(List<Path> paths) {
    List<String> src = new ArrayList<>();
    Builder b = new Builder();
    for (Path p : paths) {
      for (Path f : files(p)) {
        String text;
        try {
          text = Files.readString(f, StandardCharsets.UTF_8);
        } catch (IOException e) {
          throw new UncheckedIOException("DDL 파일을 못 읽었다: " + f, e);
        }
        b.read(text, f.getFileName().toString());
        src.add(f.getFileName().toString());
      }
    }
    return b.build(src);
  }

  private static List<Path> files(Path p) {
    if (!Files.isDirectory(p)) {
      return List.of(p);
    }
    try (Stream<Path> s = Files.walk(p)) {
      return s.filter(Files::isRegularFile)
          .filter(
              f -> f.getFileName().toString().toLowerCase(Locale.ROOT).matches(".*\\.(sql|ddl)"))
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException("DDL 폴더를 못 읽었다: " + p, e);
    }
  }

  /** 글 하나(테스트용). */
  public static SqlSchema parse(String text, String name) {
    Builder b = new Builder();
    b.read(text, name);
    return b.build(List.of(name));
  }

  /** 따옴표·스키마를 떼고 대문자로. */
  static String bare(String qname) {
    String s = qname.trim();
    int dot = lastDot(s);
    if (dot >= 0) {
      s = s.substring(dot + 1).trim();
    }
    if (s.length() >= 2 && (s.charAt(0) == '"' || s.charAt(0) == '`' || s.charAt(0) == '[')) {
      s = s.substring(1, s.length() - 1);
    }
    return s.toUpperCase(Locale.ROOT);
  }

  private static int lastDot(String s) {
    boolean quoted = false;
    for (int i = s.length() - 1; i >= 0; i--) {
      char c = s.charAt(i);
      if (c == '"' || c == '`' || c == ']' || c == '[') {
        quoted = !quoted;
      } else if (c == '.' && !quoted) {
        return i;
      }
    }
    return -1;
  }

  /** 테이블·인덱스를 모은다(같은 테이블이 여러 파일에 나오면 합친다). */
  private static final class Builder {
    final Map<String, List<String>> columns = new LinkedHashMap<>();
    final Map<String, List<Index>> indexes = new LinkedHashMap<>();
    final Map<String, String> where = new LinkedHashMap<>();

    void read(String text, String file) {
      for (Statement s : statements(text)) {
        String at = file + ":" + s.line();
        Matcher m = CREATE_TABLE.matcher(s.text());
        if (m.find()) {
          table(bare(m.group(1)), body(s.text(), m.end() - 1), at);
          continue;
        }
        m = CREATE_INDEX.matcher(s.text());
        if (m.find()) {
          String kind =
              m.group(1) != null && m.group(1).trim().equalsIgnoreCase("UNIQUE")
                  ? "UNIQUE"
                  : "INDEX";
          add(
              bare(m.group(3)),
              new Index(bare(m.group(2)), keys(body(s.text(), m.end() - 1)), kind, at),
              at);
          continue;
        }
        m = ALTER_ADD.matcher(s.text());
        if (m.find()) {
          String t = bare(m.group(1));
          Index ix = keyDef(m.group(2).trim(), t, at);
          if (ix != null) {
            add(t, ix, at);
          }
        }
      }
    }

    private void table(String t, String body, String at) {
      List<String> cols = columns.computeIfAbsent(t, k -> new ArrayList<>());
      where.putIfAbsent(t, at);
      indexes.computeIfAbsent(t, k -> new ArrayList<>());
      for (String part : split(body)) {
        String p = part.trim();
        if (p.isEmpty()) {
          continue;
        }
        Index ix = keyDef(p, t, at);
        if (ix != null) {
          add(t, ix, at);
          continue;
        }
        if (NOT_COLUMN.matcher(p).find()) {
          continue;
        }
        Matcher n = Pattern.compile("^(" + NAME + ")").matcher(p);
        if (!n.find()) {
          continue;
        }
        String col = bare(n.group(1));
        if (!cols.contains(col)) {
          cols.add(col);
        }
        String rest = p.substring(n.end());
        if (INLINE_PK.matcher(rest).find()) {
          add(t, new Index("PK", List.of(col), "PK", at), at);
        } else if (INLINE_UK.matcher(rest).find()) {
          add(t, new Index("UK", List.of(col), "UNIQUE", at), at);
        }
      }
    }

    /**
     * {@code [CONSTRAINT x] PRIMARY KEY (…)}·{@code UNIQUE (…)}·{@code KEY ix (…)}. 아니면
     * null(FOREIGN KEY 등).
     */
    private static Index keyDef(String p, String table, String at) {
      Matcher k = KEY_DEF.matcher(p);
      if (!k.find()) {
        return null;
      }
      String what = k.group(2).toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
      String kind =
          what.startsWith("PRIMARY") ? "PK" : what.startsWith("UNIQUE") ? "UNIQUE" : "INDEX";
      if (kind.equals("INDEX") && (what.startsWith("FULLTEXT") || what.startsWith("SPATIAL"))) {
        return null; // B-tree 범위 스캔에 쓰지 못한다
      }
      String name =
          k.group(1) != null
              ? bare(k.group(1))
              : k.group(3) != null
                  ? bare(k.group(3))
                  : kind.equals("PK") ? "PK_" + table : kind.equals("UNIQUE") ? "UK" : "IX";
      return new Index(name, keys(body(p, k.end() - 1)), kind, at);
    }

    private void add(String t, Index ix, String at) {
      where.putIfAbsent(t, at);
      columns.computeIfAbsent(t, k -> new ArrayList<>());
      List<Index> list = indexes.computeIfAbsent(t, k -> new ArrayList<>());
      boolean same =
          list.stream()
              .anyMatch(x -> x.columns().equals(ix.columns()) && x.name().equals(ix.name()));
      if (!same && !ix.columns().isEmpty()) {
        list.add(ix);
      }
    }

    SqlSchema build(List<String> src) {
      Map<String, Table> out = new LinkedHashMap<>();
      Set<String> names = new LinkedHashSet<>(where.keySet());
      for (String t : names) {
        out.put(
            t,
            new Table(
                t,
                columns.getOrDefault(t, List.of()),
                indexes.getOrDefault(t, List.of()),
                where.get(t)));
      }
      return new SqlSchema(src, out);
    }
  }

  /** 키 목록 {@code a, UPPER(b) DESC, c(10)} → [A, UPPER(B), C]. */
  static List<String> keys(String body) {
    List<String> out = new ArrayList<>();
    for (String part : split(body)) {
      String p = SORT.matcher(part.trim()).replaceAll("").trim();
      Matcher len = PREFIX_LEN.matcher(p);
      if (len.matches()) {
        p = len.group(1); // MySQL 앞 길이 인덱스 col(10)
      }
      if (p.isEmpty()) {
        continue;
      }
      if (p.matches("(?s)" + NAME)) {
        out.add(bare(p));
      } else {
        out.add(p.replaceAll("[\"`]", "").replaceAll("\\s+", "").toUpperCase(Locale.ROOT));
      }
    }
    return out;
  }

  /** {@code open} 의 여는 괄호에서 맞는 닫는 괄호까지의 안쪽. */
  static String body(String s, int open) {
    int close = SqlShape.close(s, open);
    return s.substring(open + 1, Math.min(close, s.length()));
  }

  /** 깊이 0 의 쉼표로 나눈다(문자열·괄호 안 쉼표는 그대로). */
  static List<String> split(String s) {
    List<String> out = new ArrayList<>();
    int depth = 0;
    boolean quote = false;
    int from = 0;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\'') {
        quote = !quote;
      } else if (!quote && c == '(') {
        depth++;
      } else if (!quote && c == ')') {
        depth--;
      } else if (!quote && depth == 0 && c == ',') {
        out.add(s.substring(from, i));
        from = i + 1;
      }
    }
    out.add(s.substring(from));
    return out;
  }

  /** 문장 하나(주석 뺀 본문·시작 줄). */
  record Statement(String text, int line) {}

  /**
   * 문장 나누기: {@code ;} 와 줄 하나뿐인 {@code /}(Oracle SQL*Plus)·{@code GO}. 주석·문자열·{@code $$ … $$}
   * 본문(H2·PostgreSQL 함수) 안은 건너뛴다.
   */
  static List<Statement> statements(String text) {
    return new Splitter(text).run();
  }

  /** 문장 나누는 중(위치·줄·지금 문장). */
  private static final class Splitter {
    final String text;
    final List<Statement> out = new ArrayList<>();
    final StringBuilder cur = new StringBuilder();
    int line = 1;
    int start = -1;
    int i;

    Splitter(String text) {
      this.text = text;
    }

    List<Statement> run() {
      while (i < text.length()) {
        step(text.charAt(i));
      }
      end();
      return out;
    }

    private void step(char c) {
      if (c == '\n') {
        newline();
      } else if (text.startsWith("--", i)) {
        int e = text.indexOf('\n', i);
        i = e < 0 ? text.length() : e;
      } else if (text.startsWith("/*", i)) {
        take(close("*/"), " ");
      } else if (text.startsWith("$$", i)) {
        take(close("$$"), " $$ ");
      } else if (c == '\'') {
        take(endOfString(), null);
      } else if (c == ';') {
        end();
        i++;
      } else {
        if (start < 0 && !Character.isWhitespace(c)) {
          start = line;
        }
        cur.append(c);
        i++;
      }
    }

    /** 줄 끝: 줄 하나뿐인 {@code /}·{@code GO} 면 문장 끝. */
    private void newline() {
      line++;
      int nl = cur.lastIndexOf("\n");
      String last = cur.substring(nl + 1).trim();
      if (last.equals("/") || last.equalsIgnoreCase("GO")) {
        cur.setLength(nl + 1);
        end();
      } else {
        cur.append('\n');
      }
      i++;
    }

    /** {@code i} 부터 {@code to} 앞까지를 건너뛴다: {@code put} 이 null 이면 그대로 넣고, 아니면 대신 넣는다. */
    private void take(int to, String put) {
      line += count(text, i, to);
      if (put == null) {
        cur.append(text, i, to);
      } else {
        cur.append(put);
      }
      i = to;
    }

    private int close(String token) {
      int e = text.indexOf(token, i + 2);
      return e < 0 ? text.length() : e + token.length();
    }

    private int endOfString() {
      int j = i + 1;
      while (j < text.length()) {
        if (text.startsWith("\'\'", j)) {
          j += 2;
        } else if (text.charAt(j) == '\'') {
          return j + 1;
        } else {
          j++;
        }
      }
      return j;
    }

    private void end() {
      flush(out, cur, start);
      start = -1;
    }
  }

  private static int count(String s, int from, int to) {
    int k = 0;
    for (int i = from; i < to; i++) {
      if (s.charAt(i) == '\n') {
        k++;
      }
    }
    return k;
  }

  private static void flush(List<Statement> out, StringBuilder cur, int start) {
    String t = cur.toString().trim();
    if (!t.isEmpty()) {
      out.add(new Statement(t.replaceAll("\\s+", " "), Math.max(1, start)));
    }
    cur.setLength(0);
  }
}
