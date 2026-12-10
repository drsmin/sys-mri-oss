package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentCost.AgentCostStat;
import io.github.drsmin.sysmri.core.agent.AgentCost.ModelCost;
import io.github.drsmin.sysmri.core.agent.AgentCost.Saving;
import io.github.drsmin.sysmri.core.agent.AgentCost.Segment;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.Dist;
import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 비용·지연 추정(D-114) → 표(결과서·md·xlsx)·JSON(MCP {@code agent_cost}). 같은 값을 한 곳에서 만든다. */
public final class AgentCostMaps {

  private AgentCostMaps() {}

  /** 표들: 에이전트 실행당 · 절감 어림 · 구간별 지연·비용 · 모델 단가. 빈 표는 뺀다. */
  public static List<Sheet> sheets(AgentCost c) {
    List<Sheet> out = new ArrayList<>();
    if (c.isEmpty()) {
      return out;
    }
    out.add(agentSheet(c));
    if (!c.savings().isEmpty()) {
      out.add(savingSheet(c));
    }
    out.add(segmentSheet(c));
    out.add(modelSheet(c));
    return out;
  }

  /** 한 줄 요약(CLI·결과서 문장 자리). */
  public static String summary(AgentCost c) {
    if (c.isEmpty()) {
      return "";
    }
    double total = c.total();
    double avg = c.runs() == 0 ? 0 : total / c.runs();
    StringBuilder sb = new StringBuilder();
    sb.append("실행 ").append(c.runs()).append("번, 실행당 평균 ").append(money(avg, c.krw()));
    sb.append(", 1천 회당 ").append(money(avg * 1000, c.krw()));
    if (c.monthlyRuns() > 0) {
      sb.append(", 월 ")
          .append(AgentTraceChecks.n(c.monthlyRuns()))
          .append("회면 ")
          .append(money(avg * c.monthlyRuns(), c.krw()));
    }
    savingText(c, total, sb);
    if (total == 0 && c.unpriced().isEmpty()) {
      sb.append(". 무료 모델뿐이라 0 이다 — 기준 파일 agent.cost.assume = <운영에서 쓸 모델> 로 매겨 본다");
    }
    if (!c.unpriced().isEmpty()) {
      sb.append(". 단가 없는 모델 ").append(String.join(", ", c.unpriced())).append(" 은 0 으로 셌다");
    }
    return sb.toString();
  }

  private static void savingText(AgentCost c, double total, StringBuilder sb) {
    if (total > 0) {
      double cache = c.saved("cache");
      double model = c.saved("model");
      if (cache > 0) {
        sb.append(". 프롬프트 캐시로 ").append(AgentTraceChecks.pct(cache / total));
      }
      if (model > 0) {
        sb.append(cache > 0 ? ", " : ". ")
            .append("가벼운 구간을 싼 모델로 바꾸면 ")
            .append(AgentTraceChecks.pct(model / total));
      }
      if (cache > 0 || model > 0) {
        sb.append(" 줄어든다(어림, 둘은 겹친다)");
      }
    }
  }

  private static Sheet agentSheet(AgentCost c) {
    List<List<String>> rows = new ArrayList<>();
    for (AgentCostStat a : c.agents()) {
      Dist d = a.cost();
      Dist t = Dist.of(a.ms());
      double avg = a.runs() == 0 ? 0 : a.total() / a.runs();
      List<String> r = new ArrayList<>();
      r.add(a.agent());
      r.add(String.valueOf(a.runs()));
      r.add(money(avg, c.krw()));
      r.add(money(d.p95(), c.krw()));
      r.add(money(d.max(), c.krw()));
      r.add(money(avg * 1000, c.krw()));
      if (c.monthlyRuns() > 0) {
        r.add(money(avg * c.monthlyRuns(), c.krw()));
      }
      r.add(AgentTraceChecks.sec(t.avg()) + " / " + AgentTraceChecks.sec(t.p95()));
      r.add(share(a.share(a.llmMs())));
      r.add(share(a.share(a.toolMs())));
      rows.add(r);
    }
    List<String> head = new ArrayList<>(List.of("에이전트", "실행", "실행당 평균", "p95", "최대", "1천 회당"));
    if (c.monthlyRuns() > 0) {
      head.add("월 " + AgentTraceChecks.n(c.monthlyRuns()) + "회");
    }
    head.addAll(List.of("시간 평균 / p95", "모델 대기", "도구"));
    return new Sheet(
        "비용: 실행(대화 한 턴)당",
        "트레이스 토큰 × 단가표"
            + priceNote(c)
            + ". 모델 대기·도구 = 실행 시간 중 모델 호출·도구 실행에 쓴 몫(병렬 호출이 겹치면 실제보다 크다).",
        head,
        rows);
  }

