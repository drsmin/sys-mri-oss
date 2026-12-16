package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Edge;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Model;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Prompt;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Tool;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 에이전트 구조·튜닝 소견(D-108) → JSON 지도(MCP {@code agent_graph}·{@code agent_findings}, CLI {@code
 * agent-tuning --format json})·표(md·xlsx).
 */
public final class AgentTuningMaps {

  private AgentTuningMaps() {}

  /**
   * 에이전트 구조.
   *
   * @param agent 에이전트 이름·id 에 든 낱말(비면 전부)
   */
  public static Map<String, Object> graph(AgentTuning t, String agent) {
    String w = agent == null ? "" : agent.trim().toLowerCase(Locale.ROOT);
    List<Map<String, Object>> agents = new ArrayList<>();
    for (Agent a : t.agents()) {
      if (!w.isEmpty() && !(a.name() + " " + a.id()).toLowerCase(Locale.ROOT).contains(w)) {
        continue;
      }
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", a.id());
      m.put("name", a.name());
      m.put("kind", a.kind());
      m.put("location", a.location());
      m.put("nodes", a.nodes());
      List<Map<String, String>> es = new ArrayList<>();
      for (Edge e : a.edges()) {
        es.add(Map.of("from", e.from(), "to", e.to(), "how", e.how()));
      }
      m.put("edges", es);
      m.put("cycle", a.cycle());
      m.put("tools", a.tools());
      m.put("models", a.models());
      m.put("subagents", a.subagents());
      m.put("limit", a.limit());
      m.put("trim", a.trim());
      m.put("hitl", a.hitl());
      m.put("retry", a.retry());
      m.put("messages", a.messages());
      m.put("checkpointer", a.checkpointer());
      agents.add(m);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("agents", agents);
    List<Map<String, Object>> tools = new ArrayList<>();
    for (Tool x : t.tools()) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("name", x.name());
      m.put("id", x.id());
      m.put("location", x.location());
      m.put("agents", x.agents());
      m.put("descLength", x.descLength());
      m.put("description", x.description());
      m.put("params", x.params());
      m.put("paramsDocumented", x.paramsDoc());
      tools.add(m);
    }
    out.put("tools", tools);
    List<Map<String, Object>> models = new ArrayList<>();
    for (Model x : t.models()) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", x.id());
      m.put("location", x.location());
      x.attrs().forEach((k, v) -> m.put(k.substring("llm.".length()), v));
      m.put("agents", x.agents());
      models.add(m);
    }
    out.put("models", models);
    List<Map<String, Object>> prompts = new ArrayList<>();
    for (Prompt p : t.prompts()) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", p.id());
      m.put("name", p.name());
      m.put("location", p.location());
      m.put("length", p.length());
      m.put("vars", p.vars());
      m.put("firstVar", p.firstVar());
      m.put("head", p.text().length() > 200 ? p.text().substring(0, 200) + "…" : p.text());
      prompts.add(m);
    }
    out.put("prompts", prompts);
    out.put(
        "edgeNote",
        "how: static=고정 엣지(add_edge) · conditional=조건 엣지(add_conditional_edges, to=* 는 대상 모름) · command=노드가 Command(goto=)로 이동");
    return out;
  }

  /** 소견(걸러서). 인자는 SQL 튜닝과 같다. */
  public static Map<String, Object> answer(
      AgentTuning t, String rule, String level, String certainty, String text, int limit) {
    Predicate<AgentFinding> keep = f -> true;
    if (rule != null && !rule.isBlank()) {
      AgentRule r = AgentRule.of(rule.trim());
      keep = keep.and(f -> f.rule() == r);
    }
    if (level != null && !level.isBlank()) {
      int max = AgentTuning.rank(level.trim());
      if (max >= AgentTuning.LEVELS.size()) {
        throw new IllegalArgumentException("level 은 높음·중간·참고(high·medium·info) 중 하나다: " + level);
      }
      keep = keep.and(f -> AgentTuning.rank(f.level()) <= max);
    }
    if (certainty != null && !certainty.isBlank()) {
      Certainty c = Certainty.of(certainty.trim());
      keep = keep.and(f -> f.certainty() == c);
    }
    if (text != null && !text.isBlank()) {
      String w = text.trim().toLowerCase(Locale.ROOT);
      keep =
          keep.and(
              f ->
                  (f.name() + " " + f.location() + " " + f.agent() + " " + f.target())
                      .toLowerCase(Locale.ROOT)
                      .contains(w));
    }
    List<AgentFinding> fs = t.findings().stream().filter(keep).toList();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("agents", t.agents().size());
    m.put("tools", t.tools().size());
    m.put("models", t.models().size());
    m.put("prompts", t.prompts().size());
    m.put("total", t.findings().size());
    m.put("byLevel", t.byLevel());
    Map<String, Long> byC = new LinkedHashMap<>();
    t.byCertainty().forEach((k, v) -> byC.put(k.label(), v));
    m.put("byCertainty", byC);
    Map<String, Long> byRule = new LinkedHashMap<>();
    t.byRule().forEach((k, v) -> byRule.put(k.id(), v));
    m.put("byRule", byRule);
    m.put("matched", fs.size());
    List<Map<String, Object>> rows = new ArrayList<>();
    fs.stream().limit(Math.max(0, limit)).forEach(f -> rows.add(finding(f)));
    m.put("findings", rows);
    m.put("truncated", fs.size() > rows.size());
    m.put(
        "certaintyNote",
        "확정(실측)=실행 트레이스 값이 기준을 넘음 · 확정(문장)=원문에 그 설정·모양이 있음(또는 분명히 없음) · 추정=이름·구조로 미루어 봄(실행 설정·트레이스로 확인 필요)");
    if (!t.measured().isEmpty()) {
      m.put("traces", t.measured().sources());
      m.put("tracedRuns", t.measured().matchedRuns());
    }
    return m;
  }

  static Map<String, Object> finding(AgentFinding f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rule", f.rule().id());
    m.put("title", f.rule().title());
    m.put("level", f.level());
    m.put("certainty", f.certainty().label());
    m.put("target", f.target());
    m.put("name", f.name());
    m.put("location", f.location());
    m.put("agent", f.agent());
    m.put("evidence", f.evidence());
    m.put("why", f.rule().why());
    m.put("advice", f.rule().advice());
    return m;
  }

  private static Sheet agentSheet(AgentTuning t) {
    List<List<String>> ag = new ArrayList<>();
    for (Agent a : t.agents()) {
      ag.add(
          List.of(
              a.name(),
              a.kind(),
              a.location(),
              String.join(",", a.nodes()),
              a.transitions(),
              String.join(",", a.tools()),
              String.join(",", a.models()),
              a.cycle(),
              a.limit(),
              a.trim(),
              a.hitl(),
              a.checkpointer()));
    }
    return new Sheet(
        "에이전트",
        "",
        List.of("에이전트", "종류", "위치", "노드", "전이", "도구", "모델", "순환", "상한", "자르기", "사람 승인", "체크포인터"),
        ag);
  }

  /** 내보내기 표: 소견 · 규칙 · 에이전트 · 도구 · 모델 · 프롬프트. */
  public static List<Sheet> sheets(AgentTuning t) {
    List<Sheet> out = new ArrayList<>();
    List<List<String>> rows = new ArrayList<>();
    for (AgentFinding f : t.findings()) {
      rows.add(
          List.of(
              f.level(),
              f.certainty().label(),
              f.rule().title(),
              f.name(),
              f.location(),
              f.agent(),
              f.evidence()));
    }
    out.add(
        new Sheet(
            "에이전트 튜닝 소견",
            Tr.f("에이전트 {0}개 · 소견 {1}건", t.agents().size(), t.findings().size()),
            List.of("중요도", "확인 수준", "규칙", "대상", "위치", "에이전트", "근거"),
            rows));
    List<List<String>> rules = new ArrayList<>();
    t.byRule()
        .forEach(
            (r, n) ->
                rules.add(List.of(r.id(), r.title(), String.valueOf(n), r.why(), r.advice())));
    out.add(new Sheet("에이전트 규칙", "", List.of("규칙", "이름", "건수", "왜 문제인가", "권고"), rules));
    out.add(agentSheet(t));
    List<List<String>> tools = new ArrayList<>();
    for (Tool x : t.tools()) {
      tools.add(
          List.of(
              x.name(),
              x.location(),
              String.join(",", x.agents()),
              String.valueOf(x.descLength()),
              x.params() + "/" + x.paramsDoc(),
              x.description()));
    }
    out.add(new Sheet("도구", "", List.of("도구", "위치", "에이전트", "설명 길이", "인자/설명된 인자", "설명"), tools));
    List<List<String>> models = new ArrayList<>();
    for (Model x : t.models()) {
      models.add(
          List.of(
              x.location(),
              x.get("class"),
              x.get("model"),
              x.get("temperature"),
              x.get("max_tokens"),
              x.get("timeout"),
              x.get("max_retries"),
              String.join(",", x.agents())));
    }
    out.add(
        new Sheet(
            "모델 설정",
            "",
            List.of(
                "위치", "클래스", "모델", "temperature", "max_tokens", "timeout", "max_retries", "에이전트"),
            models));
    List<List<String>> prompts = new ArrayList<>();
    for (Prompt p : t.prompts()) {
      prompts.add(
          List.of(
              p.name(),
              p.location(),
              String.valueOf(p.length()),
              String.join(",", p.vars()),
              String.valueOf(p.firstVar())));
    }
    out.add(new Sheet("프롬프트", "", List.of("이름", "위치", "길이", "자리 표시자", "첫 자리"), prompts));
    out.addAll(AgentRagMaps.sheets(t.rag())); // D-118
    out.addAll(AgentMeasuredMaps.sheets(t.measured()));
    out.addAll(AgentCostMaps.sheets(t.measured().cost()));
    return out;
  }
}
