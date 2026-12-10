package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentEval.Check;
import io.github.drsmin.sysmri.core.agent.AgentEval.Level;
import io.github.drsmin.sysmri.core.agent.AgentEval.Result;
import io.github.drsmin.sysmri.core.agent.AgentEvalSet.Case;
import io.github.drsmin.sysmri.core.agent.AgentEvalSet.Run;
import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 평가 세트·회귀 비교(D-116) → 표(md·xlsx)·JSON(CLI·MCP {@code agent_eval}). */
public final class AgentEvalMaps {

  private AgentEvalMaps() {}

  /** 한 줄 요약. */
  public static String summary(AgentEval e) {
    StringBuilder sb = new StringBuilder("케이스 ").append(e.results().size()).append("건: ");
    List<String> parts = new ArrayList<>();
    for (Level l : Level.values()) {
      long n = e.count(l);
      if (n > 0) {
        parts.add(l.label() + " " + n);
      }
    }
    sb.append(String.join(" · ", parts));
    if (e.unmatched() > 0) {
      sb.append(" · 세트에 없는 새 실행 ").append(e.unmatched()).append("번");
    }
    sb.append(e.judge().isEmpty() ? " · LLM 판정 없음" : " · LLM 판정 " + e.judge());
    return sb.toString();
  }

  /** 세트 요약 한 줄. */
  public static String summary(AgentEvalSet s) {
    long tools = s.cases().stream().mapToLong(c -> c.tools().size()).sum();
    long failed = s.cases().stream().filter(c -> !c.base().error().isEmpty()).count();
    return "케이스 "
        + s.cases().size()
        + "건(에이전트 "
        + s.cases().stream().map(Case::agent).distinct().count()
        + " · 대화 "
        + s.cases().stream().map(c -> c.agent() + "/" + c.thread()).distinct().count()
        + " · 도구 호출 "
        + tools
        + "번 · 기준 실행 실패 "
        + failed
        + "건)";
  }

  /** 표: 케이스별 판정 · 축별 상세. */
  public static List<Sheet> sheets(AgentEval e) {
    List<List<String>> rows = new ArrayList<>();
    List<List<String>> detail = new ArrayList<>();
    for (Result r : e.results()) {
      Case c = r.c();
      rows.add(
          List.of(
              c.id(),
              r.level().label(),
              c.agent(),
              c.thread() + "#" + c.turn(),
              AgentEvalSet.oneLine(c.input(), 60),
              r.reasons()));
      for (Check k : r.checks()) {
        detail.add(List.of(c.id(), k.axis(), k.level().label(), k.text()));
      }
    }
    List<Sheet> out = new ArrayList<>();
    out.add(
        new Sheet(
            "평가 회귀 결과",
            summary(e)
                + ". 나빠짐 = 새로 실패·빈 답·꼭/금지 말 위반·LLM 판정 나쁨·비용·지연 비율 초과. 확인 필요 = 답이 많이 달라졌거나 도구가 빠지거나 순서가 바뀜(좋아진 것일 수 있다)",
            List.of("케이스", "판정", "에이전트", "대화#말", "입력", "이유"),
            rows));
    out.add(new Sheet("축별 판정", "", List.of("케이스", "축", "판정", "내용"), detail));
    out.add(answerSheet(e));
    return out;
  }

  private static Sheet answerSheet(AgentEval e) {
    List<List<String>> rows = new ArrayList<>();
    for (Result r : e.results()) {
      if (r.after() == null) {
        continue;
      }
      rows.add(
          List.of(
              r.c().id(),
              r.similarity() < 0 ? "" : String.format(Locale.ROOT, "%.2f", r.similarity()),
              AgentEvalSet.oneLine(r.c().answer(), 300),
              AgentEvalSet.oneLine(r.answer(), 300)));
    }
    return new Sheet(
        "답 견주기", "기준 답과 새 답(앞 300자). 겹침 = 글자 두 개씩 Dice", List.of("케이스", "겹침", "기준 답", "새 답"), rows);
  }

