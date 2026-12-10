package io.github.drsmin.sysmri.core.privacy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DDL 의 컬럼 타입·주석(D-120). {@code CREATE TABLE} 의 컬럼 정의(타입·MySQL 인라인 {@code COMMENT})와 {@code COMMENT
 * ON COLUMN} 을 읽는다. 언어 플러그인은 원문 DDL 을 이것으로 읽어 TABLE 노드 속성 {@code table.columns}·{@code
 * table.comments} 로 싣고, {@code sysmri privacy --ddl} 은 원문 밖 DDL 파일을 같은 모양으로 더한다.
 */
public final class PiiDdl {

  /** TABLE 노드 속성: {@code 컬럼 타입;…}. */
  public static final String COLUMNS = "table.columns";

  /** TABLE 노드 속성: {@code 컬럼=주석;…}. */
  public static final String COMMENTS = "table.comments";

  private static final Pattern CREATE =
      Pattern.compile(
          "(?i)\\bCREATE\\s+(?:GLOBAL\\s+TEMPORARY\\s+)?TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([\"`\\w$#]+(?:\\.[\"`\\w$#]+)?)\\s*\\(");
  private static final Pattern COMMENT_ON =
      Pattern.compile(
          "(?i)\\bCOMMENT\\s+ON\\s+COLUMN\\s+([\"`\\w$#]+(?:\\.[\"`\\w$#]+){1,2})\\s+IS\\s+'((?:[^']|'')*)'");
  private static final Pattern COLUMN_DEF =
      Pattern.compile(
          "^\\s*[\"`]?([A-Za-z_][\\w$#]*)[\"`]?\\s+([A-Za-z][\\w ]*?(?:\\([^)]*\\))?)(?=\\s|$)");
  private static final Pattern INLINE_COMMENT =
      Pattern.compile("(?i)\\bCOMMENT\\s+'((?:[^']|'')*)'");
  private static final Pattern NOT_COLUMN =
      Pattern.compile(
          "(?i)^(?:CONSTRAINT|PRIMARY|FOREIGN|UNIQUE|KEY|INDEX|CHECK|FULLTEXT|SPATIAL)$");
  private static final Pattern LINE_COMMENTS =
      Pattern.compile("--[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);
  private static final Pattern LENGTH = Pattern.compile("\\(\\s*(\\d+)");

  /** 컬럼 하나: 타입(모르면 빈 문자열)·주석(없으면 빈 문자열). */
  public record Column(String type, String comment) {

    /** 타입의 길이(문자 길이·자릿수, 모르면 -1). */
    public int length() {
      Matcher m = LENGTH.matcher(type);
      return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }
  }

  private PiiDdl() {}

  /** DDL 글 → 테이블(대문자, 스키마 뗌) → 컬럼(대문자) → 타입·주석. */
  public static Map<String, Map<String, Column>> parse(String text) {
    String t = LINE_COMMENTS.matcher(text).replaceAll(" ");
    Map<String, Map<String, Column>> out = new TreeMap<>();
    Matcher m = CREATE.matcher(t);
    while (m.find()) {
      int close = close(t, m.end() - 1);
      if (close < 0) {
        continue;
      }
      Map<String, Column> cols = out.computeIfAbsent(table(m.group(1)), k -> new LinkedHashMap<>());
      for (String def : PiiSql.split(t.substring(m.end(), close))) {
        Matcher c = COLUMN_DEF.matcher(def);
        if (!c.find() || NOT_COLUMN.matcher(c.group(1)).matches()) {
          continue;
        }
        Matcher cm = INLINE_COMMENT.matcher(def);
        cols.put(
            c.group(1).toUpperCase(Locale.ROOT),
            new Column(
                c.group(2).trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT),
                cm.find() ? cm.group(1).replace("''", "'") : ""));
      }
    }
    Matcher c = COMMENT_ON.matcher(t);
    while (c.find()) {
      String[] parts = c.group(1).replace("\"", "").replace("`", "").split("\\.");
      String table = parts[parts.length - 2].toUpperCase(Locale.ROOT);
      String col = parts[parts.length - 1].toUpperCase(Locale.ROOT);
      Map<String, Column> cols = out.computeIfAbsent(table, k -> new LinkedHashMap<>());
      Column old = cols.get(col);
      cols.put(col, new Column(old == null ? "" : old.type(), c.group(2).replace("''", "'")));
    }
    return out;
  }

