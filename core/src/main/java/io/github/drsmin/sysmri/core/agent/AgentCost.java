package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentMeasured.Call;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.Dist;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.Run;
import io.github.drsmin.sysmri.core.agent.AgentPrices.Match;
import io.github.drsmin.sysmri.core.agent.AgentPrices.Price;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 비용·지연 추정(D-114). 트레이스에 담긴 실행의 토큰을 단가표({@link AgentPrices})로 값을 매겨 실행(대화 한 턴) 한 번당 비용, 구간별 시간·비용
 * 비중을 내고, 두 가지 절감을 어림한다:
 *
 * <ul>
 *   <li>프롬프트 캐시: 같은 대화·노드·모델의 앞 호출 입력은 다음 호출 입력의 앞부분이다(메시지가 뒤에만 붙는다). 그 길이가 최소 캐시 길이 이상이고 간격이 캐시 유지
 *       시간 안이면 캐시 읽기 값으로 다시 매긴다. 처음 캐시에 쓰는 웃돈은 뺀다. 트레이스가 이미 캐시에서 읽었다고 적은 토큰은 빼고 센다.
 *   <li>싼 모델로 바꾸기: 평균 출력이 짧은 일(경계 {@code limit.trace.light.out})을 하는 구간만, 단가표의 대안 모델 값으로 다시 매긴다.
 *       품질은 재지 않았으므로 늘 "평가 세트로 확인한 뒤" 다.
 * </ul>
 *
 * 값은 모두 어림이다 — 트레이스에 담긴 실행만 보고, 단가표 기준일 이후 값이 바뀌었을 수 있고, 지역·약정 할인·배치 요금은 넣지 않았다.
 *
 * @param priceDate 단가 기본표 기준일
 * @param krw 원/달러(0 이면 원을 안 적는다)
 * @param monthlyRuns 한 달 실행 수(0 이면 월 추정을 안 한다)
 * @param assume 단가 없는·무료 모델을 매길 모델(없으면 빈 값)
 * @param models 모델별 단가·토큰·비용
 * @param agents 에이전트별 실행당 비용·지연 구성
 * @param segments 구간(노드×모델·도구)별 시간·비용
 * @param savings 절감 어림(큰 것부터)
 * @param unpriced 단가를 못 찾은 모델(비용 0 으로 셈)
 */
