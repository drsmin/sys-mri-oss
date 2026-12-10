package io.github.drsmin.sysmri.core.tuning;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실측 행 → 그래프의 SQL(QUERY) 맞추기(D-102). 맞춘 방법이 확인 수준을 정한다.
 *
 * <ul>
 *   <li>{@code key}: 문장 id 가 같다 — 확정
 *   <li>{@code text}: 지문(리터럴·바인드를 ? 로, 공백 하나, 대문자)이 같다. 치환 자리({@code __DYN__})는 아무 낱말에 맞춘다 — 확정
 *   <li>{@code guess}: 동적 SQL 이라 문장이 다르다. 늘 실행되는 부분의 낱말이 실측 SQL 에 모두 있고 실측 SQL 의 낱말이 풀어 낸 전체 SQL 에
 *       모두 있는 후보가 하나뿐 — 추정
 * </ul>
 */
final class SqlMatch {

  /** 맞춘 결과. {@code node} 가 null 이면 못 맞췄다. */
  record Result(CodeNode node, String method) {}

  private static final Pattern COMMENTS = Pattern.compile("--[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);
  private static final Pattern LITERAL = Pattern.compile("'(?:[^']|'')*'");
  private static final Pattern NUMBER =
      Pattern.compile("(?<![A-Z0-9_$#.])-?\\d+(?:\\.\\d+)?(?![A-Z0-9_$#])");

  /**
   * DB 가 보여 주는 바인드 자리: Oracle {@code :1}·{@code :B1}·{@code :"SYS_B_0"}, PostgreSQL {@code
   * $1}(D-103).
   */
  private static final Pattern BIND =
      Pattern.compile("(?<![:A-Z0-9_$#]):(?!:)(?:\"[^\"]+\"|[A-Z0-9_$#]+)|\\$\\d+");

  private static final Pattern IN_LIST = Pattern.compile("\\(\\s*\\?(?:\\s*,\\s*\\?)+\\s*\\)");
  private static final Pattern PUNCT = Pattern.compile("\\s*([(),=<>!+*/|-])\\s*");
  private static final Pattern WORD = Pattern.compile("[A-Z_][A-Z0-9_$#]*");

  private SqlMatch() {}

  /** 지문: 같은 SQL 의 값만 다른 실행들이 같게 나온다. */
  static String fingerprint(String sql) {
    String s = COMMENTS.matcher(sql).replaceAll(" ").toUpperCase(Locale.ROOT);
    s = LITERAL.matcher(s).replaceAll("?");
    s = BIND.matcher(s).replaceAll("?");
    s = s.replace("__DYN__", "?");
    s = NUMBER.matcher(s).replaceAll("?");
    s = s.replaceAll("\\s+", " ");
    s = PUNCT.matcher(s).replaceAll("$1");
    s = IN_LIST.matcher(s).replaceAll("(?)");
    return s.trim().replaceAll(";$", "");
  }

  static Result match(SqlStats.Row row, List<CodeNode> queries) {
    CodeNode q = row.sql() == null ? null : byKey(row.sql(), queries);
    if (q != null) {
      return new Result(q, "key");
    }
    if (row.text() == null) {
      return new Result(null, "");
    }
    String fp = fingerprint(row.text());
    for (CodeNode n : queries) {
      if (fingerprint(n.attributes().getOrDefault("text.sql", "")).equals(fp)) {
        return new Result(n, "text");
      }
    }
    // AWR 텍스트 보고서처럼 원문을 글자 폭으로 끊어 낸 것: 빈칸을 모두 빼고 견준다(D-103)
    String tight = fp.replace(" ", "");
    for (CodeNode n : queries) {
      if (fingerprint(n.attributes().getOrDefault("text.sql", "")).replace(" ", "").equals(tight)) {
        return new Result(n, "text");
      }
    }
    CodeNode only = byWords(words(fp), queries);
    return new Result(only, only == null ? "" : "guess");
  }

  private static CodeNode byKey(String sql, List<CodeNode> queries) {
    for (CodeNode q : queries) {
      if (sql.equals(q.attributes().get("sql.key")) || sql.equals(q.id()) || sql.equals(q.name())) {
        return q;
      }
    }
    return null;
  }

  /** 동적 SQL: 늘 실행되는 낱말 ⊆ 실측 낱말 ⊆ 풀어 낸 전체 낱말 인 후보가 하나뿐이면 그것. */
  private static CodeNode byWords(Set<String> words, List<CodeNode> queries) {
    if (words.isEmpty()) {
      return null;
    }
    CodeNode only = null;
    for (CodeNode q : queries) {
      if (!q.attributes().containsKey("sql.dynamic")) {
        continue;
      }
      String full = q.attributes().getOrDefault("text.sql", "");
      String always = q.attributes().getOrDefault("sql.always", full);
      if (words(fingerprint(full)).containsAll(words)
          && words.containsAll(words(fingerprint(always)))) {
        if (only != null) {
          return null;
        }
        only = q;
      }
    }
    return only;
  }

  private static Set<String> words(String fp) {
    Set<String> out = new HashSet<>();
    Matcher m = WORD.matcher(fp);
    while (m.find()) {
      out.add(m.group());
    }
    return out;
  }

  /** 같은 SQL 에 맞은 행들을 하나로(횟수 합·가중 평균·최대·계획 이어 붙임). */
  static SqlStats.Row merge(List<SqlStats.Row> rows) {
    if (rows.size() == 1) {
      return rows.get(0);
    }
    long execs = 0;
    double sum = 0;
    double max = -1;
    double rws = -1;
    double exam = -1;
    List<String> plans = new ArrayList<>();
    List<String> where = new ArrayList<>();
    for (SqlStats.Row r : rows) {
      long n = Math.max(1, r.execs());
      execs += n;
      sum += r.avgMs() < 0 ? 0 : r.avgMs() * n;
      max = Math.max(max, r.maxMs());
      rws = Math.max(rws, r.rows());
      exam = Math.max(exam, r.examined());
      if (!r.plan().isBlank() && !plans.contains(r.plan())) {
        plans.add(r.plan());
      }
      where.add(r.where());
    }
    return new SqlStats.Row(
        rows.get(0).sql(),
        rows.get(0).text(),
        execs,
        sum / execs,
        max,
        rws,
        exam,
        String.join(" / ", plans),
        String.join(", ", where));
  }
}