  /** 파일들(원문 밖 DDL)을 읽어 합친다. */
  public static Map<String, Map<String, Column>> load(List<Path> files) {
    Map<String, Map<String, Column>> out = new TreeMap<>();
    for (Path p : files) {
      try {
        merge(out, parse(Files.readString(p, StandardCharsets.UTF_8)));
      } catch (IOException e) {
        throw new UncheckedIOException("DDL 을 읽지 못했다: " + p, e);
      }
    }
    return out;
  }

  /** 앞 지도에 뒤 지도를 합친다(타입·주석은 빈 쪽만 채운다). */
  public static void merge(
      Map<String, Map<String, Column>> into, Map<String, Map<String, Column>> more) {
    more.forEach(
        (t, cols) -> {
          Map<String, Column> to = into.computeIfAbsent(t, k -> new LinkedHashMap<>());
          cols.forEach(
              (c, v) ->
                  to.merge(
                      c,
                      v,
                      (a, b) ->
                          new Column(
                              a.type().isEmpty() ? b.type() : a.type(),
                              a.comment().isEmpty() ? b.comment() : a.comment())));
        });
  }

  /** 테이블 하나의 컬럼 → TABLE 노드 속성 두 개(비면 빈 지도). */
  public static Map<String, String> attributes(Map<String, Column> cols) {
    Map<String, String> a = new LinkedHashMap<>();
    if (cols == null || cols.isEmpty()) {
      return a;
    }
    StringBuilder types = new StringBuilder();
    StringBuilder comments = new StringBuilder();
    cols.forEach(
        (c, v) -> {
          if (!v.type().isEmpty()) {
            types.append(types.isEmpty() ? "" : ";").append(c).append(' ').append(v.type());
          }
          if (!v.comment().isEmpty()) {
            comments
                .append(comments.isEmpty() ? "" : ";")
                .append(c)
                .append('=')
                .append(v.comment().replace(';', ',').replace('\n', ' '));
          }
        });
    if (!types.isEmpty()) {
      a.put(COLUMNS, types.toString());
    }
    if (!comments.isEmpty()) {
      a.put(COMMENTS, comments.toString());
    }
    return a;
  }

  /** TABLE 노드 속성 → 컬럼(속성이 없으면 빈 지도). */
  public static Map<String, Column> fromAttributes(Map<String, String> attrs) {
    Map<String, Column> out = new LinkedHashMap<>();
    String types = attrs.get(COLUMNS);
    if (types != null) {
      for (String one : types.split(";")) {
        int sp = one.indexOf(' ');
        if (sp > 0) {
          out.put(one.substring(0, sp), new Column(one.substring(sp + 1), ""));
        }
      }
    }
    String comments = attrs.get(COMMENTS);
    if (comments != null) {
      for (String one : comments.split(";")) {
        int eq = one.indexOf('=');
        if (eq > 0) {
          String c = one.substring(0, eq);
          Column old = out.get(c);
          out.put(c, new Column(old == null ? "" : old.type(), one.substring(eq + 1)));
        }
      }
    }
    return out;
  }

  /** 테이블 이름 → 지도 키(스키마 뗌, 대문자). */
  public static String table(String name) {
    String n = name.replace("\"", "").replace("`", "");
    return n.substring(n.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
  }

  private static int close(String s, int open) {
    int depth = 0;
    for (int i = open; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\'') {
        int e = s.indexOf('\'', i + 1);
        i = e < 0 ? s.length() : e;
      } else if (c == '(') {
        depth++;
      } else if (c == ')' && --depth == 0) {
        return i;
      }
    }
    return -1;
  }
}
