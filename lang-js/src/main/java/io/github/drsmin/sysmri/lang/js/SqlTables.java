package io.github.drsmin.sysmri.lang.js;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.merge.Merge;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.util.TablesNamesFinder;

/**
 * SQL 한 문장 → 읽는·쓰는 테이블(D-017). lang-java·lang-python 의 같은 이름 클래스 사본이다(D-107·D-111: 플러그인끼리는 서로를 모른다
 * — 공용 모듈로 뺀다). JSqlParser 로 풀고, 못 풀면(벤더 문법·잘린 동적 SQL) 키워드 정규식으로 물러선다 — 그 경우 QUERY 에 {@code
 * sql.parser=regex} 가 붙는다. 가상 테이블 {@code DUAL} 은 테이블이 아니고, 시퀀스({@code X.NEXTVAL})는 컬럼 참조라 잡히지 않는다.
 * DDL 에 시퀀스로 선언된 이름은 link 단계에서 한 번 더 거른다.
 */
final class SqlTables {

  /** 테이블로 치지 않는 이름. */
  private static final Set<String> PSEUDO = Set.of("DUAL", "SYSIBM.SYSDUMMY1");

  private static final String NAME = "([A-Za-z_][\\w$#]*(?:\\.[A-Za-z_][\\w$#]*)?)";
  private static final Pattern WRITE_FALLBACK =
      Pattern.compile(
          "\\b(?:INSERT\\s+INTO|UPDATE|DELETE\\s+FROM|DELETE|MERGE\\s+INTO)\\s+" + NAME,
          Pattern.CASE_INSENSITIVE);
  private static final Pattern READ_FALLBACK =
      Pattern.compile("\\b(?:FROM|JOIN|USING)\\s+" + NAME, Pattern.CASE_INSENSITIVE);
  private static final Pattern FIRST_WORD = Pattern.compile("^\\s*\\(?\\s*([A-Za-z]+)");

  private SqlTables() {}

  /**
   * 해석 결과.
   *
   * @param type 문장 종류(SELECT·INSERT·…·OTHER)
   * @param reads 읽는 테이블(대문자, 원문 순)
   * @param writes 쓰는 테이블(대문자)
   * @param parser {@code jsqlparser} 또는 {@code regex}
   * @param columns 테이블 → 쓰인 컬럼(대문자, 정렬). {@code *} 는 전체. 정규식 해석이면 비어 있다(= 모름)
   */
  record Analysis(
      String type,
      List<String> reads,
      List<String> writes,
      String parser,
      Map<String, Set<String>> columns) {

    /** 그 테이블의 컬럼을 쉼표로. 모르면 null. */
    String columnsOf(String table) {
      Set<String> c = columns.get(table);
      return c == null || c.isEmpty() ? null : String.join(",", c);
    }
  }

  /** 컬럼처럼 보이지만 컬럼이 아닌 이름(Oracle 의사 컬럼·함수). */
  private static final Set<String> PSEUDO_COLUMNS =
      Set.of(
          "SYSDATE",
          "SYSTIMESTAMP",
          "CURRENT_DATE",
          "CURRENT_TIMESTAMP",
          "ROWNUM",
          "ROWID",
          "LEVEL",
          "USER",
          "NEXTVAL",
          "CURRVAL");

  /** CRUD 한 글자(FR-23): READS 는 R, 쓰기는 문장 종류로. */
  static String crud(String type, boolean write) {
    if (!write) {
      return "R";
    }
    return switch (type) {
      case "INSERT" -> "C";
      case "DELETE" -> "D";
      case "MERGE" -> "CU";
      default -> "U";
    };
  }

  static Analysis analyze(String sql) {
    try {
      Statement st = CCJSqlParserUtil.newParser(sql).Statement();
      return fromStatement(st);
    } catch (Exception | Error e) {
      return fallback(sql);
    }
  }

  private static Analysis fromStatement(Statement st) {
    Set<String> writes = new LinkedHashSet<>();
    String type;
    if (st instanceof Insert insert) {
      type = "INSERT";
      add(writes, insert.getTable());
    } else if (st instanceof Update update) {
      type = "UPDATE";
      add(writes, update.getTable());
    } else if (st instanceof Delete delete) {
      type = "DELETE";
      add(writes, delete.getTable());
    } else if (st instanceof Merge merge) {
      type = "MERGE";
      add(writes, merge.getTable());
    } else if (st instanceof Select) {
      type = "SELECT";
    } else {
      type = st.getClass().getSimpleName().toUpperCase(Locale.ROOT);
    }
    Set<String> reads = new LinkedHashSet<>();
    for (String t : new TablesNamesFinder<Void>().getTables(st)) {
      String name = normalize(t);
      if (!writes.contains(name)) {
        reads.add(name);
      }
    }
    List<String> r = clean(reads);
    List<String> w = clean(writes);
    return new Analysis(type, r, w, "jsqlparser", columns(st, r, w));
  }

