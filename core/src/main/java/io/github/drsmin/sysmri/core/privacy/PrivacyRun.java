package io.github.drsmin.sysmri.core.privacy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.privacy.PrivacyGraph.Reach;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** 개인정보 흐름 판정 한 번(D-120): 컬럼 판정 → SQL 마다 조회·저장 → DDL 길이 → 원문 사실. {@link Privacy#of} 가 부른다. */
final class PrivacyRun {

  private static final int ENTRY_MAX = 5;
  private static final Pattern HANDLER_CRYPTO =
      Pattern.compile("(?i)enc|crypt|cipher|secure|damo|aria|seed|scp");
  private static final Pattern HANDLER_MASK = Pattern.compile("(?i)mask");

  private final PrivacyConfig cfg;
  private final PiiDict dict;
  private final PrivacyGraph gx;
  private final Map<String, PiiCol> cols = new TreeMap<>();
  private final Map<String, PiiExp> exps = new TreeMap<>();
  private final List<PrivacyFinding> out = new ArrayList<>();

  /** SQL 하나를 보는 동안의 것. */
  private static final class Q {
    final CodeNode node;
    final PiiSql sql;
    final String type;
    final Map<String, String> handlers;
    final Reach reach;
    final List<PiiCol> exposed = new ArrayList<>();
    final List<PiiCol> unmasked = new ArrayList<>();
    final List<String> starTables = new ArrayList<>();
    boolean decrypted;

    Q(CodeNode node, Reach reach) {
      this.node = node;
      this.sql = PiiSql.of(node.attributes().getOrDefault("text.sql", ""));
      this.type = node.attributes().getOrDefault("sql.type", "").toUpperCase(Locale.ROOT);
      this.handlers = handlers(node);
      this.reach = reach;
    }
  }

  /** 근거와 덧붙임. */
  private record Said(String evidence, String note) {}

  PrivacyRun(CodeGraph g, PrivacyConfig cfg, Map<String, Map<String, PiiDdl.Column>> ddl) {
    this.cfg = cfg;
    this.dict = cfg.dict();
    this.gx = new PrivacyGraph(g, cfg, dict, ddl);
  }

  Privacy run() {
    columns();
    for (CodeNode q : new TreeMap<>(gx.g.nodes()).values()) {
      if (q.kind() == NodeKind.QUERY && gx.sqlEdges.containsKey(q.id())) {
        query(new Q(q, gx.reach(q)));
      }
    }
    ddlPlain();
    gx.sinks.forEach(this::sink);
    out.sort(
        Comparator.comparingInt((PrivacyFinding f) -> Privacy.rank(f.level()))
            .thenComparing(PrivacyFinding::certainty)
            .thenComparing(PrivacyFinding::rule)
            .thenComparing(PrivacyFinding::location));
    List<Privacy.Exposure> exposures =
        exps.values().stream()
            .map(PiiExp::done)
            .sorted(
                Comparator.comparing((Privacy.Exposure e) -> e.kinds().get(0))
                    .thenComparing(e -> !e.unmasked())
                    .thenComparing(Privacy.Exposure::entry))
            .toList();
    return new Privacy(
        out, cols.values().stream().map(PiiCol::done).toList(), exposures, gx.scanned, gx.logs);
  }

  // ── 컬럼 ──

  private void columns() {
    Map<String, String> explicit = cfg.columns();
    gx.ddl.forEach((t, cs) -> cs.forEach((c, v) -> classify(t, c, v, explicit)));
    for (List<CodeEdge> es : gx.sqlEdges.values()) {
      for (CodeEdge e : es) {
        String t = table(e.to());
        columnsOf(e).stream()
            .filter(c -> !c.equals("*"))
            .forEach(c -> classify(t, c, column(t, c), explicit));
      }
    }
    explicit.forEach(
        (k, v) -> {
          int dot = k.lastIndexOf('.');
          if (!v.equals("none") && dot > 0 && !cols.containsKey(k)) {
            cols.put(
                k,
                new PiiCol(k.substring(0, dot), k.substring(dot + 1), PiiKind.of(v), "기준 파일", ""));
          }
        });
  }

  private PiiDdl.Column column(String table, String col) {
    Map<String, PiiDdl.Column> t = gx.ddl.get(table);
    return t == null ? null : t.get(col);
  }

  private void classify(
      String table, String col, PiiDdl.Column info, Map<String, String> explicit) {
    String key = table + "." + col;
    if (cols.containsKey(key)) {
      return;
    }
    String type = info == null ? "" : info.type();
    String set = explicit.get(key);
    PiiKind byComment = info == null ? null : dict.kindOfComment(info.comment());
    boolean notValue = info != null && PiiKind.NOT_VALUE_COMMENT.matcher(info.comment()).find();
    PiiKind byName = notValue ? null : dict.kind(col);
    if (set != null) {
      if (!set.equals("none")) {
        cols.put(key, new PiiCol(table, col, PiiKind.of(set), "기준 파일", type));
      }
    } else if (byComment != null) {
      cols.put(key, new PiiCol(table, col, byComment, "주석 \"" + info.comment() + "\"", type));
    } else if (byName != null) {
      cols.put(key, new PiiCol(table, col, byName, "이름", type));
    }
  }

  static String table(String id) {
    String t = id.startsWith("table:") ? id.substring("table:".length()) : id;
    return t.toUpperCase(Locale.ROOT);
  }

  static List<String> columnsOf(CodeEdge e) {
    String s = e.attributes().get("sql.columns");
    if (s == null || s.isBlank()) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (String c : s.split(",")) {
      if (!c.isBlank()) {
        out.add(c.trim().toUpperCase(Locale.ROOT));
      }
    }
    return out;
  }

  // ── SQL ──

  private void query(Q q) {
    for (CodeEdge e : gx.sqlEdges.get(q.node.id())) {
      String t = table(e.to());
      if (e.kind() == EdgeKind.READS && q.type.equals("SELECT")) {
        read(q, t, columnsOf(e));
      } else if (e.kind() == EdgeKind.WRITES) {
        columnsOf(e).forEach(c -> write(q, cols.get(t + "." + c)));
      }
    }
    if (!q.exposed.isEmpty() && !q.reach.entries().isEmpty()) {
      for (String entry : q.reach.entries()) {
        PiiExp x = exps.computeIfAbsent(entry, PiiExp::new);
        q.exposed.forEach(c -> x.add(c.kind, c.key(), q.unmasked.contains(c)));
      }
      q.exposed.forEach(c -> c.entries.addAll(q.reach.entries()));
    }
    unmasked(q);
    q.starTables.forEach(t -> star(q, t));
  }

  private void read(Q q, String t, List<String> used) {
    if ((q.sql.star() || used.contains("*"))
        && cols.values().stream().anyMatch(c -> c.table.equals(t))) {
      q.starTables.add(t);
    }
    for (String c : used) {
      PiiCol col = cols.get(t + "." + c);
      if (col == null) {
        continue;
      }
      String item = q.sql.selected(c);
      if (item != null) {
        selected(q, col, item);
      }
      String cmp = col.kind.encrypt() ? q.sql.plainCompare(c) : null;
      if (cmp != null && protection(q, col, cmp) == null) {
        finding(
            PrivacyRule.STORE_PLAIN,
            "where",
            col.kind,
            q,
            new Said(
                cmp + "  [" + col.key() + " " + col.kind.label() + "]",
                "검색 조건에 평문 값을 그대로 견준다 — 평문 저장으로 보인다"));
      }
    }
  }

  private void selected(Q q, PiiCol col, String item) {
    col.reads++;
    q.exposed.add(col);
    boolean maskedSql =
        PiiSql.MASK.matcher(item).find()
            || user(cfg.mask(), item)
            || handler(q.handlers, col.column, col.kind, HANDLER_MASK);
    q.decrypted |= PiiSql.DECRYPT.matcher(item).find();
    col.mask(maskedSql ? "SQL" : q.reach.masked() ? "코드" : "없음");
    if (!maskedSql && !q.reach.masked()) {
      q.unmasked.add(col);
    }
  }

  private void write(Q q, PiiCol col) {
    String value = col == null ? null : q.sql.written(col.column);
    if (value == null) {
      return;
    }
    col.writes++;
    if (!col.kind.encrypt()) {
      return;
    }
    String how = protection(q, col, value);
    col.stored(how == null ? "없음" : how);
    if (how == null) {
      finding(
          PrivacyRule.STORE_PLAIN,
          q.type.isEmpty() ? "insert" : q.type.toLowerCase(Locale.ROOT),
          col.kind,
          q,
          new Said(
              col.key() + " ← " + (value.isEmpty() ? "?" : value) + "  [" + col.kind.label() + "]",
              value.isEmpty()
                  ? "값 자리를 짝짓지 못했다 — SQL 전체에 암호화 함수가 없다"
                  : "SQL·호출 경로·타입 핸들러에 암호화 흔적이 없다"));
    }
  }

  private void unmasked(Q q) {
    if (q.unmasked.isEmpty() || q.reach.entries().isEmpty()) {
      return;
    }
    PiiCol worst = worst(PrivacyRule.SELECT_UNMASKED, q.unmasked);
    StringBuilder ev = new StringBuilder("SELECT ");
    for (int i = 0; i < q.unmasked.size(); i++) {
      PiiCol c = q.unmasked.get(i);
      ev.append(i == 0 ? "" : ", ").append(c.column).append('(').append(c.kind.label()).append(')');
    }
    finding(
        PrivacyRule.SELECT_UNMASKED,
        worst.kind.id(),
        worst.kind,
        q,
        new Said(ev.toString(), q.decrypted ? "복호화해 원래 값 그대로 조회" : ""));
  }

  private void star(Q q, String t) {
    if (q.reach.entries().isEmpty() || q.reach.masked()) {
      return;
    }
    List<PiiCol> inTable = cols.values().stream().filter(c -> c.table.equals(t)).toList();
    finding(
        PrivacyRule.SELECT_STAR,
        "",
        worst(PrivacyRule.SELECT_STAR, inTable).kind,
        q,
        new Said("SELECT * FROM " + t, "개인정보 컬럼 " + inTable.size() + "개: " + names(inTable)));
  }

  static String names(List<PiiCol> cs) {
    StringBuilder b = new StringBuilder();
    cs.stream()
        .limit(6)
        .forEach(
            c ->
                b.append(b.isEmpty() ? "" : ", ")
                    .append(c.column)
                    .append('(')
                    .append(c.kind.label())
                    .append(')'));
    return cs.size() > 6 ? b + " 외 " + (cs.size() - 6) + "개" : b.toString();
  }

  private PiiCol worst(PrivacyRule rule, List<PiiCol> cs) {
    return cs.stream()
        .min(
            Comparator.comparingInt((PiiCol c) -> Privacy.rank(cfg.level(rule, c.kind, null)))
                .thenComparing(c -> c.kind))
        .orElseThrow();
  }

  /** 값(쓰는 식·견주는 조각)이 보호되는 방법(없으면 null). */
  private String protection(Q q, PiiCol col, String value) {
    String text = value.isEmpty() ? q.node.attributes().getOrDefault("text.sql", "") : value;
    if (PiiSql.CRYPTO.matcher(text).find() || user(cfg.crypto(), text)) {
      return "SQL 함수";
    }
    if (handler(q.handlers, col.column, col.kind, HANDLER_CRYPTO)) {
      return "타입 핸들러";
    }
    if (PiiDict.encryptedName(col.column)) {
      return "이름(암호문 컬럼)";
    }
    return q.reach.crypto() ? "호출 경로 암호화" : null;
  }

  private static boolean user(Pattern p, String s) {
    return p != null && p.matcher(s).find();
  }

  /** {@code sql.handlers}: 매개변수·컬럼 → 타입 핸들러. */
  private static Map<String, String> handlers(CodeNode q) {
    Map<String, String> m = new LinkedHashMap<>();
    String s = q.attributes().get("sql.handlers");
    for (String one : s == null ? new String[0] : s.split(",")) {
      int eq = one.indexOf('=');
      if (eq > 0) {
        m.put(one.substring(0, eq).trim(), one.substring(eq + 1).trim());
      }
    }
    return m;
  }

  private boolean handler(Map<String, String> handlers, String column, PiiKind kind, Pattern p) {
    for (Map.Entry<String, String> e : handlers.entrySet()) {
      if (p.matcher(e.getValue()).find()
          && (PiiDict.words(e.getKey()).equals(PiiDict.words(column))
              || dict.kind(e.getKey()) == kind)) {
        return true;
      }
    }
    return false;
  }

  // ── DDL 길이 ──

  private void ddlPlain() {
    int min = cfg.cipherLen();
    for (PiiCol c : cols.values()) {
      if (!shortPlain(c, min) || cfg.off(PrivacyRule.DDL_PLAIN)) {
        continue;
      }
      CodeNode t = gx.table(c.table);
      out.add(
          new PrivacyFinding(
              PrivacyRule.DDL_PLAIN,
              "",
              c.kind,
              cfg.level(PrivacyRule.DDL_PLAIN, c.kind, null),
              Certainty.INFERRED,
              t == null ? "" : t.language(),
              t == null ? "DDL:" + c.table : t.location(),
              c.key() + " " + c.type + "  [" + c.kind.label() + "]",
              "암호문으로 보는 최소 길이 " + min + " 보다 짧다",
              c.table,
              List.of()));
    }
  }

  /** 암호화 대상인데 짧은 문자·숫자 컬럼이고, 쓰는 SQL 이 암호화하지 않는다(형태 보존 암호화일 수 있어서). */
  private static boolean shortPlain(PiiCol c, int min) {
    if (!c.kind.encrypt() || c.type.isEmpty() || PiiDict.encryptedName(c.column)) {
      return false;
    }
    int len = new PiiDdl.Column(c.type, "").length();
    return len >= 0
        && len < min
        && c.type.matches(
            "(?i)^(?:N?VARCHAR2?|N?CHAR|VARCHAR|CHARACTER|NUMBER|NUMERIC|DECIMAL|BIGINT|INT).*")
        && !c.stored.equals("SQL 함수")
        && !c.stored.equals("타입 핸들러");
  }

  // ── 원문 사실 ──

  private void sink(CodeNode n) {
    PrivacyRule rule = ruleOf(PiiScan.factOf(n));
    Map<String, String> a = n.attributes();
    PiiKind kind = kindOf(a.get(PiiScan.KIND));
    if (rule == null || kind == null || cfg.off(rule)) {
      return;
    }
    String variant = a.getOrDefault(PiiScan.VARIANT, "");
    CodeNode o = gx.owner(n.location());
    Reach r = o == null ? Reach.NONE : gx.reach(o);
    String name = a.getOrDefault(PiiScan.NAME, "");
    String note = a.getOrDefault(PiiScan.NOTE, "");
    out.add(
        new PrivacyFinding(
            rule,
            variant,
            kind,
            cfg.level(rule, kind, variant),
            "statement".equals(a.get(PiiScan.CERTAINTY)) ? Certainty.STATEMENT : Certainty.INFERRED,
            n.language(),
            n.location(),
            a.getOrDefault(PiiScan.EVIDENCE, ""),
            name + " → " + kind.label() + (note.isEmpty() ? "" : " · " + note),
            o == null ? "" : o.name(),
            r.entries().stream().limit(ENTRY_MAX).toList()));
    if (rule == PrivacyRule.SCREEN) {
      List<String> es = new ArrayList<>(r.entries());
      if (o != null && o.kind() == NodeKind.ENTRYPOINT && !es.contains(o.name())) {
        es.add(o.name());
      }
      es.forEach(e -> exps.computeIfAbsent(e, PiiExp::new).add(kind, name, true));
    }
  }

  private static PrivacyRule ruleOf(PiiScan.Fact f) {
    if (f == null) {
      return null;
    }
    return switch (f) {
      case SCREEN -> PrivacyRule.SCREEN;
      case URL -> PrivacyRule.URL;
      case EXTERNAL -> PrivacyRule.EXTERNAL;
      default -> null;
    };
  }

  private static PiiKind kindOf(String id) {
    try {
      return id == null ? null : PiiKind.of(id);
    } catch (IllegalArgumentException e) {
      return null; // 다른 판의 종류
    }
  }

  private void finding(PrivacyRule rule, String variant, PiiKind kind, Q q, Said s) {
    if (cfg.off(rule)) {
      return;
    }
    out.add(
        new PrivacyFinding(
            rule,
            variant,
            kind,
            cfg.level(rule, kind, variant),
            Certainty.INFERRED,
            q.node.language(),
            q.node.location(),
            s.evidence(),
            s.note(),
            q.node.name(),
            q.reach.entries().stream().limit(ENTRY_MAX).toList()));
  }
}
