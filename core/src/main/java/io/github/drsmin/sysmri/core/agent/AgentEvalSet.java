package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentEvalIo.Io;
import io.github.drsmin.sysmri.core.agent.AgentEvalIo.Msg;
import io.github.drsmin.sysmri.core.agent.AgentTraces.Span;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 에이전트 평가 회귀 세트(D-116): 실행 트레이스에서 실제 대화(입력·앞 대화·최종 답·도구 호출 순서·토큰·비용·시간)를 뽑아 둔 파일. Java 쪽 AS-IS 회귀
 * 테스트(D-098)와 같은 생각으로, 튜닝(모델 교체·프롬프트 변경) 전 실행이 기준이 되고 튜닝 뒤 같은 입력으로 다시 돌린 트레이스를 {@link AgentEval} 이
 * 견준다. 파일 형식 {@code sysmri-eval/1}(JSON) — 사람이 케이스를 빼거나({@code skip}) 꼭 들어갈 말({@code must})·들어가면 안
 * 되는 말({@code must_not})을 적어 넣는다.
 *
 * @param format 형식 이름
 * @param sources 기준 트레이스 파일
 * @param cases 케이스
 */
public record AgentEvalSet(String format, List<String> sources, List<Case> cases) {

  public static final String FORMAT = "sysmri-eval/1";

  public AgentEvalSet {
    sources = List.copyOf(sources);
    cases = List.copyOf(cases);
  }

  /**
   * 기준 실행 하나 = 케이스 하나.
   *
   * @param id 케이스 id(c001…)
   * @param agent 에이전트(루트 런 이름)
   * @param thread 스레드·세션
   * @param turn 몇 번째 말(메타데이터 turn, 모르면 스레드 안 순서)
   * @param input 사용자 말
   * @param history 앞 대화(사용자·AI 말만)
   * @param answer 기준 답
   * @param tools 도구 호출 순서
   * @param base 기준 실행 값
   * @param must 답에 꼭 들어갈 말(사람이 적는다)
   * @param mustNot 답에 들어가면 안 되는 말
   * @param skip 빼기
   * @param note 메모
   */
  public record Case(
      String id,
      String agent,
      String thread,
      String turn,
      String input,
      List<Msg> history,
      String answer,
      List<String> tools,
      Run base,
      List<String> must,
      List<String> mustNot,
      boolean skip,
      String note) {
    public Case {
      history = List.copyOf(history);
      tools = List.copyOf(tools);
      must = List.copyOf(must);
      mustNot = List.copyOf(mustNot);
    }
  }

  /**
   * 실행 한 번의 잰 값.
   *
   * @param trace 트레이스 id
   * @param models 모델
   * @param in 입력 토큰 합
   * @param out 출력 토큰 합
   * @param llmCalls 모델 호출 수
   * @param steps 최대 LangGraph 단계
   * @param ms 루트 시간(ms, 모르면 -1)
   * @param error 실패(없으면 빈 값)
   * @param usd 어림 비용(단가 없으면 -1)
   */
  public record Run(
      String trace,
      List<String> models,
      long in,
      long out,
      int llmCalls,
      int steps,
      double ms,
      String error,
      double usd) {
    public Run {
      models = List.copyOf(models);
    }

    public long tokens() {
      return Math.max(0, in) + Math.max(0, out);
    }
  }

  /**
   * 트레이스에서 뽑은 실행(케이스 만들기·새 실행 맞추기에 같이 쓴다).
   *
   * @param agent 루트 런 이름
   * @param caseId 메타데이터 {@code eval_case}(다시 돌린 실행이면)
   * @param thread 스레드
   * @param turn 메타데이터 turn
   * @param io 입력·출력 글
   * @param tools 도구 호출 순서
   * @param run 잰 값
   * @param start 시작(µs)
   */
  record Observed(
      String agent,
      String caseId,
      String thread,
      String turn,
      Io io,
      List<String> tools,
      Run run,
      long start) {}

  // ───────────────────────── 트레이스 → 실행 ─────────────────────────

  /** 파일들 → 실행(루트마다 하나, 시작 순). 단가는 {@code agent.price.*}·{@code cost.assume}. */
  static List<Observed> observe(List<Path> files, AgentTuningConfig cfg) {
    Map<String, Io> io = new LinkedHashMap<>();
    for (Path f : files) {
      try {
        io.putAll(AgentEvalIo.read(Files.readString(f, StandardCharsets.UTF_8)));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(f.getFileName() + ": " + e.getMessage(), e);
      }
    }
    return observe(AgentTraces.load(files), io, cfg);
  }