  /** 선택 목록의 {@code *}·{@code A.*} 만 "전체"다 — {@code COUNT(*)} 는 컬럼을 읽지 않는다. */
  private static void starColumns(Statement st, List<String[]> refs) {
    if (!(st instanceof PlainSelect ps) || ps.getSelectItems() == null) {
      return;
    }
    for (SelectItem<?> item : ps.getSelectItems()) {
      if (item.getExpression() instanceof AllTableColumns t) {
        refs.add(new String[] {t.getTable().getName(), "*"});
      } else if (item.getExpression() instanceof AllColumns) {
        refs.add(new String[] {null, "*"});
      }
    }
  }

  /**
   * 테이블별 컬럼. 별칭·테이블 이름으로 한정된 컬럼은 그 테이블에, 한정 없는 컬럼은 문장의 모든 테이블에 붙인다(재현율 우선 — 테이블이 하나면 정확하다). {@code
   * *}·{@code A.*} 는 {@code *}.
   */
  private static Map<String, Set<String>> columns(
      Statement st, List<String> reads, List<String> writes) {
    Map<String, String> alias = new HashMap<>();
    List<String[]> refs = new ArrayList<>();
    new TablesNamesFinder<Void>() {
      @Override
      public <S> Void visit(Column c, S context) {
        Table t = c.getTable();
        refs.add(new String[] {t == null ? null : t.getName(), c.getColumnName()});
        return super.visit(c, context);
      }

      @Override
      public <S> Void visit(Table t, S context) {
        String name = normalize(t.getFullyQualifiedName());
        alias.put(normalize(t.getName()), name);
        if (t.getAlias() != null) {
          alias.put(normalize(t.getAlias().getName()), name);
        }
        return super.visit(t, context);
      }
    }.getTables(st);
    starColumns(st, refs);
    if (st instanceof Insert insert && insert.getColumns() != null) {
      insert.getColumns().forEach(c -> refs.add(new String[] {null, c.getColumnName()}));
    }
    Set<String> all = new LinkedHashSet<>(reads);
    all.addAll(writes);
    Map<String, Set<String>> out = new TreeMap<>();
    all.forEach(t -> out.put(t, new TreeSet<>()));
    for (String[] ref : refs) {
      String col = normalize(ref[1]);
      if (PSEUDO_COLUMNS.contains(col)) {
        continue;
      }
      String owner = ref[0] == null ? null : alias.get(normalize(ref[0]));
      if (ref[0] == null) {
        out.values().forEach(set -> set.add(col));
      } else if (owner != null && out.containsKey(owner)) {
        out.get(owner).add(col);
      }
    }
    return out;
  }

  private static Analysis fallback(String sql) {
    String flat = sql.replaceAll("'[^']*'", "''");
    Set<String> writes = new LinkedHashSet<>();
    Matcher w = WRITE_FALLBACK.matcher(flat);
    while (w.find()) {
      writes.add(normalize(w.group(1)));
    }
    Set<String> reads = new LinkedHashSet<>();
    Matcher r = READ_FALLBACK.matcher(flat);
    while (r.find()) {
      String name = normalize(r.group(1));
      if (!writes.contains(name)) {
        reads.add(name);
      }
    }
    Matcher first = FIRST_WORD.matcher(flat);
    String type = first.find() ? first.group(1).toUpperCase(Locale.ROOT) : "OTHER";
    if (!Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH").contains(type)) {
      type = "OTHER";
    } else if (type.equals("WITH")) {
      type = "SELECT";
    }
    return new Analysis(type, clean(reads), clean(writes), "regex", Map.of());
  }

  private static void add(Set<String> out, Table table) {
    if (table != null) {
      out.add(normalize(table.getFullyQualifiedName()));
    }
  }

  private static List<String> clean(Set<String> names) {
    List<String> out = new ArrayList<>();
    for (String n : names) {
      String bare = n.substring(n.lastIndexOf('.') + 1);
      if (n.isEmpty() || PSEUDO.contains(n) || PSEUDO.contains(bare) || bare.startsWith("__DYN")) {
        continue;
      }
      out.add(n);
    }
    return out;
  }

  /** 따옴표를 떼고 대문자로. 스키마 접두는 남긴다. */
  static String normalize(String name) {
    return name.replace("\"", "").replace("`", "").trim().toUpperCase(Locale.ROOT);
  }

  /** {@code text} 안에서 테이블 이름이 처음 단어로 나오는 오프셋(스키마 접두 허용). 없으면 -1. */
  static int find(String text, String table) {
    String bare = table.substring(table.lastIndexOf('.') + 1);
    Matcher m =
        Pattern.compile(
                "(?<![\\w$#])" + Pattern.quote(bare) + "(?![\\w$#])", Pattern.CASE_INSENSITIVE)
            .matcher(text);
    return m.find() ? m.start() : -1;
  }
}
