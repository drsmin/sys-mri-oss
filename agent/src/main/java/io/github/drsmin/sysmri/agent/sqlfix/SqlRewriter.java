package io.github.drsmin.sysmri.agent.sqlfix;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatReply;
import io.github.drsmin.sysmri.agent.ChatTurn;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.tuning.SqlFinding;
import io.github.drsmin.sysmri.core.tuning.SqlRule;
import io.github.drsmin.sysmri.core.tuning.SqlSchema;
import io.github.drsmin.sysmri.core.tuning.SqlTuning;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 규칙 소견(D-102)이 붙은 SQL 을 LLM 에게 고쳐 쓰게 하고, 시험 DB 로 결과를 견준다(D-104). 규칙 판정은 건드리지 않는다.
 *
 * <p>고를 SQL: SQL 로 고칠 수 있는 규칙이 하나라도 붙은 것(반복문 N+1·문자열 치환·WHERE 없는 변경·조건 없는 조회·동적 조건 선택·SELECT * 는
 * 코드나 업무 판단이 필요해 빼고), 가장 높은 중요도 → 소견 순으로 {@code limit} 개. 원문이 같은 SQL 은 한 번만 부른다. 비교가 다름·오류면 그 내용을
 * 알려 주고 {@code attempts} 까지 다시 부른다.
 */
public final class SqlRewriter {

  /** SQL 문장만 고쳐서는 풀 수 없는 규칙(코드·업무 판단). */
  static final Set<SqlRule> NOT_SQL =
      EnumSet.of(
          SqlRule.LOOP_SELECT,
          SqlRule.LOOP_WRITE,
          SqlRule.SUBST,
          SqlRule.WRITE_NO_WHERE,
          SqlRule.WHERE_OPTIONAL,
          SqlRule.PAGING_OPTIONAL,
          SqlRule.SELECT_NO_WHERE,
          SqlRule.SELECT_STAR);

  static final String SYSTEM =
      """
      너는 은행 계정계 SQL 을 다루는 DB 튜닝 전문가다. 정적 분석기가 찾은 튜닝 소견에 맞춰 SQL 을 고쳐 쓴다.
      반드시 지킬 것:
      - 결과(행·값·컬럼 수와 순서·정렬)는 원래 SQL 과 똑같아야 한다. 같게 만들 수 없으면 고치지 않는다.
      - 그 범위 안에서 SQL 로 풀 수 있는 소견(OR 분할·부정 조건·조건 컬럼 가공·형변환·NOT IN·스칼라 서브쿼리 등)은 적극적으로 고쳐 쓴다.
        기본 키·유일 키가 있으면 UNION·UNION ALL 분할의 중복 처리에 쓴다. 고친 SQL 은 시험 DB 에서 원래 SQL 과 결과를 견준다.
      - :p1, :p2 … 는 원래 바인드 변수 자리다(나온 순서). 이름을 바꾸거나 새로 만들지 않는다. 같은 값이 필요하면 같은 이름을 여러 번 써도 된다.
      - __DYN__ 은 문자열 치환 자리다. 그대로 둔다.
      - 원문의 DB 방언(함수·문법)을 그대로 쓴다. 옵티마이저 힌트는 넣지 않는다.
      - SQL 로 고칠 것이 없고 인덱스가 필요하면 개선 SQL 블록에 원문을 그대로 두고 인덱스를 ddl 블록에 제안한다.
      답 형식(이 순서, 다른 말 없이):
      ```sql
      <개선 SQL 한 문장, 끝 세미콜론 없이>
      ```
      ```ddl
      <필요할 때만: CREATE INDEX … 한 줄에 하나>
      ```
      설명:
      - <무엇을 왜 바꿨는지, 한국어 한두 줄>
      - <결과가 같다고 보는 근거 한 줄>
      """;

  private static final Pattern BLOCK = Pattern.compile("(?s)```([A-Za-z]*)[ \\t]*\\r?\\n(.*?)```");
  private static final Pattern EXPLAIN = Pattern.compile("(?s)설명\\s*[:：]\\s*(.*)$");

