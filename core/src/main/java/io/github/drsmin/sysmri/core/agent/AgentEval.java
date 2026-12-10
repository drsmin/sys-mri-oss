package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentEvalSet.Case;
import io.github.drsmin.sysmri.core.agent.AgentEvalSet.Observed;
import io.github.drsmin.sysmri.core.agent.AgentEvalSet.Run;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 평가 회귀 비교(D-116): 평가 세트({@link AgentEvalSet})의 케이스마다 튜닝 뒤 다시 돌린 실행을 찾아 답·도구 순서·실패·비용·지연을 견준다. 맞추기는
 * 메타데이터 {@code eval_case}(다시 돌리는 틀이 싣는다) → 같은 에이전트·같은 사용자 말·같은 앞 대화 길이 순.
 *
 * <p>답: 꼭/금지 말 → 정확 일치(빈칸 무시) → 글자 두 개씩 겹침(Dice) {@code eval.similar} 이상 → 그래도 다르면 LLM 판정({@link
 * Judge}, 선택). 판정이 없으면 "확인 필요" — 사람이 본다. 도구({@code eval.tools} = order·set·off): 빠진 도구·순서 바뀜은 "확인
 * 필요"(좋아진 것일 수 있다). 비용·지연은 비율이 {@code eval.cost.worse}·{@code eval.latency.worse} 를 넘으면 나빠짐, 그 역수
 * 밑이면 좋아짐(지연은 차이가 {@code eval.latency.min.ms} 넘을 때만).
 *
 * @param set 평가 세트
 * @param sources 새 트레이스 파일
 * @param judge LLM 판정 이름(없으면 빈 값)
 * @param results 케이스별 결과(세트 순)
 * @param unmatched 어느 케이스에도 안 맞은 새 실행 수
 */