  /** 세트 표(만들 때 확인용). */
  public static List<Sheet> sheets(AgentEvalSet s) {
    List<List<String>> rows = new ArrayList<>();
    for (Case c : s.cases()) {
      Run b = c.base();
      rows.add(
          List.of(
              c.id(),
              c.agent(),
              c.thread() + "#" + c.turn(),
              String.valueOf(c.history().size()),
              AgentEvalSet.oneLine(c.input(), 60),
              String.join(" → ", c.tools()),
              AgentTraceChecks.n(b.tokens()),
              b.usd() < 0 ? "" : AgentEval.usd(b.usd()),
              b.ms() < 0 ? "" : String.format(Locale.ROOT, "%.1f", b.ms() / 1000),
              b.error().isEmpty() ? "" : AgentEvalSet.oneLine(b.error(), 80),
              AgentEvalSet.oneLine(c.answer(), 80)));
    }
    return List.of(
        new Sheet(
            "평가 세트",
            summary(s),
            List.of("케이스", "에이전트", "대화#말", "앞 대화", "입력", "도구 순서", "토큰", "비용", "초", "실패", "기준 답"),
            rows));
  }

  /** JSON(CLI --out x.json·MCP). */
  public static Map<String, Object> answer(AgentEval e, String level, int limit) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("summary", summary(e));
    m.put("judge", e.judge());
    m.put("unmatched_runs", e.unmatched());
    Map<String, Object> counts = new LinkedHashMap<>();
    for (Level l : Level.values()) {
      counts.put(l.label(), e.count(l));
    }
    m.put("counts", counts);
    List<Object> rows = new ArrayList<>();
    for (Result r : e.results()) {
      if (level != null && !level.isBlank() && !r.level().label().equals(level)) {
        continue;
      }
      if (rows.size() >= limit) {
        break;
      }
      Map<String, Object> x = new LinkedHashMap<>();
      x.put("id", r.c().id());
      x.put("level", r.level().label());
      x.put("agent", r.c().agent());
      x.put("thread", r.c().thread());
      x.put("turn", r.c().turn());
      x.put("input", r.c().input());
      List<Object> checks = new ArrayList<>();
      r.checks()
          .forEach(
              k ->
                  checks.add(
                      Map.of("axis", k.axis(), "level", k.level().label(), "text", k.text())));
      x.put("checks", checks);
      x.put("answer_before", r.c().answer());
      x.put("answer_after", r.answer());
      x.put("tools_before", r.c().tools());
      x.put("tools_after", r.tools());
      rows.add(x);
    }
    m.put("cases", rows);
    return m;
  }

  /** 세트 JSON(견줄 세트를 안 줬을 때 MCP 가 보여 준다). */
  public static Map<String, Object> answer(AgentEvalSet s, int limit) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("summary", summary(s));
    m.put(
        "hint",
        "이 대화들이 평가 세트 후보다. sysmri agent-eval --agent-trace <이 트레이스> --out cases.json 으로 저장하고, 튜닝 뒤 다시 돌린 "
            + "트레이스를 --cases cases.json --agent-trace <새 트레이스> 로 견준다");
    List<Object> rows = new ArrayList<>();
    for (Case c : s.cases()) {
      if (rows.size() >= limit) {
        break;
      }
      Map<String, Object> x = new LinkedHashMap<>();
      x.put("id", c.id());
      x.put("agent", c.agent());
      x.put("thread", c.thread());
      x.put("turn", c.turn());
      x.put("history", c.history().size());
      x.put("input", c.input());
      x.put("tools", c.tools());
      x.put("tokens", c.base().tokens());
      x.put("ms", Math.round(c.base().ms()));
      x.put("error", c.base().error());
      x.put("answer", AgentEvalSet.oneLine(c.answer(), 300));
      rows.add(x);
    }
    m.put("cases", rows);
    return m;
  }
}