public record AgentCost(
    String priceDate,
    double krw,
    long monthlyRuns,
    String assume,
    List<ModelCost> models,
    List<AgentCostStat> agents,
    List<Segment> segments,
    List<Saving> savings,
    List<String> unpriced) {

  public AgentCost {
    models = List.copyOf(models);
    agents = List.copyOf(agents);
    segments = List.copyOf(segments);
    savings = List.copyOf(savings);
    unpriced = List.copyOf(unpriced);
  }

  /** 모델 하나. {@code how} = 그대로·앞부분·무료·가정(모델). */
  public record ModelCost(
      String model,
      String key,
      String how,
      Price price,
      int calls,
      long in,
      long cached,
      long out,
      double usd) {}

  /**
   * 에이전트 하나.
   *
   * @param perRun 실행마다 비용(USD)
   * @param ms 실행마다 시간
   * @param llmMs 실행마다 모델 호출 시간 합
   * @param toolMs 실행마다 도구 시간 합
   */
  public record AgentCostStat(
      String agent, List<Double> perRun, List<Double> ms, List<Double> llmMs, List<Double> toolMs) {
    public AgentCostStat {
      perRun = List.copyOf(perRun);
      ms = List.copyOf(ms);
      llmMs = List.copyOf(llmMs);
      toolMs = List.copyOf(toolMs);
    }

    public int runs() {
      return perRun.size();
    }

    public double total() {
      return perRun.stream().mapToDouble(Double::doubleValue).sum();
    }

    public Dist cost() {
      return Dist.of(perRun);
    }

    /** 실행 시간 합 중 모델·도구 몫(병렬 호출은 겹쳐 1 을 넘을 수 있어 1 로 자른다). */
    public double share(List<Double> part) {
      double all = ms.stream().filter(x -> x > 0).mapToDouble(Double::doubleValue).sum();
      double p = part.stream().mapToDouble(Double::doubleValue).sum();
      return all <= 0 ? -1 : Math.min(1, p / all);
    }
  }

  /**
   * 구간 하나: 노드×모델(llm) 또는 도구(tool).
   *
   * @param timeShare 에이전트 실행 시간 합 중 이 구간 몫(모르면 -1)
   * @param costShare 에이전트 비용 중 이 구간 몫(llm 만, 모르면 -1)
   */
  public record Segment(
      String agent,
      String kind,
      String node,
      String what,
      int calls,
      Dist ms,
      double timeShare,
      double usd,
      double costShare,
      long in,
      long out,
      int runs) {
    /** 출력 토큰/초(llm). */
    public double outPerSec() {
      double sec = ms.avg() * ms.n() / 1000.0;
      return kind.equals("llm") && sec > 0 && out > 0 ? out / sec : -1;
    }
  }

  /**
   * 절감 어림 하나.
   *
   * @param kind {@code cache}·{@code model}
   * @param to 바꿀 모델(cache 면 빈 값)
   * @param tokens cache: 캐시로 읽을 수 있는 입력 토큰 · model: 출력 토큰 평균
   * @param before 지금 비용(이 구간, 트레이스 전체)
   * @param after 바꾼 뒤 비용
   */
  public record Saving(
      String kind,
      String agent,
      String node,
      String model,
      String to,
      int calls,
      long tokens,
      double before,
      double after,
      int runs) {
    public double saved() {
      return before - after;
    }

    public double perRun() {
      return runs <= 0 ? 0 : saved() / runs;
    }
  }

  public static AgentCost none() {
    return new AgentCost("", 0, 0, "", List.of(), List.of(), List.of(), List.of(), List.of());
  }

  public boolean isEmpty() {
    return agents.isEmpty();
  }

  /** 모든 에이전트 비용 합(USD). */
  public double total() {
    return agents.stream().mapToDouble(AgentCostStat::total).sum();
  }

  public int runs() {
    return agents.stream().mapToInt(AgentCostStat::runs).sum();
  }

  /** 절감 합(종류별, USD). 같은 구간의 캐시와 모델 교체는 겹치므로 더하지 않는다. */
  public double saved(String kind) {
    return savings.stream().filter(s -> s.kind().equals(kind)).mapToDouble(Saving::saved).sum();
  }

  // ───────────────────────── 만들기 ─────────────────────────

  static AgentCost of(AgentMeasured m, AgentTuningConfig cfg) {
    AgentPrices table = AgentPrices.of(cfg);
    String assume = String.join(",", cfg.words("cost.assume"));
    Pricer pricer = new Pricer(table, assume);
    double lightOut = cfg.limit("limit.trace.light.out", 200);
    long cacheMin = (long) cfg.limit("cost.cache.min", 1024);
    double ttlSec = cfg.limit("cost.cache.ttl", 300);

    Map<String, List<Run>> byAgent = new LinkedHashMap<>();
    m.runs().forEach(r -> byAgent.computeIfAbsent(r.agent(), k -> new ArrayList<>()).add(r));
    List<AgentCostStat> agents = new ArrayList<>();
    List<Segment> segments = new ArrayList<>();
    List<Saving> savings = new ArrayList<>();
    for (Map.Entry<String, List<Run>> e : byAgent.entrySet()) {
      AgentCostStat st = agentStat(e.getKey(), e.getValue(), pricer);
      agents.add(st);
      segments.addAll(segments(st, e.getValue(), pricer));
      savings.addAll(cacheSavings(e.getKey(), e.getValue(), pricer, cacheMin, ttlSec));
      savings.addAll(modelSavings(e.getKey(), e.getValue(), pricer, lightOut));
    }
    savings.sort(Comparator.comparingDouble(Saving::saved).reversed());
    segments.sort(
        Comparator.comparing(Segment::agent)
            .thenComparing(Comparator.comparingDouble(Segment::timeShare).reversed()));
    return new AgentCost(
        table.date(),
        cfg.limit("cost.krw", 0),
        (long) cfg.limit("cost.runs", 0),
        assume,
        pricer.models(m.runs()),
        agents,
        segments,
        savings,
        new ArrayList<>(pricer.unpriced));
  }

  private static AgentCostStat agentStat(String agent, List<Run> runs, Pricer p) {
    List<Double> cost = new ArrayList<>();
    List<Double> ms = new ArrayList<>();
    List<Double> llm = new ArrayList<>();
    List<Double> tool = new ArrayList<>();
    for (Run r : runs) {
      double c = 0;
      double lm = 0;
      double tm = 0;
      for (Call k : r.calls()) {
        if (k.kind().equals("llm")) {
          c += p.cost(k);
          lm += Math.max(0, k.ms());
        } else {
          tm += Math.max(0, k.ms());
        }
      }
      cost.add(c);
      ms.add(r.ms());
      llm.add(lm);
      tool.add(tm);
    }
    return new AgentCostStat(agent, cost, ms, llm, tool);
  }

  private static List<Segment> segments(AgentCostStat st, List<Run> runs, Pricer p) {
    Map<String, List<Call>> by = new TreeMap<>();
    for (Run r : runs) {
      for (Call k : r.calls()) {
        String key =
            k.kind().equals("llm")
                ? "llm\u0000" + k.node() + "\u0000" + k.model()
                : "tool\u0000" + k.node() + "\u0000" + k.name();
        by.computeIfAbsent(key, x -> new ArrayList<>()).add(k);
      }
    }
    double allMs = st.ms().stream().filter(x -> x > 0).mapToDouble(Double::doubleValue).sum();
    double allUsd = st.total();
    List<Segment> out = new ArrayList<>();
    by.forEach(
        (key, calls) -> {
          String[] k = key.split("\u0000", -1);
          boolean llm = k[0].equals("llm");
          double ms = calls.stream().mapToDouble(c -> Math.max(0, c.ms())).sum();
          double usd = llm ? calls.stream().mapToDouble(p::cost).sum() : 0;
          out.add(
              new Segment(
                  st.agent(),
                  k[0],
                  k[1],
                  k[2],
                  calls.size(),
                  Dist.of(calls.stream().map(Call::ms).toList()),
                  allMs <= 0 ? -1 : ms / allMs,
                  usd,
                  llm && allUsd > 0 ? usd / allUsd : -1,
                  calls.stream().mapToLong(c -> Math.max(0, c.in())).sum(),
                  calls.stream().mapToLong(c -> Math.max(0, c.out())).sum(),
                  runs.size()));
        });
    return out;
  }

  /** 같은 대화·노드·모델 안 앞 호출 입력 = 다음 호출의 캐시 가능한 앞부분. */
  private static List<Saving> cacheSavings(
      String agent, List<Run> runs, Pricer p, long min, double ttlSec) {
    Map<String, List<Call>> chains = new LinkedHashMap<>();
    for (Run r : runs) {
      for (Call k : r.calls()) {
        if (k.kind().equals("llm") && k.in() > 0) {
          chains
              .computeIfAbsent(
                  r.thread() + "\u0000" + k.node() + "\u0000" + k.model(), x -> new ArrayList<>())
              .add(k);
        }
      }
    }
    Map<String, double[]> acc = new TreeMap<>(); // node\0model → calls, tokens, before, after
    chains.forEach(
        (key, calls) -> {
          calls.sort(Comparator.comparingLong(Call::start));
          String[] k = key.split("\u0000", -1);
          Price price = p.price(k[2]);
          if (price == null) {
            return;
          }
          walk(
              calls,
              price,
              min,
              ttlSec,
              acc.computeIfAbsent(k[1] + "\u0000" + k[2], x -> new double[4]));
        });
    List<Saving> out = new ArrayList<>();
    acc.forEach(
        (key, a) -> {
          String[] k = key.split("\u0000", -1);
          if (a[1] > 0 && a[2] - a[3] > 0) {
            out.add(
                new Saving(
                    "cache",
                    agent,
                    k[0],
                    k[1],
                    "",
                    (int) a[0],
                    (long) a[1],
                    a[2],
                    a[3],
                    runs.size()));
          }
        });
    return out;
  }

  /** 사슬 하나를 돌며 a = {캐시 걸린 호출, 캐시로 읽을 토큰, 지금 비용, 캐시 뒤 비용} 에 더한다. */
  private static void walk(List<Call> calls, Price price, long min, double ttlSec, double[] a) {
    long prevReuse = 0;
    for (int i = 0; i < calls.size(); i++) {
      Call c = calls.get(i);
      long reuse = i == 0 ? 0 : reuse(calls.get(i - 1), c, min, ttlSec);
      long already = Math.max(0, c.cached());
      long fresh = Math.max(0, reuse - already);
      double before = price.cost(c.in(), already, c.out());
      double after = before;
      if (fresh > 0) {
        long written = Math.max(0, reuse - prevReuse);
        after =
            before
                - fresh * (price.in() - price.cacheRead()) / 1e6
                + written * Math.max(0, price.cacheWrite() - price.in()) / 1e6;
        a[0]++;
        a[1] += fresh;
      }
      a[2] += before;
      a[3] += after;
      prevReuse = reuse;
    }
  }

  /** 앞 호출 입력이 캐시 유지 시간 안이고 최소 길이 이상이면 그 길이(다음 호출과 겹치는 앞부분). */
  private static long reuse(Call prev, Call c, long min, double ttlSec) {
    long gapUs = c.start() - (prev.start() + (long) (Math.max(0, prev.ms()) * 1000));
    boolean inTime = c.start() == 0 || prev.start() == 0 || gapUs <= ttlSec * 1e6;
    long prefix = Math.min(prev.in(), c.in());
    return inTime && prefix >= min ? prefix : 0;
  }

  /** 출력이 짧은 구간의 모델을 단가표 대안으로 바꿨을 때. */
  private static List<Saving> modelSavings(
      String agent, List<Run> runs, Pricer p, double lightOut) {
    Map<String, List<Call>> by = new TreeMap<>();
    for (Run r : runs) {
      for (Call k : r.calls()) {
        if (k.kind().equals("llm")) {
          by.computeIfAbsent(k.node() + "\u0000" + k.model(), x -> new ArrayList<>()).add(k);
        }
      }
    }
    List<Saving> out = new ArrayList<>();
    by.forEach(
        (key, calls) -> {
          String[] k = key.split("\u0000", -1);
          Price now = p.price(k[1]);
          if (now == null || now.alt().isEmpty()) {
            return;
          }
          Match alt = p.table.match(now.alt());
          long outTok = calls.stream().mapToLong(c -> Math.max(0, c.out())).sum();
          long avgOut = outTok / calls.size();
          if (alt == null || avgOut > lightOut) {
            return;
          }
          double before = calls.stream().mapToDouble(p::cost).sum();
          double after =
              calls.stream().mapToDouble(c -> alt.price().cost(c.in(), 0, c.out())).sum();
          if (before - after > 0) {
            out.add(
                new Saving(
                    "model",
                    agent,
                    k[0],
                    k[1],
                    alt.key(),
                    calls.size(),
                    avgOut,
                    before,
                    after,
                    runs.size()));
          }
        });
    return out;
  }

  /** 모델 이름 → 단가(가정 모델 포함). 못 찾은 이름을 모은다. */
  private static final class Pricer {
    final AgentPrices table;
    final Match assumed;
    final Map<String, Match> cache = new LinkedHashMap<>();
    final TreeSet<String> unpriced = new TreeSet<>();

    Pricer(AgentPrices table, String assume) {
      this.table = table;
      if (assume.isEmpty()) {
        this.assumed = null;
      } else {
        Match a = table.match(assume);
        if (a == null || a.price().free()) {
          throw new IllegalArgumentException(
              "agent.cost.assume 의 모델 단가를 못 찾았다: " + assume + " (단가표나 agent.price.<모델> 에 있어야 한다)");
        }
        this.assumed = a;
      }
    }

    Match match(String model) {
      return cache.computeIfAbsent(
          model,
          k -> {
            Match got = table.match(k);
            if ((got == null || got.price().free()) && assumed != null) {
              return new Match(k, assumed.key(), "가정(" + assumed.key() + ")", assumed.price());
            }
            if (got == null) {
              unpriced.add(k);
            }
            return got;
          });
    }

    Price price(String model) {
      Match got = match(model);
      return got == null ? null : got.price();
    }

    double cost(Call c) {
      Price pr = price(c.model());
      return pr == null ? 0 : pr.cost(c.in(), c.cached(), c.out());
    }

    List<ModelCost> models(List<Run> runs) {
      Map<String, List<Call>> by = new TreeMap<>();
      runs.forEach(
          r ->
              r.calls().stream()
                  .filter(c -> c.kind().equals("llm"))
                  .forEach(c -> by.computeIfAbsent(c.model(), x -> new ArrayList<>()).add(c)));
      List<ModelCost> out = new ArrayList<>();
      by.forEach(
          (model, calls) -> {
            Match mt = match(model);
            out.add(
                new ModelCost(
                    model,
                    mt == null ? "" : mt.key(),
                    mt == null ? "단가 없음" : mt.how(),
                    mt == null ? null : mt.price(),
                    calls.size(),
                    calls.stream().mapToLong(c -> Math.max(0, c.in())).sum(),
                    calls.stream().mapToLong(c -> Math.max(0, c.cached())).sum(),
                    calls.stream().mapToLong(c -> Math.max(0, c.out())).sum(),
                    calls.stream().mapToDouble(this::cost).sum()));
          });
      return out;
    }
  }
}
