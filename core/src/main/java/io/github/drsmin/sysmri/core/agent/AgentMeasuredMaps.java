package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentMeasured.AgentStat;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.Dist;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.ModelStat;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.NodeStat;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.ThreadStat;
import io.github.drsmin.sysmri.core.agent.AgentMeasured.ToolStat;
import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 트레이스 실측(D-109) → 표(결과서·md·xlsx)·JSON(MCP {@code agent_trace}). 같은 값을 한 곳에서 만든다. */
public final class AgentMeasuredMaps {

  private AgentMeasuredMaps() {}

  /** 실측 표들: 실행 · 노드 · 모델 · 도구 · 스레드 · 못 맞춘 실행. 빈 표는 뺀다. */
  public static List<Sheet> sheets(AgentMeasured m) {
    List<Sheet> out = new ArrayList<>();
    if (m.isEmpty()) {
      return out;
    }
    out.add(agentSheet(m));
    out.add(nodeSheet(m));
    out.add(modelSheet(m));
    if (!m.tools().isEmpty()) {
      out.add(toolSheet(m));
    }
    if (!m.threads().isEmpty()) {
      out.add(threadSheet(m));
    }
    if (!m.unmatched().isEmpty()) {
      List<List<String>> um = new ArrayList<>();
      m.unmatched().forEach((k, v) -> um.add(List.of(k, String.valueOf(v))));
      out.add(
          new Sheet(
              "실측: 못 맞춘 실행",
              "루트 스팬 이름이 에이전트 이름과 다르고 노드도 겹치지 않았다. compile(name=)·run_name 을 에이전트 이름과 맞추면 겹친다.",
              List.of("루트 이름", "실행"),
              um));
    }
    return out;
  }

  private static Sheet agentSheet(AgentMeasured m) {
    List<List<String>> ag = new ArrayList<>();
    for (AgentStat a : m.agents()) {
      Dist d = Dist.of(a.ms());
      ag.add(
          List.of(
              a.agent(),
              a.match(),
              String.valueOf(a.runs()),
              String.valueOf(a.failed()),
              AgentTraceChecks.one(a.avgSteps()) + " / " + a.maxSteps(),
              AgentTraceChecks.one(a.avgLlm()) + " / " + a.maxLlm(),
              AgentTraceChecks.one(a.avgTools()),
              AgentTraceChecks.sec(d.avg()) + " / " + AgentTraceChecks.sec(d.max()),
              AgentTraceChecks.n(a.in()),
              AgentTraceChecks.n(a.out()),
              a.recursion() > 0 ? String.valueOf(a.recursion()) : ""));
    }
    return new Sheet(
        "실측: 에이전트 실행",
        "평균 / 최대. 단계 = LangGraph super-step(langgraph_step 최대값). 맞춤 = 트레이스를 에이전트에 맞춘 방법.",
        List.of(
            "에이전트",
            "맞춤",
            "실행",
            "오류로 끝남",
            "단계",
            "모델 호출",
            "도구 호출",
            "시간",
            "입력 토큰",
            "출력 토큰",
            "재귀 한도 오류"),
        ag);
  }

  private static Sheet nodeSheet(AgentMeasured m) {
    List<List<String>> ns = new ArrayList<>();
    for (NodeStat s : m.nodes()) {
      ns.add(
          List.of(
              s.agent(),
              s.node(),
              s.inGraph() ? "" : "그래프에 없음",
              String.valueOf(s.calls()),
              s.errors() > 0 ? String.valueOf(s.errors()) : "",
              AgentTraceChecks.sec(s.ms().avg()),
              AgentTraceChecks.sec(s.ms().p95()),
              s.share() < 0 ? "" : AgentTraceChecks.pct(s.share()),
              String.valueOf(s.llmCalls()),
              s.llmCalls() == 0 ? "" : AgentTraceChecks.n(s.in() / s.llmCalls()),
              s.llmCalls() == 0 ? "" : AgentTraceChecks.n(s.out() / s.llmCalls()),
              s.models()));
    }
    return new Sheet(
        "실측: 노드",
        "토큰은 모델 호출 한 번 평균. 시간 비중 = 맞춘 실행 전체 시간 중 이 노드.",
        List.of(
            "에이전트", "노드", "그래프", "실행", "오류", "평균", "p95", "시간 비중", "모델 호출", "입력 토큰", "출력 토큰", "모델"),
        ns);
  }