  static List<Observed> observe(AgentTraces t, Map<String, Io> io, AgentTuningConfig cfg) {
    Pricing price = new Pricing(cfg);
    Map<String, List<Span>> byTrace = new LinkedHashMap<>();
    for (Span s : t.spans()) {
      byTrace
          .computeIfAbsent(s.trace().isEmpty() ? s.id() : s.trace(), k -> new ArrayList<>())
          .add(s);
    }
    List<Observed> out = new ArrayList<>();
    for (List<Span> spans : byTrace.values()) {
      for (Span root : spans) {
        if (root.parent().isEmpty()) {
          out.add(observed(root, spans, io.getOrDefault(root.id(), empty()), price));
        }
      }
    }
    out.sort(Comparator.comparingLong(Observed::start));
    return out;
  }

  private static Io empty() {
    return new Io(List.of(), List.of(), Map.of());
  }

  private static Observed observed(Span root, List<Span> spans, Io io, Pricing price) {
    List<Span> sorted = new ArrayList<>(spans);
    sorted.sort(Comparator.comparingLong(Span::start));
    List<String> tools = new ArrayList<>();
    LinkedHashSet<String> models = new LinkedHashSet<>();
    long in = 0;
    long out = 0;
    int calls = 0;
    int steps = 0;
    double usd = 0;
    boolean priced = true;
    String error = root.error();
    for (Span s : sorted) {
      steps = Math.max(steps, s.step());
      if (s.kind().equals("tool")) {
        tools.add(s.name());
      } else if (s.kind().equals("llm")) {
        calls++;
        if (!s.model().isEmpty()) {
          models.add(s.model());
        }
        in += Math.max(0, s.in());
        out += Math.max(0, s.out());
        double c = price.usd(s);
        priced &= c >= 0;
        usd += Math.max(0, c);
      }
      if (error.isEmpty() && s.failed()) {
        error = s.name() + ": " + s.error();
      }
    }
    Map<String, String> md = io.meta();
    String thread =
        first(md.get("thread_id"), md.get("session_id"), md.get("conversation_id"), root.thread());
    return new Observed(
        root.name(),
        first(md.get("eval_case")),
        thread,
        first(md.get("turn")),
        io,
        tools,
        new Run(
            root.trace().isEmpty() ? root.id() : root.trace(),
            new ArrayList<>(models),
            in,
            out,
            calls,
            steps,
            root.ms(),
            oneLine(error, 200),
            priced && calls > 0 ? usd : calls == 0 ? 0 : -1),
        root.start());
  }

  /** 모델 단가(D-114 표·{@code agent.price.*}, 무료·없는 모델은 {@code cost.assume}). 못 매기면 -1. */
  static final class Pricing {
    private final AgentPrices table;
    private final AgentPrices.Match assumed;

    Pricing(AgentTuningConfig cfg) {
      table = AgentPrices.of(cfg);
      List<String> a = cfg.words("cost.assume");
      assumed = a.isEmpty() ? null : table.match(a.get(0));
    }

    double usd(Span s) {
      AgentPrices.Match m = s.model().isEmpty() ? null : table.match(s.model());
      if ((m == null || m.price().free()) && assumed != null) {
        m = assumed;
      }
      return m == null ? -1 : m.price().cost(s.in(), s.cached(), s.out());
    }
  }

  // ───────────────────────── 세트 만들기 ─────────────────────────

  /**
   * 기준 트레이스 → 세트. 사용자 말이 없는 실행(입력 글이 트레이스에 없음)은 뺀다.
   *
   * @param agent 이 낱말이 든 에이전트만(비면 전부)
   */
  public static AgentEvalSet extract(List<Path> files, AgentTuningConfig cfg, String agent) {
    List<String> names = files.stream().map(f -> f.getFileName().toString()).toList();
    return of(observe(files, cfg), names, agent);
  }

  static AgentEvalSet of(List<Observed> runs, List<String> sources, String agent) {
    String q = agent == null ? "" : agent.toLowerCase(Locale.ROOT);
    List<Case> cases = new ArrayList<>();
    Map<String, Integer> turns = new LinkedHashMap<>();
    for (Observed o : runs) {
      if (o.io().question().isBlank() || !o.agent().toLowerCase(Locale.ROOT).contains(q)) {
        continue;
      }
      int n = turns.merge(o.agent() + "\u0000" + o.thread(), 1, Integer::sum);
      cases.add(
          new Case(
              String.format("c%03d", cases.size() + 1),
              o.agent(),
              o.thread(),
              o.turn().isEmpty() ? String.valueOf(n) : o.turn(),
              o.io().question(),
              o.io().history(),
              o.io().answer(),
              o.tools(),
              o.run(),
              List.of(),
              List.of(),
              false,
              ""));
    }
    return new AgentEvalSet(FORMAT, sources, cases);
  }

  // ───────────────────────── 파일 ─────────────────────────