  private final ChatModel model;
  private final SqlEquivalence verifier;
  private final Path record;

  /**
   * @param verifier 시험 DB 비교(없으면 null — 결과 "확인 못함")
   * @param record 프롬프트·응답을 남길 폴더(없으면 null). 금융권 감사용 — 무엇을 보냈고 무엇을 받았는지
   */
  public SqlRewriter(ChatModel model, SqlEquivalence verifier, Path record) {
    this.model = model;
    this.verifier = verifier;
    this.record = record;
  }

  /** 제안을 받을 SQL(노드 id → 그 SQL 의 소견들), 고른 순서대로. */
  public static Map<String, List<SqlFinding>> targets(SqlTuning t, int limit) {
    Map<String, List<SqlFinding>> all = new LinkedHashMap<>();
    for (SqlFinding f : t.findings()) {
      all.computeIfAbsent(f.sql(), k -> new ArrayList<>()).add(f);
    }
    List<Map.Entry<String, List<SqlFinding>>> picked = new ArrayList<>();
    for (var e : all.entrySet()) {
      if (e.getValue().stream().anyMatch(f -> !NOT_SQL.contains(f.rule()))) {
        picked.add(e);
      }
    }
    // 소견 목록은 이미 중요도 → 확인 수준 순이라 첫 소견의 순서가 곧 우선순위다(안정 정렬)
    picked.sort(
        Comparator.comparingInt(e -> SqlTuning.LEVELS.indexOf(e.getValue().get(0).level())));
    Map<String, List<SqlFinding>> out = new LinkedHashMap<>();
    picked.stream().limit(Math.max(0, limit)).forEach(e -> out.put(e.getKey(), e.getValue()));
    return out;
  }

  /**
   * @param graph SQL 원문(QUERY 노드 {@code text.sql})을 읽는다
   * @param schema 프롬프트에 테이블 컬럼·인덱스를 싣는다(없으면 {@link SqlSchema#none()})
   * @param limit 부를 SQL 수 상한
   * @param attempts SQL 하나에 부를 회수 상한(1 이상)
   * @param progress 진행 한 줄(표준 오류 등)
   */
  public List<SqlSuggestion> suggest(
      SqlTuning t,
      CodeGraph graph,
      SqlSchema schema,
      int limit,
      int attempts,
      java.util.function.Consumer<String> progress) {
    Map<String, List<SqlFinding>> targets = targets(t, limit);
    Map<String, SqlSuggestion> byText = new HashMap<>();
    List<SqlSuggestion> out = new ArrayList<>();
    int n = 0;
    for (var e : targets.entrySet()) {
      n++;
      CodeNode q = graph.nodes().get(e.getKey());
      List<SqlFinding> fs = e.getValue();
      SqlFinding first = fs.get(0);
      String original = named(q == null ? "" : q.attributes().getOrDefault("text.sql", ""));
      List<String> rules = fs.stream().map(f -> f.rule().id()).distinct().toList();
      SqlSuggestion same = byText.get(original + "|" + rules);
      if (same != null) {
        out.add(
            new SqlSuggestion(
                first.sql(),
                first.name(),
                first.location(),
                rules,
                same.original(),
                same.rewritten(),
                same.explanation(),
                same.ddl(),
                same.check(),
                same.model(),
                0,
                same.error()));
        continue;
      }
      progress.accept("LLM 개선 SQL " + n + "/" + targets.size() + ": " + first.name());
      SqlSuggestion s = one(new Target(n, rules, fs, original, q), schema, attempts);
      byText.put(original + "|" + rules, s);
      out.add(s);
    }
    return out;
  }

  /** 부를 SQL 하나: 순번·규칙·소견·{@code :pN} 원문·노드. */
  private record Target(
      int n, List<String> rules, List<SqlFinding> fs, String original, CodeNode q) {}