  private static Sheet savingSheet(AgentCost c) {
    List<List<String>> rows = new ArrayList<>();
    for (Saving s : c.savings()) {
      boolean cache = s.kind().equals("cache");
      List<String> r = new ArrayList<>();
      r.add(cache ? "프롬프트 캐시" : "싼 모델 → " + s.to());
      r.add(s.agent());
      r.add(s.node().isEmpty() ? "(노드 모름)" : s.node());
      r.add(s.model());
      r.add(String.valueOf(s.calls()));
      r.add(
          cache
              ? "캐시로 읽을 입력 " + AgentTraceChecks.n(s.tokens()) + " 토큰"
              : "평균 출력 " + AgentTraceChecks.n(s.tokens()) + " 토큰");
      r.add(money(s.before(), c.krw()));
      r.add(money(s.after(), c.krw()));
      r.add(s.before() <= 0 ? "" : AgentTraceChecks.pct(s.saved() / s.before()));
      r.add(money(s.perRun() * 1000, c.krw()));
      if (c.monthlyRuns() > 0) {
        r.add(money(s.perRun() * c.monthlyRuns(), c.krw()));
      }
      rows.add(r);
    }
    List<String> head =
        new ArrayList<>(
            List.of(
                "방법", "에이전트", "노드", "모델", "해당 호출", "근거", "지금(트레이스)", "바꾼 뒤", "절감률", "1천 회당 절감"));
    if (c.monthlyRuns() > 0) {
      head.add("월 절감");
    }
    return new Sheet(
        "비용: 절감 어림",
        "프롬프트 캐시 = 같은 대화·노드·모델의 앞 호출 입력을 다음 호출의 캐시 앞부분으로 보고 캐시 읽기 값으로 다시 매김(최소 캐시 길이·유지 시간 안, 처음 쓰는 웃돈 뺌)."
            + " 앞부분(시스템 프롬프트·도구 목록)이 호출마다 바뀌면 캐시가 안 맞는다. 싼 모델 = 평균 출력이 짧은 구간만 단가표 대안으로 다시 매김 — 품질은 재지 않았으니 평가 세트로 확인한 뒤 바꾼다.",
        head,
        rows);
  }

  private static Sheet segmentSheet(AgentCost c) {
    List<List<String>> rows = new ArrayList<>();
    for (Segment s : c.segments()) {
      boolean llm = s.kind().equals("llm");
      double perRun = s.runs() <= 0 ? 0 : s.usd() / s.runs();
      rows.add(
          List.of(
              s.agent(),
              s.node().isEmpty() ? "(노드 모름)" : s.node(),
              llm ? "모델" : "도구",
              s.what(),
              String.valueOf(s.calls()),
              AgentTraceChecks.sec(s.ms().avg()),
              AgentTraceChecks.sec(s.ms().p95()),
              share(s.timeShare()),
              llm ? money(perRun, c.krw()) : "",
              llm ? share(s.costShare()) : "",
              s.outPerSec() < 0 ? "" : AgentTraceChecks.one(s.outPerSec())));
    }
    return new Sheet(
        "지연·비용: 구간별",
        "에이전트마다 시간 비중이 큰 구간부터. 시간 비중 = 맞춘 실행 시간 합 중 이 구간 호출 시간 합. 출력 속도 = 출력 토큰/초(느린 모델·긴 출력 찾기).",
        List.of(
            "에이전트", "노드", "종류", "모델·도구", "호출", "평균", "p95", "시간 비중", "실행당 비용", "비용 비중", "출력 토큰/초"),
        rows);
  }