  public String toJson() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("format", format);
    m.put(
        "about",
        "에이전트 평가 회귀 세트(sysmri agent-eval). 케이스마다 skip(true 면 뺌)·must(답에 꼭 들어갈 말)·must_not(들어가면 안 되는 말)·note 를 고쳐 쓴다.");
    m.put("sources", sources);
    List<Object> cs = new ArrayList<>();
    for (Case c : cases) {
      Map<String, Object> x = new LinkedHashMap<>();
      x.put("id", c.id());
      x.put("agent", c.agent());
      x.put("thread", c.thread());
      x.put("turn", c.turn());
      x.put("skip", c.skip());
      x.put("must", c.must());
      x.put("must_not", c.mustNot());
      x.put("note", c.note());
      x.put("input", c.input());
      List<Object> h = new ArrayList<>();
      for (Msg msg : c.history()) {
        Map<String, Object> one = new LinkedHashMap<>();
        one.put("role", msg.role());
        one.put("content", msg.text());
        h.add(one);
      }
      x.put("history", h);
      x.put("answer", c.answer());
      x.put("tools", c.tools());
      x.put("base", runMap(c.base()));
      cs.add(x);
    }
    m.put("cases", cs);
    return TraceJson.write(m);
  }

  private static Map<String, Object> runMap(Run r) {
    Map<String, Object> b = new LinkedHashMap<>();
    b.put("trace", r.trace());
    b.put("models", r.models());
    b.put("input_tokens", r.in());
    b.put("output_tokens", r.out());
    b.put("llm_calls", r.llmCalls());
    b.put("steps", r.steps());
    b.put("ms", Math.round(r.ms()));
    b.put("usd", r.usd() < 0 ? null : r.usd());
    b.put("error", r.error());
    return b;
  }

  /** 파일 읽기. 형식이 틀리면 무엇이 틀렸는지와 함께 예외. */
  public static AgentEvalSet load(Path file) throws IOException {
    return parse(Files.readString(file, StandardCharsets.UTF_8), file.getFileName().toString());
  }

  static AgentEvalSet parse(String text, String name) {
    Map<String, Object> m;
    try {
      m = TraceJson.object(TraceJson.parse(text.strip()));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(name + ": JSON 이 아니다 — " + e.getMessage(), e);
    }
    if (!FORMAT.equals(TraceJson.text(m.get("format")))) {
      throw new IllegalArgumentException(
          name
              + ": 평가 세트 형식("
              + FORMAT
              + ")이 아니다 — sysmri agent-eval --agent-trace … --out 으로 만든다");
    }
    List<Case> cases = new ArrayList<>();
    for (Object o : TraceJson.array(m.get("cases"))) {
      Map<String, Object> c = TraceJson.object(o);
      String id = TraceJson.text(c.get("id"));
      if (id.isEmpty() || TraceJson.text(c.get("input")).isEmpty()) {
        throw new IllegalArgumentException(
            name + ": 케이스에 id·input 이 없다 (" + (cases.size() + 1) + "번째)");
      }
      List<Msg> history = new ArrayList<>();
      for (Object h : TraceJson.array(c.get("history"))) {
        Map<String, Object> hm = TraceJson.object(h);
        history.add(
            new Msg(
                AgentEvalIo.role(TraceJson.text(hm.get("role"))),
                TraceJson.text(hm.get("content"))));
      }
      Map<String, Object> b = TraceJson.object(c.get("base"));
      cases.add(
          new Case(
              id,
              TraceJson.text(c.get("agent")),
              AgentEvalIo.str(c.get("thread")),
              AgentEvalIo.str(c.get("turn")),
              TraceJson.text(c.get("input")),
              history,
              TraceJson.text(c.get("answer")),
              texts(c.get("tools")),
              new Run(
                  TraceJson.text(b.get("trace")),
                  texts(b.get("models")),
                  num(b.get("input_tokens")),
                  num(b.get("output_tokens")),
                  (int) num(b.get("llm_calls")),
                  (int) num(b.get("steps")),
                  b.get("ms") instanceof Number n ? n.doubleValue() : -1,
                  TraceJson.text(b.get("error")),
                  b.get("usd") instanceof Number n ? n.doubleValue() : -1),
              texts(c.get("must")),
              texts(c.get("must_not")),
              Boolean.TRUE.equals(c.get("skip")),
              TraceJson.text(c.get("note"))));
    }
    List<String> ids = cases.stream().map(Case::id).toList();
    if (new LinkedHashSet<>(ids).size() != ids.size()) {
      throw new IllegalArgumentException(name + ": 케이스 id 가 겹친다");
    }
    return new AgentEvalSet(FORMAT, texts(m.get("sources")), cases);
  }

  private static List<String> texts(Object o) {
    List<String> out = new ArrayList<>();
    for (Object x : TraceJson.array(o)) {
      String s = AgentEvalIo.str(x);
      if (!s.isBlank()) {
        out.add(s);
      }
    }
    return out;
  }

  private static long num(Object o) {
    return o instanceof Number n ? n.longValue() : 0;
  }

  static String oneLine(String s, int max) {
    String t = s == null ? "" : s.strip().replaceAll("\\s+", " ");
    return t.length() <= max ? t : t.substring(0, max - 1) + "…";
  }

  private static String first(String... xs) {
    for (String x : xs) {
      if (x != null && !x.isEmpty()) {
        return x;
      }
    }
    return "";
  }
}