  private SqlSuggestion one(Target tg, SqlSchema schema, int attempts) {
    int n = tg.n();
    List<String> rules = tg.rules();
    List<SqlFinding> fs = tg.fs();
    SqlFinding first = fs.get(0);
    String original = tg.original();
    CodeNode q = tg.q();
    List<ChatTurn> turns = new ArrayList<>();
    turns.add(ChatTurn.user(prompt(first, fs, original, q, schema)));
    String rewritten = "";
    String explanation = "";
    List<String> ddl = List.of();
    SqlCheck check = SqlCheck.skipped("개선 SQL 없음");
    String modelName = model.name();
    String error = "";
    int tries = 0;
    for (int i = 1; i <= Math.max(1, attempts); i++) {
      tries = i;
      ChatReply r;
      try {
        r = model.reply(SYSTEM, turns);
      } catch (IOException ex) {
        error = "LLM 호출 실패: " + ex.getMessage();
        break;
      }
      modelName = r.model() == null || r.model().isEmpty() ? model.name() : r.model();
      save(n, first.name(), i, turns.get(turns.size() - 1).text(), r.text());
      Parsed p = parse(r.text());
      if (p.sql().isEmpty()) {
        error = r.refused() ? "모델이 답을 거절했다" : "응답에 ```sql 블록이 없다";
        if (r.refused()) {
          break;
        }
        turns.add(ChatTurn.assistant(r.text()));
        turns.add(ChatTurn.user("형식이 틀렸다. 정해 준 형식(```sql 블록 → ```ddl 블록 → 설명:)으로만 다시 답하라."));
        continue;
      }
      error = "";
      rewritten = p.sql();
      explanation = p.explanation();
      ddl = p.ddl();
      check =
          SqlSuggestion.squash(original).equals(SqlSuggestion.squash(rewritten))
              ? new SqlCheck(SqlCheck.Status.UNCHANGED, "인덱스만 제안", 0, 0)
              : verifier == null
                  ? SqlCheck.skipped("시험 DB 없음(--verify-db 또는 --ddl 을 주면 H2 로 견준다)")
                  : verifier.check(original, rewritten);
      if (!check.retry() || i == attempts) {
        break;
      }
      turns.add(ChatTurn.assistant(r.text()));
      turns.add(
          ChatTurn.user(
              "시험 DB(H2, 같은 바인드 값)에서 원래 SQL 과 결과가 달랐다: "
                  + check.label()
                  + "\n원래와 결과가 똑같도록 다시 써라. 같게 만들 수 없으면 원문을 그대로 두고 인덱스만 제안하라. 형식은 같다."));
    }
    return new SqlSuggestion(
        first.sql(),
        first.name(),
        first.location(),
        rules,
        original,
        rewritten,
        explanation,
        ddl,
        check,
        modelName,
        tries,
        error);
  }

  /** 사용자 메시지: 문장·소견·원문·(DDL 이 있으면) 테이블 정의. */
  static String prompt(
      SqlFinding first, List<SqlFinding> fs, String original, CodeNode q, SqlSchema schema) {
    StringBuilder sb = new StringBuilder();
    sb.append("문장: ").append(first.name()).append(" (").append(first.location()).append(")\n");
    if (q != null && q.attributes().containsKey("sql.dynamic")) {
      sb.append("참고: 동적 SQL 이다. 아래는 조건 태그를 모두 켠 모양이다.\n");
    }
    sb.append("\n소견:\n");
    for (SqlFinding f : fs) {
      sb.append("- [")
          .append(f.level())
          .append(" · ")
          .append(f.certainty().label())
          .append("] ")
          .append(f.rule().title())
          .append(": ")
          .append(f.evidence());
      if (!f.measured().isEmpty()) {
        sb.append(" (실측 ").append(f.measured()).append(")");
      }
      sb.append("\n  권고: ").append(f.rule().advice()).append('\n');
    }
    String tables = tables(original, schema);
    if (!tables.isEmpty()) {
      sb.append("\n테이블 정의(DDL):\n").append(tables);
    }
    sb.append("\n원래 SQL:\n```sql\n").append(pretty(original)).append("\n```\n");
    return sb.toString();
  }