  private static Sheet modelSheet(AgentMeasured m) {
    List<List<String>> ms = new ArrayList<>();
    for (ModelStat s : m.models()) {
      ms.add(modelRow(s));
    }
    return new Sheet(
        "실측: 모델 호출",
        "트레이스에 적힌 모델 이름별. 캐시 = 입력 토큰 중 프롬프트 캐시에서 읽은 비율(트레이스에 값이 있을 때).",
        List.of(
            "모델", "에이전트", "노드", "호출", "실패", "다시 부름", "평균", "p95", "최대", "평균 입력", "최대 입력", "평균 출력",
            "캐시"),
        ms);
  }

  private static List<String> modelRow(ModelStat s) {
    String failed =
        s.errors() == 0 ? "" : s.errors() + (s.timeouts() > 0 ? "(타임아웃 " + s.timeouts() + ")" : "");
    String cache =
        s.cached() < 0 || s.in() <= 0 ? "" : AgentTraceChecks.pct((double) s.cached() / s.in());
    String avgIn = s.calls() == 0 ? "" : AgentTraceChecks.n(s.in() / s.calls());
    String avgOut = s.calls() == 0 ? "" : AgentTraceChecks.n(s.out() / s.calls());
    return List.of(
        s.model(),
        s.agents(),
        s.nodes(),
        String.valueOf(s.calls()),
        failed,
        s.retries() > 0 ? String.valueOf(s.retries()) : "",
        AgentTraceChecks.sec(s.ms().avg()),
        AgentTraceChecks.sec(s.ms().p95()),
        AgentTraceChecks.sec(s.ms().max()),
        avgIn,
        s.maxIn() < 0 ? "" : AgentTraceChecks.n(s.maxIn()),
        avgOut,
        cache);
  }

  private static Sheet toolSheet(AgentMeasured m) {
    List<List<String>> ts = new ArrayList<>();
    for (ToolStat s : m.tools()) {
      ts.add(
          List.of(
              s.agent(),
              s.tool(),
              s.inGraph() ? "" : "그래프에 없음",
              String.valueOf(s.calls()),
              s.errors() > 0 ? String.valueOf(s.errors()) : "",
              s.aborted() > 0 ? String.valueOf(s.aborted()) : "",
              AgentTraceChecks.sec(s.ms().avg()),
              AgentTraceChecks.sec(s.ms().max()),
              s.sampleError()));
    }
    return new Sheet(
        "실측: 도구",
        "실행을 끝냄 = 도구 실패가 그대로 올라가 실행 전체가 오류로 끝난 횟수.",
        List.of("에이전트", "도구", "그래프", "호출", "실패", "실행을 끝냄", "평균", "최대", "오류 예"),
        ts);
  }

  private static Sheet threadSheet(AgentMeasured m) {
    List<List<String>> th = new ArrayList<>();
    for (ThreadStat s : m.threads()) {
      th.add(
          List.of(
              s.agent(),
              s.thread(),
              String.valueOf(s.runs()),
              String.valueOf(s.calls()),
              AgentTraceChecks.n(s.first()),
              AgentTraceChecks.n(s.max()),
              AgentTraceChecks.one(s.ratio()) + "배"));
    }
    return new Sheet(
        "실측: 대화별 입력 토큰",
        "같은 스레드(thread_id·session.id, 없으면 실행 하나) 안 모델 호출 순서대로 첫 입력과 가장 큰 입력.",
        List.of("에이전트", "스레드", "실행", "모델 호출", "첫 입력", "최대 입력", "증가"),
        th);
  }

  /** JSON(MCP·CLI json). */
  public static Map<String, Object> answer(AgentMeasured m) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("sources", m.sources());
    out.put("spans", m.spans());
    out.put("matchedRuns", m.matchedRuns());
    out.put("unmatchedRuns", m.unmatchedRuns());
    if (!m.cost().isEmpty()) {
      out.put("cost", AgentCostMaps.summary(m.cost()));
    }
    out.put("tables", tables(sheets(m)));
    if (m.isEmpty()) {
      out.put(
          "note", "트레이스가 붙지 않았다 — 서버를 --agent-trace <LangSmith·OTLP·Jaeger JSON> 로 띄우면 실측이 겹친다");
    }
    return out;
  }

  /** 표 → [{table, note, rows:[{머리: 값}]}]. */
  static List<Map<String, Object>> tables(List<Sheet> sheets) {
    List<Map<String, Object>> tables = new ArrayList<>();
    for (Sheet s : sheets) {
      List<Map<String, String>> rows = new ArrayList<>();
      for (List<String> r : s.rows()) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i < s.header().size() && i < r.size(); i++) {
          row.put(s.header().get(i), r.get(i));
        }
        rows.add(row);
      }
      Map<String, Object> t = new LinkedHashMap<>();
      t.put("table", s.title());
      t.put("note", s.note());
      t.put("rows", rows);
      tables.add(t);
    }
    return tables;
  }
}
