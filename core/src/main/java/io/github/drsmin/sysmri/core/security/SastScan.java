package io.github.drsmin.sysmri.core.security;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 코드 보안 점검 엔진(D-119). 언어 플러그인이 파일 하나를 해석할 때 {@link #scan} 을 불러 소견 후보를 얻고, link 에서 {@link #nodes} 로
 * 그래프에 싣는다(CONTAINER {@code sast:<언어>:<경로>:<줄>:<규칙>}). 판정·중요도는 core {@link Sast} 가 그래프만 보고 한다.
 *
 * <p>데이터 흐름은 파일 안에서 위에서 아래로 한 번만 따라간다: 사용자 입력 식을 받은 변수, SQL 낱말 문자열을 조합해 만든 변수(StringBuilder 포함)를
 * 기억했다가 위험한 호출의 같은 문장에 나오면 잇는다. 메서드·파일을 넘는 흐름, 분기·검증 함수는 보지 않는다 — 그래서 변수로 이은 소견은 추정, 같은 문장에 입력·조합이
 * 보이는 것만 확정(문장)이다.
 */
public final class SastScan {

  /** 점검 노드 id 접두. */
  public static final String PREFIX = "sast:";

  /** 언어별 점검 파일 수 노드 id 접두(이 노드가 없으면 점검하지 않은 그래프다). */
  public static final String SCAN_PREFIX = "sast-scan:";

  /** 노드 속성. */
  public static final String RULE = "sast.rule";

  public static final String VARIANT = "sast.variant";
  public static final String CERTAINTY = "sast.certainty";
  public static final String EVIDENCE = "sast.evidence";
  public static final String NOTE = "sast.note";
  public static final String FILES = "sast.files";

  /** 입력이 이어진 소견의 갈래. */
  public static final String INPUT = "input";

  /** 근거 한 줄 상한. */
  private static final int EVIDENCE_MAX = 140;

  /** 한 문장으로 보는 줄 수 상한. */
  private static final int STATEMENT_LINES = 12;

  /** SQL 문으로 보는 문자열. */
  static final Pattern SQL_LITERAL =
      Pattern.compile(
          "(?i)(\\bselect\\s|\\binsert\\s+into\\b|\\bupdate\\s+\\S+\\s+set\\b|\\bdelete\\s+from\\b|\\bmerge\\s+into\\b"
              + "|\\bwhere\\s|\\border\\s+by\\b|\\bgroup\\s+by\\b|\\band\\s+[\\w.]+\\s*(=|<|>|like\\b|in\\b)"
              + "|\\bfrom\\s+[\\w.]+\\s)");

  private static final Pattern IDENT_START = Pattern.compile("^[A-Za-z_$][\\w$.]*");
  private static final Pattern IDENT_END = Pattern.compile("[A-Za-z_$][\\w$.]*\\)?\\]?$");
  private static final Pattern APPEND_ARG =
      Pattern.compile("\\.\\s*append\\s*\\(\\s*([A-Za-z_$][\\w$.]*)");
  private static final String QUOTES = "\"'`";
  private static final Pattern CONSTANT = Pattern.compile("[A-Z][A-Z0-9_]*");
  private static final Pattern WORD = Pattern.compile("[A-Za-z_$][\\w$]*");

  /**
   * 바인드 자리표만 담는 값(D-134): {@code nCopies(n, "?")}·{@code "?".repeat(n)}·{@code "?, ?"} 처럼 {@code
   * ?}·쉼표·괄호만인 리터럴. 이런 변수를 SQL 에 이어도 값은 바인드로 들어간다.
   */
  private static final Pattern PLACEHOLDERS =
      Pattern.compile(
          "nCopies\\s*\\([^;]*\"\\?\"|\"\\?\"\\s*\\.\\s*repeat\\s*\\(|^\\s*\"[?,\\s()]+\"\\s*;?\\s*$");

  /** 대문자 상수 목록을 도는 반복 변수 {@code for (String t : TABLES)}(D-134) — 코드에 박힌 이름이다. */
  private static final Pattern CONSTANT_LOOP =
      Pattern.compile(
          "\\bfor\\s*\\(\\s*(?:final\\s+)?[\\w.<>]+\\s+(\\w+)\\s*:\\s*(?:[\\w.]+\\.)?[A-Z][A-Z0-9_]*\\s*\\)");

  private static final java.util.Set<String> LITERAL_WORDS =
      java.util.Set.of("null", "true", "false", "None", "True", "False", "undefined", "this");

  private SastScan() {}

  /**
   * 소견 후보 하나.
   *
   * @param rule 규칙
   * @param variant 갈래(없으면 null)
   * @param certainty 확인 수준
   * @param line 줄(1부터)
   * @param evidence 근거 코드 한 줄(비밀값은 가린다)
   * @param note 입력·조합 근거 설명(없으면 빈 문자열)
   */
  public record Hit(
      SastRule rule, String variant, Certainty certainty, int line, String evidence, String note) {}

  /** 점검하지 않는 경로: 시험 코드·외부 라이브러리 사본. */
  public static boolean skipped(String path) {
    String p = "/" + path.toLowerCase(Locale.ROOT);
    if (p.contains("/src/test/")
        || p.contains("/test/")
        || p.contains("/tests/")
        || p.contains("/__tests__/")
        || p.contains("/node_modules/")
        || p.contains("/vendor/")
        || p.contains("/third_party/")
        || p.contains("/thirdparty/")) {
      return true;
    }
    String name = p.substring(p.lastIndexOf('/') + 1);
    if (name.matches("(?:test[-_].*|.*[._-](?:test|spec)s?)\\.(?:[cm]?[jt]sx?)$")) {
      return true; // node --test 의 scripts/test-x.mjs·x.test.ts·x.spec.js (D-124)
    }
    return name.endsWith(".min.js")
        || name.matches(
            "(jquery|bootstrap|lodash|underscore|moment|angular|backbone|d3|chart|highcharts|ckeditor"
                + "|tinymce|select2|datatables|summernote|swiper|axios|vue|react|polyfill|html2canvas"
                + "|jspdf|xlsx|sheetjs|pdfmake|crypto-js|jsencrypt|sockjs|stomp|handlebars|mustache"
                + "|require|modernizr|respond|es5-shim|json2|knockout|ext-all|dojo)([.\\-_].*)?\\.js");
  }

  /** 파일 하나를 점검한다. 같은 줄·같은 규칙은 하나만(입력 갈래·확정이 이긴다). */
  public static List<Hit> scan(SastSpec spec, String content) {
    return new Run(spec, SastText.of(content, spec.style())).run();
  }

  /** 소견 후보 → 그래프 노드. */
  public static List<CodeNode> nodes(String language, String path, List<Hit> hits) {
    List<CodeNode> out = new ArrayList<>();
    for (Hit h : hits) {
      Map<String, String> a = new LinkedHashMap<>();
      a.put(RULE, h.rule().id());
      if (h.variant() != null) {
        a.put(VARIANT, h.variant());
      }
      a.put(CERTAINTY, h.certainty() == Certainty.STATEMENT ? "statement" : "inferred");
      a.put(EVIDENCE, h.evidence());
      if (!h.note().isEmpty()) {
        a.put(NOTE, h.note());
      }
      out.add(
          new CodeNode(
              PREFIX + language + ":" + path + ":" + h.line() + ":" + h.rule().id(),
              NodeKind.CONTAINER,
              language,
              h.rule().title(),
              path + ":" + h.line(),
              a));
    }
    return out;
  }

  /** 점검한 파일 수 노드(언어마다 하나). */
  public static CodeNode marker(String language, int files) {
    return new CodeNode(
        SCAN_PREFIX + language,
        NodeKind.CONTAINER,
        language,
        "코드 보안 점검",
        "",
        // 같은 파일에서 개인정보 흐름 사실도 주웠다(D-120) — 표식을 따로 두지 않아 "빈 그래프" 시험이 그대로다
        Map.of(
            FILES,
            String.valueOf(files),
            io.github.drsmin.sysmri.core.privacy.PiiScan.MARKER,
            "true"));
  }

  // ── 한 파일 ──

  /** 문장 하나(문자열을 가린 글·주석만 지운 글, 글자 위치가 같다). */
  record Stmt(String masked, String raw) {

    /** 문자열 안 글자만. */
    String literals() {
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < raw.length() && i < masked.length(); i++) {
        sb.append(raw.charAt(i) != masked.charAt(i) ? raw.charAt(i) : ' ');
      }
      return sb.toString();
    }
  }

  /** 입력 근거. */
  record Input(boolean direct, String note) {}

  /** SQL 문자열 변수. */
  record SqlVar(boolean dynamic, Input input, int line) {}

  private static final class Run {
    private final SastSpec spec;
    private final SastText t;
    private final Map<String, Integer> tainted = new LinkedHashMap<>();
    private final Map<String, SqlVar> sqlVars = new LinkedHashMap<>();
    private final Map<String, Pattern> names = new HashMap<>();
    private final Map<String, Hit> hits = new TreeMap<>();

    /** SQL 에 이어도 조합으로 보지 않는 변수: 바인드 자리표·상수 목록 반복 변수(D-134). */
    private final java.util.Set<String> safe = new java.util.HashSet<>();

    Run(SastSpec spec, SastText t) {
      this.spec = spec;
      this.t = t;
    }

    List<Hit> run() {
      StringBuilder all = new StringBuilder();
      for (int i = 0; i < t.lines(); i++) {
        all.append(t.raw(i)).append('\n');
      }
      String file = all.toString();
      List<SastSpec.Sink> sinks =
          spec.sinks().stream()
              .filter(s -> s.fileNeed() == null || s.fileNeed().matcher(file).find())
              .filter(s -> s.fileUnless() == null || !s.fileUnless().matcher(file).find())
              .toList();
      for (int i = 0; i < t.lines(); i++) {
        track(i);
        for (SastSpec.Sink s : sinks) {
          Matcher m = (s.raw() ? s.at().matcher(t.raw(i)) : s.at().matcher(t.masked(i)));
          while (m.find()) {
            sink(s, i, m);
          }
        }
      }
      List<Hit> out = new ArrayList<>(hits.values());
      out.sort(java.util.Comparator.comparingInt(Hit::line).thenComparing(h -> h.rule().id()));
      return out;
    }

    // ── 변수 따라가기 ──

    private void destructured(String m, int i) {
      if (spec.destructure() == null) {
        return;
      }
      Matcher dm = spec.destructure().matcher(m);
      if (!dm.find() || input(statement(i, dm.start(2))) == null) {
        return;
      }
      for (String n : dm.group(1).split(",")) {
        String name = n.replaceAll(".*:", "").replaceAll("=.*", "").trim();
        if (WORD.matcher(name).matches()) {
          tainted.put(name, i + 1);
        }
      }
    }

    private void track(int i) {
      String m = t.masked(i);
      constantLoops(m);
      for (Pattern p : spec.params()) {
        Matcher pm = p.matcher(m);
        while (pm.find()) {
          tainted.put(pm.group(1), i + 1);
        }
      }
      destructured(m, i);
      if (spec.assign() != null) {
        Matcher am = spec.assign().matcher(m);
        while (am.find()) {
          String name = am.group(1);
          Stmt rhs = statement(i, am.start(2));
          boolean add =
              am.group(0).contains("+=") || am.group(0).contains(".="); // PHP 이어 붙이기(D-142)
          assigned(name, rhs, add, false, i);
        }
      }
      if (spec.append() != null) {
        Matcher bm = spec.append().matcher(m);
        while (bm.find()) {
          assigned(bm.group(1), statement(i, bm.start()), true, true, i);
        }
      }
    }

    private void constantLoops(String m) {
      Matcher loop = CONSTANT_LOOP.matcher(m);
      while (loop.find()) {
        safe.add(loop.group(1));
      }
    }

    private void markSafe(String name, Stmt rhs, boolean add, boolean append) {
      if (!add && !append && PLACEHOLDERS.matcher(rhs.raw()).find()) {
        safe.add(name);
      } else if (!add) {
        safe.remove(name);
      }
    }

    private void assigned(String name, Stmt rhs, boolean add, boolean append, int i) {
      markSafe(name, rhs, add, append);
      Input in = input(rhs);
      boolean self = add || mentions(rhs.masked(), name);
      if (in != null) {
        tainted.put(name, i + 1);
      } else if (!self) {
        tainted.remove(name);
      }
      SqlVar before = self ? sqlVars.get(name) : null;
      SqlVar used = sqlVarIn(rhs);
      if (!SQL_LITERAL.matcher(rhs.literals()).find() && used == null && before == null) {
        if (!self) {
          sqlVars.remove(name);
        }
        return;
      }
      SqlVar now =
          merge(new SqlVar(dynamic(rhs) || append && appendsVariable(rhs), in, i + 1), used);
      now = merge(now, before);
      sqlVars.put(
          name, new SqlVar(now.dynamic(), now.input(), before != null ? before.line() : i + 1));
    }

    private static SqlVar merge(SqlVar a, SqlVar b) {
      if (b == null) {
        return a;
      }
      return new SqlVar(
          a.dynamic() || b.dynamic(), a.input() != null ? a.input() : b.input(), a.line());
    }

    /** {@code .append(x)} 의 인자가 변수·식인가(상수·리터럴이 아님). */
    private static boolean appendsVariable(Stmt s) {
      Matcher m = APPEND_ARG.matcher(s.masked());
      while (m.find()) {
        if (variable(IDENT_START.matcher(m.group(1)))) {
          return true;
        }
      }
      return false;
    }

    private SqlVar sqlVarIn(Stmt s) {
      SqlVar best = null;
      for (Map.Entry<String, SqlVar> e : sqlVars.entrySet()) {
        if (mentions(s.masked(), e.getKey())) {
          SqlVar v = e.getValue();
          if (best == null
              || v.dynamic() && !best.dynamic()
              || v.input() != null && best.input() == null) {
            best = v;
          }
        }
      }
      return best;
    }

    private String sqlVarName(Stmt s) {
      for (Map.Entry<String, SqlVar> e : sqlVars.entrySet()) {
        if (e.getValue().dynamic() && mentions(s.masked(), e.getKey())) {
          return e.getKey();
        }
      }
      return null;
    }

    private boolean mentions(String text, String name) {
      return names
          .computeIfAbsent(
              name,
              n ->
                  Pattern.compile(
                      (n.startsWith("$")
                              ? "(?<![\\w$])"
                              : "(?<![\\w.$])") // PHP $변수는 . 이어 붙이기 뒤에도 온다(D-142)
                          + Pattern.quote(n)
                          + "(?![\\w$])"))
          .matcher(text)
          .find();
    }

    /** 문장에 사용자 입력이 있나: 입력 식이면 직접, 입력을 받은 변수면 변수 이름. */
    private Input input(Stmt s) {
      for (Pattern p : spec.sources()) {
        Matcher m = p.matcher(s.masked());
        if (m.find()) {
          return new Input(true, "입력 " + m.group().trim());
        }
      }
      for (Map.Entry<String, Integer> e : tainted.entrySet()) {
        if (mentions(s.masked(), e.getKey())) {
          return new Input(false, "입력 변수 " + e.getKey() + "(" + e.getValue() + "줄)");
        }
      }
      return null;
    }

    /** 문자열 조합·서식·보간. 상수(대문자 이름)만 붙이면 조합으로 보지 않는다. */
    private boolean dynamic(Stmt s) {
      if (spec.interp() != null && spec.interp().matcher(s.raw()).find()) {
        return true;
      }
      if (spec.format() != null && spec.format().matcher(s.masked()).find()) {
        return true;
      }
      String m = s.masked();
      for (int i = m.indexOf('+'); i >= 0; i = m.indexOf('+', i + 1)) {
        if (joinsVariable(m, i)) {
          return true;
        }
      }
      return false;
    }

    /** {@code +} 한쪽이 문자열이고 다른 쪽이 변수·식인가({@code ++}·{@code +=} 는 아니다). 안전 변수({@link #safe})는 빼고. */
    private boolean joinsVariable(String m, int i) {
      boolean op =
          (i + 1 >= m.length() || m.charAt(i + 1) != '+' && m.charAt(i + 1) != '=')
              && (i == 0 || m.charAt(i - 1) != '+');
      if (!op) {
        return false;
      }
      String left = m.substring(0, i).strip();
      String right = m.substring(i + 1).strip();
      boolean leftLit = !left.isEmpty() && QUOTES.indexOf(left.charAt(left.length() - 1)) >= 0;
      boolean rightLit = !right.isEmpty() && QUOTES.indexOf(right.charAt(0)) >= 0;
      return leftLit && unsafe(IDENT_START.matcher(right))
          || rightLit && unsafe(IDENT_END.matcher(left));
    }

    private boolean unsafe(Matcher m) {
      if (!variable(m)) {
        return false;
      }
      String name = m.group().replaceAll("[)\\]]+$", "");
      return !safe.contains(name);
    }

    private static boolean variable(Matcher m) {
      if (!m.find()) {
        return false;
      }
      String expr = m.group().replaceAll("[)\\]]+$", "");
      String last = expr.substring(expr.lastIndexOf('.') + 1);
      return !last.isEmpty() && !CONSTANT.matcher(last).matches() && !LITERAL_WORDS.contains(last);
    }

    /** 호출 인자에 리터럴이 아닌 것(변수·식)이 있나. */
    private static boolean nonLiteral(String afterMatch) {
      Matcher w = WORD.matcher(afterMatch);
      while (w.find()) {
        String rest = afterMatch.substring(w.end()).stripLeading();
        boolean key = rest.startsWith(":") && !rest.startsWith("::");
        if (!key && !LITERAL_WORDS.contains(w.group()) && !CONSTANT.matcher(w.group()).matches()) {
          return true;
        }
      }
      return false;
    }

    // ── 위험 호출 ──

    private void sink(SastSpec.Sink s, int i, Matcher m) {
      Stmt w = statement(i, m.start());
      if (!allowed(s, i, m, w)) {
        return;
      }
      switch (s.mode()) {
        case SHAPE, WORD -> add(s, s.variant(), s.certainty(), i, "");
        case SECRET -> secret(s, i, m);
        case SQL -> sql(s, i, w);
        default -> inputSink(s, i, m, w);
      }
    }

    /** {@code unless} 가 없고 {@code need} 가 맞나. */
    private boolean allowed(SastSpec.Sink s, int i, Matcher m, Stmt w) {
      if (s.unless() != null
          && (s.unless().matcher(w.raw()).find() || s.unless().matcher(t.raw(i)).find())) {
        return false;
      }
      if (s.need() == null) {
        return true;
      }
      String scope =
          switch (s.scope()) {
            case WINDOW -> w.masked();
            case LINE -> t.masked(i) + "\n" + w.masked();
            case AHEAD -> ahead(i, m.start());
          };
      return s.need().matcher(scope).find();
    }

    /** INPUT·DYNAMIC·NONLITERAL. */
    private void inputSink(SastSpec.Sink s, int i, Matcher m, Stmt w) {
      Input in = input(w);
      if (in != null) {
        add(s, INPUT, in.direct() ? Certainty.STATEMENT : Certainty.INFERRED, i, in.note());
      } else if (s.mode() == SastSpec.Mode.DYNAMIC && dynamic(w)) {
        add(s, s.variant(), Certainty.INFERRED, i, "문자열 조합");
      } else if (s.mode() == SastSpec.Mode.NONLITERAL
          && nonLiteral(w.masked().substring(Math.min(w.masked().length(), m.end() - m.start())))) {
        add(s, s.variant(), s.certainty(), i, "");
      }
    }

    private void sql(SastSpec.Sink s, int i, Stmt w) {
      if (SQL_LITERAL.matcher(w.literals()).find() && dynamic(w)) {
        Input in = input(w);
        if (in != null) {
          add(s, INPUT, in.direct() ? Certainty.STATEMENT : Certainty.INFERRED, i, in.note());
        } else {
          add(s, s.variant(), Certainty.STATEMENT, i, "SQL 문자열 조합");
        }
        return;
      }
      String name = sqlVarName(w);
      if (name == null) {
        return;
      }
      SqlVar v = sqlVars.get(name);
      Input in = v.input() != null ? v.input() : input(w);
      String note = "조합한 SQL 변수 " + name + "(" + v.line() + "줄)";
      if (in != null) {
        add(s, INPUT, Certainty.INFERRED, i, note + " · " + in.note());
      } else {
        add(s, s.variant(), Certainty.INFERRED, i, note);
      }
    }

    private void secret(SastSpec.Sink s, int i, Matcher m) {
      String name = m.groupCount() >= 1 ? m.group(1) : null;
      String value = m.groupCount() >= 2 && m.group(2) != null ? m.group(2) : m.group();
      value = value.strip();
      if (value.length() >= 2
          && "\"'".indexOf(value.charAt(0)) >= 0
          && value.charAt(value.length() - 1) == value.charAt(0)) {
        value = value.substring(1, value.length() - 1);
      }
      if (name != null && !SastSecrets.plausible(name, value)) {
        return;
      }
      String shown = (name == null ? "" : name + " = ") + SastSecrets.mask(value);
      Hit h = new Hit(s.rule(), s.variant(), s.certainty(), i + 1, shown, "");
      keep(h);
    }

    private void add(SastSpec.Sink s, String variant, Certainty c, int i, String note) {
      keep(new Hit(s.rule(), variant, c, i + 1, evidence(i), note));
    }

    private void keep(Hit h) {
      String key = String.format(Locale.ROOT, "%08d %s", h.line(), h.rule().id());
      Hit old = hits.get(key);
      if (old == null || better(h, old)) {
        hits.put(key, h);
      }
    }

    private static boolean better(Hit a, Hit b) {
      boolean ai = INPUT.equals(a.variant());
      boolean bi = INPUT.equals(b.variant());
      if (ai != bi) {
        return ai;
      }
      return a.certainty().ordinal() < b.certainty().ordinal();
    }

    private String evidence(int i) {
      String e = t.raw(i).strip().replaceAll("\\s+", " ");
      return e.length() > EVIDENCE_MAX ? e.substring(0, EVIDENCE_MAX) + "…" : e;
    }

    private String ahead(int i, int col) {
      StringBuilder sb = new StringBuilder(t.masked(i).substring(col));
      for (int j = i + 1; j < t.lines() && j <= i + 3; j++) {
        sb.append('\n').append(t.masked(j));
      }
      return sb.toString();
    }

    /** (줄, 칸)에서 시작하는 문장: 짝 맞지 않는 닫는 괄호·{@code ;}·문장 끝 줄까지. */
    private Stmt statement(int line, int col) {
      StringBuilder ms = new StringBuilder();
      StringBuilder rs = new StringBuilder();
      int[] depth = {0};
      for (int li = line; li < t.lines() && li < line + STATEMENT_LINES; li++) {
        if (stops(li, li == line ? col : 0, depth, ms, rs)) {
          break;
        }
        ms.append('\n');
        rs.append('\n');
        if (!continues(li, depth[0])) {
          break;
        }
      }
      return new Stmt(ms.toString(), rs.toString());
    }

    /** 한 줄을 문장에 붙인다. 짝 맞지 않는 닫는 괄호나 {@code ;} 에서 멈추면 true. */
    private boolean stops(int li, int from, int[] depth, StringBuilder ms, StringBuilder rs) {
      String ml = t.masked(li);
      String rl = t.raw(li);
      boolean semicolon = spec.style() != SastText.Style.PROPS;
      for (int c = Math.min(from, ml.length()); c < ml.length(); c++) {
        char ch = ml.charAt(c);
        depth[0] += "([{".indexOf(ch) >= 0 ? 1 : ")]}".indexOf(ch) >= 0 ? -1 : 0;
        if (depth[0] < 0 || semicolon && ch == ';' && depth[0] <= 0) {
          return true;
        }
        ms.append(ch);
        rs.append(c < rl.length() ? rl.charAt(c) : ' ');
      }
      return false;
    }

    private boolean continues(int li, int depth) {
      SastText.Style style = spec.style();
      if (style == SastText.Style.MARKUP || style == SastText.Style.PROPS) {
        return false;
      }
      if (depth > 0) {
        return true;
      }
      String cur = t.masked(li).strip();
      if (style == SastText.Style.PY) {
        return cur.endsWith("\\");
      }
      String next = li + 1 < t.lines() ? t.masked(li + 1).strip() : "";
      return cur.matches(".*[+=,(&|?:.]$") || next.matches("^[+.?:&|].*");
    }
  }
}