  private static String tables(String sql, SqlSchema schema) {
    if (schema.isEmpty()) {
      return "";
    }
    Set<String> words = new LinkedHashSet<>();
    Matcher w = Pattern.compile("[A-Za-z_][\\w$#]*").matcher(sql.toUpperCase(Locale.ROOT));
    while (w.find()) {
      words.add(w.group());
    }
    StringBuilder sb = new StringBuilder();
    for (String word : words) {
      SqlSchema.Table t = schema.table(word);
      if (t == null) {
        continue;
      }
      sb.append("- ")
          .append(t.name())
          .append('(')
          .append(String.join(", ", t.columns()))
          .append(')');
      if (!t.indexes().isEmpty()) {
        sb.append(" 인덱스: ")
            .append(String.join("; ", t.indexes().stream().map(SqlSchema.Index::label).toList()));
      }
      sb.append('\n');
    }
    return sb.toString();
  }

  /** 한 줄로 접힌 원문을 절마다 줄을 바꿔 읽기 좋게(모델·사람용 — 뜻은 같다). */
  static String pretty(String sql) {
    return SqlEquivalence.unquoted(sql).equals(sql)
        ? sql.replaceAll(
                "(?i)\\s+(FROM|WHERE|AND|OR|ORDER BY|GROUP BY|HAVING|UNION ALL|UNION|INNER JOIN|LEFT OUTER JOIN|LEFT JOIN|JOIN|SET|VALUES)\\s+",
                "\n$1 ")
            .strip()
        : sql;
  }

  /** {@code ?}(따옴표 밖) → {@code :p1}, {@code :p2} … */
  static String named(String sql) {
    String masked = SqlEquivalence.unquoted(sql);
    StringBuilder out = new StringBuilder();
    int k = 0;
    for (int i = 0; i < sql.length(); i++) {
      if (masked.charAt(i) == '?') {
        out.append(":p").append(++k);
      } else {
        out.append(sql.charAt(i));
      }
    }
    return out.toString();
  }

  record Parsed(String sql, List<String> ddl, String explanation) {}

  static Parsed parse(String text) {
    String sql = "";
    List<String> ddl = new ArrayList<>();
    Matcher m = BLOCK.matcher(text);
    int last = 0;
    while (m.find()) {
      String lang = m.group(1).toLowerCase(Locale.ROOT);
      String body = m.group(2).strip();
      if (lang.equals("ddl")) {
        body.lines()
            .map(String::strip)
            .filter(l -> !l.isEmpty() && !l.startsWith("--") && !l.startsWith("<"))
            .forEach(ddl::add);
      } else if (sql.isEmpty() && (lang.isEmpty() || lang.equals("sql"))) {
        sql = body.replaceAll(";\\s*$", "").strip();
      }
      last = m.end();
    }
    Matcher e = EXPLAIN.matcher(text.substring(last));
    String explanation = e.find() ? e.group(1).strip() : text.substring(last).strip();
    if (explanation.length() > 1200) {
      explanation = explanation.substring(0, 1200) + "…";
    }
    return new Parsed(sql, ddl, explanation);
  }

  private void save(int n, String name, int attempt, String prompt, String reply) {
    if (record == null) {
      return;
    }
    String base =
        String.format(
            Locale.ROOT, "%03d-%s.attempt-%d", n, name.replaceAll("[^\\w.-]", "_"), attempt);
    try {
      Files.createDirectories(record);
      Files.writeString(record.resolve(base + ".prompt.md"), prompt, StandardCharsets.UTF_8);
      Files.writeString(record.resolve(base + ".response.md"), reply, StandardCharsets.UTF_8);
    } catch (IOException ex) {
      throw new UncheckedIOException(ex);
    }
  }
}