  private static Sheet modelSheet(AgentCost c) {
    List<List<String>> rows = new ArrayList<>();
    for (ModelCost m : c.models()) {
      AgentPrices.Price p = m.price();
      rows.add(
          List.of(
              m.model(),
              m.key(),
              p != null && p.from().equals("기준 파일") ? m.how() + " · 기준 파일" : m.how(),
              p == null ? "" : usd(p.in()) + " / " + usd(p.out()),
              p == null ? "" : usd(p.cacheRead()) + " / " + usd(p.cacheWrite()),
              String.valueOf(m.calls()),
              AgentTraceChecks.n(m.in()),
              m.cached() > 0 ? AgentTraceChecks.n(m.cached()) : "",
              AgentTraceChecks.n(m.out()),
              money(m.usd(), c.krw())));
    }
    return new Sheet(
        "비용: 모델 단가",
        "단가는 1백만 토큰당 USD(입력 / 출력, 캐시 읽기 / 쓰기). 맞춤 = 트레이스 모델 이름을 단가표에 맞춘 방법(앞부분 = 날짜·제공자를 뗀 가장 긴 이름, 가정 = agent.cost.assume, 기준 파일 = agent.price.* 로 바꾼 값)."
            + " 바꾸려면 결과서 기준 파일에 agent.price.<모델> = 입력, 출력, 캐시 읽기, 캐시 쓰기[, 대안] 을 적는다.",
        List.of(
            "트레이스 모델",
            "단가표",
            "맞춤",
            "입력 / 출력",
            "캐시 읽기 / 쓰기",
            "호출",
            "입력 토큰",
            "캐시 읽은 토큰",
            "출력 토큰",
            "비용"),
        rows);
  }

  private static String priceNote(AgentCost c) {
    String s = "(단가 기본표 " + c.priceDate();
    if (c.krw() > 0) {
      s += ", 1달러 = " + AgentTraceChecks.n((long) c.krw()) + "원";
    }
    if (!c.assume().isEmpty()) {
      s += ", 무료·단가 없는 모델은 " + c.assume() + " 값으로 가정";
    }
    return s + ")";
  }

  private static String share(double v) {
    return v < 0 ? "" : AgentTraceChecks.pct(v);
  }

  /** USD 단가 표기. */
  static String usd(double v) {
    return "$" + trim(String.format(Locale.ROOT, "%.4f", v));
  }

  /** 금액: $ 와 (원). 작은 값은 소수 넷째 자리까지. */
  public static String money(double usd, double krw) {
    if (usd < 0) {
      return "";
    }
    String d =
        usd >= 100
            ? String.format(Locale.ROOT, "$%,.0f", usd)
            : usd >= 1
                ? String.format(Locale.ROOT, "$%,.2f", usd)
                : "$" + trim(String.format(Locale.ROOT, "%.4f", usd));
    if (krw <= 0) {
      return d;
    }
    double won = usd * krw;
    String w =
        won >= 10
            ? String.format(Locale.ROOT, "%,.0f원", won)
            : trim(String.format(Locale.ROOT, "%.2f", won)) + "원";
    return d + " (" + w + ")";
  }

  private static String trim(String s) {
    if (!s.contains(".")) {
      return s;
    }
    String t = s.replaceAll("0+$", "");
    return t.endsWith(".") ? t.substring(0, t.length() - 1) : t;
  }

  /** JSON(MCP·CLI json). */
  public static Map<String, Object> answer(AgentCost c) {
    Map<String, Object> out = new LinkedHashMap<>();
    if (c.isEmpty()) {
      out.put(
          "note",
          "트레이스가 붙지 않았다 — 서버를 --agent-trace <LangSmith·OTLP·Jaeger JSON> 로 띄우면 비용·지연을 어림한다");
      return out;
    }
    out.put("summary", summary(c));
    out.put("priceDate", c.priceDate());
    out.put("runs", c.runs());
    out.put("totalUsd", round(c.total()));
    out.put("perRunUsd", round(c.runs() == 0 ? 0 : c.total() / c.runs()));
    out.put("cacheSavedUsd", round(c.saved("cache")));
    out.put("modelSavedUsd", round(c.saved("model")));
    if (c.krw() > 0) {
      out.put("krwPerUsd", c.krw());
    }
    if (!c.unpriced().isEmpty()) {
      out.put("unpriced", c.unpriced());
    }
    out.put("tables", AgentMeasuredMaps.tables(sheets(c)));
    return out;
  }

  private static double round(double v) {
    return Math.round(v * 1e6) / 1e6;
  }
}