public record AgentEval(
    AgentEvalSet set, List<String> sources, String judge, List<Result> results, int unmatched) {

  public AgentEval {
    sources = List.copyOf(sources);
    results = List.copyOf(results);
  }

  /** 판정 수준(나쁜 것부터). */
  public enum Level {
    WORSE("나빠짐"),
    CHECK("확인 필요"),
    MISSING("실행 없음"),
    BETTER("좋아짐"),
    SAME("같음"),
    SKIPPED("뺌");

    private final String label;

    Level(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  /** 한 축의 판정: 답·도구·실패·비용·지연. */
  public record Check(String axis, Level level, String text) {}

  /**
   * 케이스 하나의 결과.
   *
   * @param c 케이스
   * @param after 새 실행(없으면 null)
   * @param answer 새 답
   * @param tools 새 도구 순서
   * @param similarity 답 글자 겹침(0~1, 비교 안 했으면 -1)
   * @param checks 축별 판정
   */
  public record Result(
      Case c, Run after, String answer, List<String> tools, double similarity, List<Check> checks) {
    public Result {
      tools = List.copyOf(tools);
      checks = List.copyOf(checks);
    }

    /** 가장 나쁜 축. 실행 없음·뺌은 그대로. */
    public Level level() {
      if (c.skip()) {
        return Level.SKIPPED;
      }
      if (after == null) {
        return Level.MISSING;
      }
      Level worst = Level.SAME;
      for (Check k : checks) {
        if (k.level().ordinal() < worst.ordinal()) {
          worst = k.level();
        }
      }
      return worst;
    }

    /** 같음이 아닌 축의 글. */
    public String reasons() {
      List<String> out = new ArrayList<>();
      checks.stream()
          .filter(k -> k.level() != Level.SAME)
          .forEach(k -> out.add(k.axis() + ": " + k.text()));
      return String.join(" · ", out);
    }
  }

  /** 답 의미 판정(선택, 예 OpenRouter 무료 모델). core 는 LLM 을 모른다 — app 이 꽂는다. */
  public interface Judge {
    /**
     * @return 판정
     * @throws IOException 호출 실패(결과는 "확인 필요"로 남는다)
     */
    Verdict judge(String question, String expected, String actual) throws IOException;

    String name();
  }

  /**
   * @param level SAME·BETTER·WORSE
   * @param reason 한 줄 이유
   */
  public record Verdict(Level level, String reason) {}

  /** 비교 경계. */
  record Limits(
      double similar, double costWorse, double latencyWorse, double latencyMinMs, String tools) {
    static Limits of(AgentTuningConfig cfg) {
      List<String> t = cfg.words("eval.tools");
      return new Limits(
          cfg.limit("eval.similar", 0.6),
          cfg.limit("eval.cost.worse", 1.2),
          cfg.limit("eval.latency.worse", 1.5),
          cfg.limit("eval.latency.min.ms", 1000),
          t.isEmpty() ? "order" : t.get(0));
    }
  }

  // ───────────────────────── 견주기 ─────────────────────────

  /** 새 트레이스 파일들로 견준다. judge 는 null 이면 쓰지 않는다. */
  public static AgentEval compare(
      AgentEvalSet set, List<Path> files, AgentTuningConfig cfg, Judge judge) {
    return compare(
        set,
        files.stream().map(f -> f.getFileName().toString()).toList(),
        AgentEvalSet.observe(files, cfg),
        cfg,
        judge);
  }

  static AgentEval compare(
      AgentEvalSet set,
      List<String> sources,
      List<Observed> runs,
      AgentTuningConfig cfg,
      Judge judge) {
    Limits lim = Limits.of(cfg);
    Set<Integer> used = new HashSet<>();
    Map<String, Integer> byId = new LinkedHashMap<>();
    for (int i = 0; i < runs.size(); i++) {
      if (!runs.get(i).caseId().isEmpty()) {
        byId.putIfAbsent(runs.get(i).caseId(), i);
      }
    }
    List<Result> out = new ArrayList<>();
    for (Case c : set.cases()) {
      if (c.skip()) {
        out.add(new Result(c, null, "", List.of(), -1, List.of()));
        continue;
      }
      Integer hit = byId.get(c.id());
      if (hit == null || used.contains(hit)) {
        hit = find(c, runs, used);
      }
      if (hit == null) {
        out.add(new Result(c, null, "", List.of(), -1, List.of()));
        continue;
      }
      used.add(hit);
      out.add(judge(c, runs.get(hit), lim, judge));
    }
    int unmatched = 0;
    for (int i = 0; i < runs.size(); i++) {
      if (!used.contains(i) && !runs.get(i).io().question().isBlank()) {
        unmatched++;
      }
    }
    return new AgentEval(set, sources, judge == null ? "" : judge.name(), out, unmatched);
  }

  private static Integer find(Case c, List<Observed> runs, Set<Integer> used) {
    String q = norm(c.input());
    for (int i = 0; i < runs.size(); i++) {
      Observed o = runs.get(i);
      if (!used.contains(i)
          && (c.agent().isEmpty() || c.agent().equals(o.agent()))
          && norm(o.io().question()).equals(q)
          && o.io().history().size() == c.history().size()
          && (o.caseId().isEmpty() || o.caseId().equals(c.id()))) {
        return i;
      }
    }
    return null;
  }

  private static Result judge(Case c, Observed o, Limits lim, Judge judge) {
    List<Check> checks = new ArrayList<>();
    Run b = c.base();
    Run a = o.run();
    // 실패
    if (!a.error().isEmpty() && b.error().isEmpty()) {
      checks.add(new Check("실패", Level.WORSE, "새로 실패 — " + a.error()));
    } else if (a.error().isEmpty() && !b.error().isEmpty()) {
      checks.add(new Check("실패", Level.BETTER, "기준은 실패했는데 이번엔 끝까지 돌았다"));
    } else if (!a.error().isEmpty()) {
      checks.add(new Check("실패", Level.SAME, "둘 다 실패"));
    }
    String answer = o.io().answer();
    double[] sim = {-1};
    checks.add(answer(c, answer, sim, lim, judge));
    Check t = tools(c.tools(), o.tools(), lim.tools());
    if (t != null) {
      checks.add(t);
    }
    checks.add(cost(b, a, lim));
    Check l = latency(b, a, lim);
    if (l != null) {
      checks.add(l);
    }
    return new Result(c, a, answer, o.tools(), sim[0], checks);
  }

  private static Check answer(Case c, String now, double[] sim, Limits lim, Judge judge) {
    String axis = "답";
    if (now.isBlank()) {
      return c.answer().isBlank()
          ? new Check(axis, Level.SAME, "둘 다 답 없음")
          : new Check(axis, Level.WORSE, "빈 답");
    }
    Check words = words(c, now);
    if (words != null) {
      return words;
    }
    if (c.answer().isBlank()) {
      return new Check(axis, Level.CHECK, "기준 답이 없다(기준 실행 실패 등) — 새 답을 사람이 본다");
    }
    if (norm(now).equals(norm(c.answer()))) {
      sim[0] = 1;
      return new Check(axis, Level.SAME, "같음");
    }
    sim[0] = similarity(c.answer(), now);
    String s = String.format(Locale.ROOT, "%.2f", sim[0]);
    if (sim[0] >= lim.similar()) {
      return new Check(axis, Level.SAME, "비슷(겹침 " + s + ")");
    }
    if (judge == null) {
      return new Check(axis, Level.CHECK, "달라짐(겹침 " + s + ") — 사람이 보거나 --llm 판정");
    }
    try {
      Verdict v = judge.judge(c.input(), c.answer(), now);
      return new Check(
          axis, v.level(), "LLM 판정 " + v.level().label() + "(겹침 " + s + "): " + v.reason());
    } catch (IOException | RuntimeException e) {
      return new Check(
          axis,
          Level.CHECK,
          "달라짐(겹침 " + s + "), LLM 판정 실패: " + AgentEvalSet.oneLine(e.getMessage(), 120));
    }
  }

  /** 꼭 들어갈 말·금지 말. 다 지키면 null. */
  private static Check words(Case c, String now) {
    String low = now.toLowerCase(Locale.ROOT);
    List<String> missing =
        c.must().stream().filter(w -> !low.contains(w.toLowerCase(Locale.ROOT))).toList();
    List<String> banned =
        c.mustNot().stream().filter(w -> low.contains(w.toLowerCase(Locale.ROOT))).toList();
    if (missing.isEmpty() && banned.isEmpty()) {
      return null;
    }
    List<String> parts = new ArrayList<>();
    if (!missing.isEmpty()) {
      parts.add("꼭 들어갈 말 없음 " + missing);
    }
    if (!banned.isEmpty()) {
      parts.add("금지 말 있음 " + banned);
    }
    return new Check("답", Level.WORSE, String.join(", ", parts));
  }

  static Check tools(List<String> before, List<String> after, String mode) {
    if (mode.equals("off")) {
      return null;
    }
    String axis = "도구";
    if (before.equals(after)) {
      return new Check(
          axis, Level.SAME, before.isEmpty() ? "둘 다 안 씀" : "같은 순서 " + before.size() + "번");
    }
    Set<String> b = new java.util.TreeSet<>(before);
    Set<String> a = new java.util.TreeSet<>(after);
    List<String> gone = b.stream().filter(x -> !a.contains(x)).toList();
    List<String> added = a.stream().filter(x -> !b.contains(x)).toList();
    String counts = " (호출 " + before.size() + "→" + after.size() + "번)";
    if (!gone.isEmpty() || !added.isEmpty()) {
      return new Check(
          axis,
          Level.CHECK,
          (gone.isEmpty() ? "" : "빠짐 " + gone)
              + (added.isEmpty() ? "" : (gone.isEmpty() ? "" : ", ") + "새로 씀 " + added)
              + counts);
    }
    if (mode.equals("set")) {
      return new Check(axis, Level.SAME, "같은 도구" + counts);
    }
    if (dedupe(before).equals(dedupe(after))) {
      return new Check(
          axis,
          after.size() < before.size() ? Level.BETTER : Level.SAME,
          "같은 순서, 반복 수만 다름" + counts);
    }
    return new Check(axis, Level.CHECK, "순서 바뀜 " + before + " → " + after);
  }

  /** 이어 나온 같은 이름을 하나로. */
  private static List<String> dedupe(List<String> xs) {
    List<String> out = new ArrayList<>();
    for (String x : xs) {
      if (out.isEmpty() || !out.get(out.size() - 1).equals(x)) {
        out.add(x);
      }
    }
    return out;
  }

  private static Check cost(Run b, Run a, Limits lim) {
    boolean money = b.usd() > 0 && a.usd() >= 0;
    double before = money ? b.usd() : b.tokens();
    double after = money ? a.usd() : a.tokens();
    String unit = money ? "" : " 토큰";
    String text =
        (money
            ? usd(before) + " → " + usd(after)
            : AgentTraceChecks.n((long) before) + " → " + AgentTraceChecks.n((long) after) + unit);
    if (before <= 0) {
      return new Check("비용", Level.SAME, text + " (기준 0, 비율 없음)");
    }
    double r = after / before;
    String pct = String.format(Locale.ROOT, " (%.2f배)", r);
    if (r > lim.costWorse()) {
      return new Check("비용", Level.WORSE, text + pct);
    }
    if (r < 1 / lim.costWorse()) {
      return new Check("비용", Level.BETTER, text + pct);
    }
    return new Check("비용", Level.SAME, text + pct);
  }

  private static Check latency(Run b, Run a, Limits lim) {
    if (b.ms() <= 0 || a.ms() < 0) {
      return null;
    }
    double r = a.ms() / b.ms();
    String text =
        String.format(Locale.ROOT, "%.1f초 → %.1f초 (%.2f배)", b.ms() / 1000, a.ms() / 1000, r);
    boolean big = Math.abs(a.ms() - b.ms()) >= lim.latencyMinMs();
    if (big && r > lim.latencyWorse()) {
      return new Check("지연", Level.WORSE, text);
    }
    if (big && r < 1 / lim.latencyWorse()) {
      return new Check("지연", Level.BETTER, text);
    }
    return new Check("지연", Level.SAME, text);
  }

  static String usd(double d) {
    return d < 0.01
        ? String.format(Locale.ROOT, "$%.5f", d)
        : String.format(Locale.ROOT, "$%.4f", d);
  }

  /** 빈칸 묶기·앞뒤 자르기. */
  static String norm(String s) {
    return s == null ? "" : s.strip().replaceAll("\\s+", " ");
  }

  /** 글자 두 개씩(빈칸 빼고 소문자) Dice 계수. */
  static double similarity(String x, String y) {
    List<String> a = bigrams(x);
    List<String> b = bigrams(y);
    if (a.isEmpty() && b.isEmpty()) {
      return 1;
    }
    if (a.isEmpty() || b.isEmpty()) {
      return 0;
    }
    Map<String, Integer> count = new LinkedHashMap<>();
    a.forEach(g -> count.merge(g, 1, Integer::sum));
    int hit = 0;
    for (String g : b) {
      Integer n = count.get(g);
      if (n != null && n > 0) {
        hit++;
        count.put(g, n - 1);
      }
    }
    return 2.0 * hit / (a.size() + b.size());
  }

  private static List<String> bigrams(String s) {
    String t = s.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    List<String> out = new ArrayList<>();
    for (int i = 0; i + 1 < t.length(); i++) {
      out.add(t.substring(i, i + 2));
    }
    if (out.isEmpty() && !t.isEmpty()) {
      out.add(t);
    }
    return out;
  }

  // ───────────────────────── 모으기 ─────────────────────────

  public long count(Level l) {
    return results.stream().filter(r -> r.level() == l).count();
  }

  /** 회귀(나빠짐)가 있나. */
  public boolean regressed() {
    return count(Level.WORSE) > 0;
  }
}
